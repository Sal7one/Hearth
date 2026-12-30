#!/usr/bin/env python3
"""Install Hearth Bench on a USB-connected phone, run it and print the measured speeds.

  python bench/run_on_phone.py --mode quick --models C:/models whisper-tiny-q5_1
  python bench/run_on_phone.py all            (the phone downloads what it does not have)

Installs only com.sal7one.hearth.bench. Hearth itself is not touched. --uninstall removes the
app, its models and its results afterwards. Keep the phone unlocked with the app on the screen.
"""
import argparse
import hashlib
import json
import math
import os
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

if __package__:
    from .speech_report import BASELINES, same_export
else:
    from speech_report import BASELINES, same_export

REPO = Path(__file__).resolve().parents[1]
APK = REPO / "bench/build/outputs/apk/release/bench-release.apk"
PACKAGE = "com.sal7one.hearth.bench"
FILES = f"/sdcard/Android/data/{PACKAGE}/files"


class Phone:
    def __init__(self, serial):
        root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        adb = "adb.exe" if os.name == "nt" else "adb"
        self.adb = [str(Path(root) / "platform-tools" / adb) if root else adb, *(["-s", serial] if serial else [])]

    def run(self, *command, check=True):
        done = subprocess.run([*self.adb, *map(str, command)], capture_output=True, text=True, encoding="utf-8", errors="replace")
        if check and done.returncode:
            raise SystemExit(f"adb {command[0]} failed: {(done.stderr or done.stdout).strip()[-600:]}")
        return done.stdout

    def shell(self, script, check=True):
        return self.run("shell", script, check=check)

    def report(self):
        text = self.shell(f"if test -f {FILES}/results.json; then cat {FILES}/results.json; fi")
        return json.loads(text) if text.strip() else {}

    def lines(self, pid):
        # Scope to this app process. Timestamps make two identical messages distinct.
        return self.run("logcat", "-d", "-v", "epoch", "-v", "usec", f"--pid={pid}", "-s", "HearthBench:I").splitlines()


def selected_files(catalog, ids):
    """Use Bench's actual filenames, including interpolated names and multi-file models."""
    selected = list(catalog) if list(ids) == ["all"] else list(dict.fromkeys(ids))
    needed = {}
    for model in selected:
        if not re.fullmatch(r"[a-zA-Z0-9_.-]+", model) or not catalog.get(model):
            raise SystemExit(f"Unknown model {model}. Choose one of: {', '.join(catalog)}")
        for name, digest in catalog[model].items():
            if (not re.fullmatch(r"\w[\w.-]*\.(?:gguf|bin|tar\.bz2|zip|tstt|tzf\.gz|onnx\.gz|json|model|onnx|spm)", name, re.ASCII)
                    or not re.fullmatch("[0-9a-f]{64}", digest)):
                raise SystemExit(f"Invalid model entry for {model}")
            if name in needed and needed[name] != digest:
                raise SystemExit(f"Conflicting model file checksums for {name}")
            needed[name] = digest
    return needed


def copy_models(phone, paths, needed):
    copied = set()
    for path in paths:
        if path.is_dir():
            sources = [path / name for name in needed if (path / name).is_file()]
        elif path.is_file() and path.name in needed:
            sources = [path]
        else:
            raise SystemExit(f"Missing file or unexpected filename for the requested models: {path}")
        for source in sources:
            if source.name in copied:
                continue
            copied.add(source.name)
            remote = f"{FILES}/models/{source.name}"
            expected = needed[source.name]
            current = phone.shell(f"if test -f {remote}; then sha256sum {remote}; fi")
            if current.split()[:1] == [expected]:
                continue
            with source.open("rb") as stream:
                if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                    raise SystemExit(f"Checksum mismatch for {source.name}. No replacement was sent.")
            print(f"Copying {source.name}", flush=True)
            phone.run("push", source, remote)


def fresh_results(previous, report, ids, mode):
    """Never label an older run as this measurement, even if a requested model was missing."""
    old = previous.get("completedAt", {})
    current = report.get("completedAt", {})
    fresh = {key: rows for key, rows in report.get("models", {}).items()
             if rows and ("all" in ids or key in ids) and current.get(key) and current[key] != old.get(key)
             and report.get("modes", {}).get(key, "").lower() == mode}
    if not fresh:
        raise SystemExit("No new measurements for this request. Check the models and rebuild the latest Bench APK.")
    return {**report, "models": fresh, "completedAt": {k: current[k] for k in fresh},
            "modes": {k: report["modes"][k] for k in fresh}}


class ModelFailed(SystemExit):
    """A model-specific failure. User cancellations and a lost device still stop the queue."""


def wait_for_completion(phone, pid, seen):
    while True:
        for line in phone.lines(pid):
            if line in seen:
                continue
            seen.add(line)
            match = re.search(r"HearthBench\s*:\s*(.*)", line)
            if not match:
                continue
            message = match.group(1)
            print("  " + message[:150], flush=True)
            if message == "DONE Finished":
                return
            if message.startswith("DONE "):
                failure = message[5:]
                if failure == "Stopped" or "too warm" in failure:
                    raise SystemExit(f"Bench did not complete: {failure}")
                raise ModelFailed(f"Bench did not complete: {failure}")
        if phone.shell(f"pidof {PACKAGE}", check=False).strip() != pid:
            raise SystemExit("Bench closed or restarted before it finished")
        time.sleep(5)


