#!/usr/bin/env python3
"""Install Hearth Bench on a USB-connected phone, run it and print the measured speeds.

  python bench/run_on_phone.py --models C:/path/to/ggufs nemotron-3.5-asr-0.6b hy-mt2-q4
  python bench/run_on_phone.py all            (the phone downloads what it does not have)

Installs only com.sal7one.hearth.bench. Hearth itself is not touched. --uninstall removes the
app, its models and its results afterwards. Keep the phone unlocked with the app on the screen.
"""
import argparse
import json
import os
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
APK = REPO / "bench/build/outputs/apk/release/bench-release.apk"
PACKAGE = "com.sal7one.hearth.bench"
FILES = f"/sdcard/Android/data/{PACKAGE}/files"
CATALOGUE = [REPO / "bench/src/main/kotlin/com/sal7one/hearth/bench/Plan.kt",
             REPO / "common-jni/src/main/java/com/sal7one/common_jni/translation/TranslationCatalog.kt"]


class Phone:
    def __init__(self, serial):
        root = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "")
        self.adb = [str(root / ("platform-tools/adb.exe" if os.name == "nt" else "platform-tools/adb")), *(["-s", serial] if serial else [])]

    def run(self, *command, check=True):
        done = subprocess.run([*self.adb, *map(str, command)], capture_output=True, text=True, encoding="utf-8", errors="replace")
        if check and done.returncode:
            raise SystemExit(f"adb {command[0]} failed: {(done.stderr or done.stdout).strip()[-600:]}")
        return done.stdout

    def shell(self, script, check=True):
        return self.run("shell", script, check=check)


def table(report, ids=("all",)):
    """The app's own rules: each item's median, and today's Hearth (the first run) as 1.00x."""
    device = report["device"]
    print(f"\n{device['name']} · {device['chip']} · Android {device['android']} · cores {device['coresMHz']} MHz")
    if device["emulator"]:
        print("EMULATOR: these speeds say nothing about a phone.")
    for model in [] if "all" in ids else set(ids) - set(report["models"]):
        print(f"\n{model}: not measured. Its files are not on the phone, or the id is wrong.")
    for model, runs in report["models"].items():
        if "all" not in ids and model not in ids:
            continue  # an earlier run the app still remembers
        print(f"\n{model}\n  {'build':<24}{'seconds':>9}{'speed-up':>10}{'same text':>11}{'peak GB':>9}  engine")
        order = list(dict.fromkeys(run["config"] for run in runs))
        good = {config: [run for run in runs if run["config"] == config and not run["error"]] for config in order}
        totals = {config: sum(statistics.median(times) for times in zip(*[r for run in part for r in run["milliseconds"]]))
                  for config, part in good.items() if part}
        base = order[0]
        for config in order:
            error = next((run["error"] for run in runs if run["config"] == config and run["error"]), None)
            if error or config not in totals:
                print(f"  {config:<24}  failed: {error}")
                continue
            texts, reference = good[config][0]["texts"], good[base][0]["texts"] if good[base] else []
            speed = f"{totals[base] / totals[config]:.2f}x" if base in totals else "-"
            same = f"{sum(a == b for a, b in zip(texts, reference))}/{len(texts)}"
            peak = max(run["peakMemoryKb"] for run in good[config]) / 1e6
            print(f"  {config:<24}{totals[config] / 1000:>9.2f}{speed:>10}{same:>11}{peak:>9.2f}  {good[config][0]['info'][:60]}")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("ids", nargs="*", default=["all"], help="model ids, or all")
    parser.add_argument("--models", type=Path, action="append", default=[], help="model file, or folder of them, to copy instead of downloading; repeatable")
    parser.add_argument("--passes", type=int, default=2)
    parser.add_argument("--serial")
    parser.add_argument("--uninstall", action="store_true", help="remove the app and its models at the end")
    parser.add_argument("--show", type=Path, help="print a saved results.json and stop")
    options = parser.parse_args()
    if options.show:
        return table(json.loads(options.show.read_text(encoding="utf-8")))
    if not APK.is_file():
        parser.error("Build the app first; see bench/README.md")
    phone = Phone(options.serial)
    phone.run("install", "-r", APK)
    # The app has to create its own folder: one made by adb belongs to the shell, and the app cannot open it.
    phone.shell(f"am force-stop {PACKAGE}; am start -n {PACKAGE}/.MainActivity")
    for _ in range(30):
        if phone.shell(f"test -d {FILES}/models && echo yes", check=False).strip():
            break
        time.sleep(1)
    else:
        raise SystemExit("The app did not start. Unlock the phone and try again.")
    pinned = "\n".join(path.read_text(encoding="utf-8") for path in CATALOGUE)
    for given in options.models:
        for source in [given] if given.is_file() else sorted(path for path in given.iterdir() if path.is_file() and path.name in pinned):
            size = phone.shell(f"stat -c %s '{FILES}/models/{source.name}' 2>/dev/null", check=False).strip()
            if size != str(source.stat().st_size):
                print(f"Copying {source.name}", flush=True)
                phone.run("push", source, f"{FILES}/models/{source.name}")
    phone.run("logcat", "-c")
    phone.shell(f"am force-stop {PACKAGE}; am start -n {PACKAGE}/.MainActivity --es run {','.join(options.ids)} "
                f"--ei passes {options.passes} --ez download {'false' if options.models else 'true'}")
    print("Measuring. Leave the app on the screen.", flush=True)
    seen, started = 0, time.monotonic()
    while True:
        lines = re.findall(r"HearthBench\s*:\s(.*)", phone.run("logcat", "-d", "-s", "HearthBench:I", check=False))
        for line in lines[seen:]:
            print("  " + line[:150], flush=True)
        seen = max(seen, len(lines))
        if any(line.startswith("DONE") for line in lines):
            break
        if time.monotonic() - started > 20 and not phone.shell(f"pidof {PACKAGE}", check=False).strip():
            raise SystemExit("The app closed before it finished")
        time.sleep(5)
    text = phone.shell(f"cat {FILES}/results.json")
    out = REPO / "build/bench/results" / time.strftime("%Y%m%d-%H%M%S.json")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(text, encoding="utf-8", newline="\n")
    table(json.loads(text), options.ids)
    print(f"\nSaved {out.relative_to(REPO)}")
    if options.uninstall:
        phone.run("uninstall", PACKAGE)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