def table(report, ids=("all",)):
    """Sum the item medians and compare with the baseline when both runs are complete."""
    device = report["device"]
    print(f"\n{device['name']} · {device['chip']} · Android {device['android']} · cores {device['coresMHz']} MHz")
    if device["emulator"]:
        print("EMULATOR: these speeds say nothing about a phone.")
    for model in [] if "all" in ids else set(ids) - set(report["models"]):
        print(f"\n{model}: not measured. Its files are not on the phone, or the id is wrong.")
    for model, runs in report["models"].items():
        if "all" not in ids and model not in ids:
            continue  # an earlier run the app still remembers
        if not same_export(runs):
            print(f"\n{model}: mixed or incomplete engine and model identities. Repeat this test.")
            continue
        print(f"\n{model}\n  {'build':<24}{'seconds':>9}{'speed-up':>10}{'same text':>11}{'peak GB':>9}  engine")
        order = list(dict.fromkeys(run["config"] for run in runs))
        good = {config: [run for run in runs if run["config"] == config] for config in order}
        totals = {}
        for config, part in good.items():
            rounds = [r for run in part for r in run.get("milliseconds", [])]
            if (rounds and rounds[0] and all(run.get("milliseconds") and not run.get("error") for run in part)
                    and all(len(run.get("texts", [])) == len(rounds[0]) and all(t.strip() for t in run["texts"]) for run in part)
                    and all(len(r) == len(rounds[0]) and all(math.isfinite(t) and t > 0 for t in r) for r in rounds)):
                totals[config] = sum(statistics.median(times) for times in zip(*rounds))
        base = BASELINES.get(model)
        if base is None:
            base = next((cfg for prefix in ("shipped", "baseline") for cfg in order if cfg.split("-")[0] == prefix), None)
        baseline = good[base] if base in totals else []
        reference = baseline[0]["texts"] if baseline else []
        passes = max((len(part) for part in good.values()), default=0)
        ready = (len(baseline) == passes and passes >= 2 and
                 all(row.get("stable", True) and row["texts"] == reference for row in baseline))
        for config in order:
            error = next((run["error"] for run in good[config] if run.get("error")), None)
            if error or config not in totals:
                print(f"  {config:<24}  failed: {error or 'incomplete timings'}")
                continue
            texts = good[config][0]["texts"]
            comparable = (ready and len(reference) == len(texts) and
                          [len(r["milliseconds"]) for r in baseline] == [len(r["milliseconds"]) for r in good[config]])
            speed = f"{totals[base] / totals[config]:.2f}x" if comparable else "-"
            same = f"{sum(a == b for a, b in zip(texts, reference))}/{len(texts)}" if len(texts) == len(reference) else "-"
            peak = max(run.get("peakMemoryKb", 0) for run in good[config]) / 1e6
            print(f"  {config:<24}{totals[config] / 1000:>9.2f}{speed:>10}{same:>11}{peak:>9.2f}  {good[config][0].get('info', '')[:60]}")


def measure(phone, ids, options):
    previous = phone.report()
    pid = phone.shell(f"pidof {PACKAGE}").strip()
    if not pid.isdigit():
        raise SystemExit("The app did not start. Unlock the phone and try again.")
    seen = set(phone.lines(pid))
    phone.shell(f"am start -W -n {PACKAGE}/.MainActivity --es run {','.join(ids)} "
                f"--es mode {options.mode} --ei passes {options.passes} --ez download {'false' if options.models else 'true'}")
    print(f"Measuring {', '.join(ids)}. Leave the app on the screen.", flush=True)
    wait_for_completion(phone, pid, seen)
    report = fresh_results(previous, phone.report(), ids, options.mode)
    suffix = "-" + ids[0] if options.each else ""
    out = REPO / "build/bench/results" / (time.strftime("%Y%m%d-%H%M%S") + suffix + ".json")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    table(report, ids)
    print(f"\nSaved {out.relative_to(REPO)}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("ids", nargs="*", default=["all"], help="model ids, or all")
    parser.add_argument("--models", type=Path, action="append", default=[], help="model file, or folder of them, to copy instead of downloading; repeatable")
    parser.add_argument("--passes", type=int, choices=range(1, 6), default=2)
    parser.add_argument("--mode", choices=("quick", "cpu", "full"), default="full", help="default: full, including experimental GPU tests")
    parser.add_argument("--serial")
    parser.add_argument("--each", action="store_true",
                        help="test explicit model IDs separately, save each report and continue after engine failures")
    parser.add_argument("--uninstall", action="store_true", help="remove the app and its models at the end")
    parser.add_argument("--show", type=Path, help="print a saved results.json and stop")
    options = parser.parse_args()
    if options.show:
        return table(json.loads(options.show.read_text(encoding="utf-8")), options.ids)
    if options.each and "all" in options.ids:
        parser.error("--each requires explicit model IDs")
    if not APK.is_file():
        parser.error("Build the app first; see bench/README.md")
    phone = Phone(options.serial)
    phone.run("install", "-r", APK)
    # The app has to create its own folder: one made by adb belongs to the shell, and the app cannot open it.
    phone.shell(f"am start -W -S -n {PACKAGE}/.MainActivity")
    # The first launch exports this asynchronously after the app creates its model directory.
    for _ in range(20):
        catalog = phone.shell(f"cat {FILES}/catalog.json", check=False).strip()
        if catalog.startswith("{"):
            break
        time.sleep(0.5)
    else:
        raise SystemExit("Bench catalog unavailable. Rebuild the latest APK and unlock the phone.")
    copy_models(phone, options.models, selected_files(json.loads(catalog), options.ids))
    batches = [[key] for key in dict.fromkeys(options.ids)] if options.each else [options.ids]
    failed = []
    for ids in batches:
        try:
            measure(phone, ids, options)
        except ModelFailed as exc:
            if not options.each:
                raise
            failed.extend(ids)
            print(f"{ids[0]}: {exc}", file=sys.stderr, flush=True)
    if failed:
        raise SystemExit("Failed models: " + ", ".join(failed))
    if options.uninstall:
        phone.run("uninstall", PACKAGE)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
