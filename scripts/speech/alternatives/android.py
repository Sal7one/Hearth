"""Replay one language on an authorized, staged Android device. See README.md."""
import argparse
import csv
import json
import math
import os
from pathlib import Path
import re
import subprocess
import time

import score


# Explicit executable, model, optional backend and optional extra arguments.
RUNNERS = {
    "hearth-110": ("hearthbench", "parakeet-tdt_ctc-110m-Q8_0.gguf", "parakeet"),
    "hearth-nano": ("hearthbench", "cohere-transcribe-2.0-nano-Q8_0.gguf", "cohere_v2"),
    "hearth-nemo": ("hearthbench", "nemotron.gguf", "nemotron_3_5"),
    "control-nano": ("hearthbench", "cohere-transcribe-2.0-nano-Q8_0.gguf", "cohere_v2"),
    "auto-nano": ("hearthbench", "cohere-transcribe-2.0-nano-Q8_0.gguf", "cohere_v2"),
    "control-nemo": ("hearthbench", "nemotron.gguf", "nemotron_3_5"),
    "auto-nemo": ("hearthbench", "nemotron.gguf", "nemotron_3_5"),
    "tstt-110": ("hearthbench", "accurate.q8.tstt", "tstt"),
    "tstt-small": ("hearthbench", "tiny.q8.tstt", "tstt"),
    "tstt-nano": ("hearthbench", "cohere_nano.q8.tstt", "tstt"),
    "raw-110": ("tsttbench", "accurate.q8.tstt", ""),
    "raw-nano4": ("tsttbench", "cohere_nano.q4.tstt", ""),
    "raw-nano8": ("tsttbench", "cohere_nano.q8.tstt", ""),
    "speechcpp-nano": ("speechcpp-bench", "cohere-transcribe-456M-v2.0-Q8_0.gguf", ""),
    "speechcpp-nemo": ("speechcpp-bench", "nemotron-3.5-asr-streaming-0.6B-Q8_0.gguf", ""),
    "speechcpp-i8mm-nano": ("speechcpp-i8mm-bench", "cohere-transcribe-456M-v2.0-Q8_0.gguf", ""),
    "speechcpp-i8mm-nemo": ("speechcpp-i8mm-bench", "nemotron-3.5-asr-streaming-0.6B-Q8_0.gguf", ""),
    "crisp-phonon": ("crispasr-bench", "phonon2-q8_0.gguf", ""),
    "crisp-110": ("crispasr-bench", "parakeet-tdt_ctc-110m-q8_0.gguf", ""),
    "crisp-x": ("crispasr-xbench", "x-asr-zh-en-q8_0.gguf", ""),
    "parakeet-tdt": ("parakeetcpp-bench", "tdt_ctc-110m-q8_0.gguf", "", "tdt"),
    "parakeet-ctc": ("parakeetcpp-bench", "tdt_ctc-110m-q8_0.gguf", "", "ctc"),
    "parakeet-eou": ("parakeetcpp-bench", "realtime_eou_120m-v1-q8_0.gguf", "", "stream"),
    "giga-ctc": ("gigabench", "gigaam-v3-e2e-ctc-Q8_0.gguf", ""),
    "giga-rnnt": ("gigabench", "gigaam-v3-e2e-rnnt-Q8_0.gguf", ""),
    "canary": ("gigabench", "canary-180m-flash-Q8_0.gguf", ""),
    "canary-dot": ("gigabench-dotprod", "canary-180m-flash-Q8_0.gguf", ""),
    "giga-ctc-dot": ("gigabench-dotprod", "gigaam-v3-e2e-ctc-Q8_0.gguf", ""),
    "giga-rnnt-dot": ("gigabench-dotprod", "gigaam-v3-e2e-rnnt-Q8_0.gguf", ""),
}


def paired_library(engine):
    if not engine.startswith(("auto-", "control-")):
        return None
    lib = "transcribe_cpp" if engine.endswith("-nano") else "nemotron"
    suffix = "i8mm_q8" if engine.startswith("auto-") else "dotprod"
    return f"libhearth_{lib}_{suffix}.so"


def parse_tsv(output, keys):
    for key, line in zip(keys, output.splitlines(), strict=True):
        actual, wall, cpu, load, rss, text = line.split("\t", 5)
        ms, cpu_ms, load_ms = map(float, (wall, cpu, load))
        if (actual != key or ms <= 0 or int(rss) <= 0 or
                any(not math.isfinite(x) or x < 0 for x in (ms, cpu_ms, load_ms))):
            raise ValueError(f"Invalid result for {key}")
        yield dict(id=key, text=text, ms=ms, cpu_ms=cpu_ms, load_ms=load_ms, rss_kib=int(rss))


def thermal(shell):
    stats = shell("dumpsys thermalservice | grep 'Thermal Status'; "
                  "dumpsys battery | grep '^  temperature:' | head -1")
    state = re.search(r"Thermal Status:\s*(\d+)", stats)
    temp = re.search(r"temperature:\s*(\d+)", stats)
    if not state or not temp:
        raise RuntimeError("Cannot verify Android thermal state")
    return dict(thermal=int(state[1]), battery_C=int(temp[1])/10)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("engines", choices=sorted(RUNNERS), nargs="+")
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--dir", default="/data/local/tmp/hearth-speech")
    parser.add_argument("--threads", type=int, choices=range(1, 9), default=4)
    parser.add_argument("--window", type=int, choices=(4000, 12000), default=12000)
    parser.add_argument("--rounds", type=int, choices=range(1, 11), default=2)
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    args = parser.parse_args()
    if not re.fullmatch("/data/local/tmp/[a-zA-Z0-9_-]+", args.dir):
        parser.error("Choose a dedicated test directory")
    if len(set(args.engines)) != len(args.engines):
        parser.error("Duplicate runner")
    clips, groups = score.languages(args.manifest, True)
    if len(groups) != 1 or not all(re.fullmatch("[a-zA-Z0-9_-]+", key) for key in clips):
        parser.error("Expected a single language and simple WAV names")
    language = next(iter(groups))
    args.out.mkdir(parents=True, exist_ok=False)

    def adb(*cmd, timeout=120):
        return subprocess.run([args.adb, *cmd], encoding="utf-8", capture_output=True,
                              check=True, timeout=timeout).stdout.strip()

    def shell(cmd):
        return adb("shell", cmd)

    platform = shell("getprop ro.product.model")
    if any("-i8mm-" in key for key in args.engines):
        features = shell("grep '^Features' /proc/cpuinfo").splitlines()
        if not features or not all({"i8mm", "asimddp", "asimdhp"} <= set(line.split()) for line in features):
            parser.error("I8MM benchmark requires I8MM, dot product and FP16 on all CPUs")
    models = sorted({RUNNERS[key][1] for key in args.engines})
    files = models + sorted({RUNNERS[key][0] for key in args.engines})
    files += sorted({lib for key in args.engines if (lib := paired_library(key))})
    with args.manifest.open(encoding="utf-8-sig", newline="") as stream:
        expected = {"wavs/" + row["id"] + ".wav": row["sha256"].lower()
                    for row in csv.DictReader(stream, delimiter="\t")}
    listing = shell(f"cd {args.dir} && sha256sum " + " ".join(files + list(expected)))
    hashes = {line.split()[1]: line.split()[0] for line in listing.splitlines()}
    if any(hashes.get(k) != v for k, v in expected.items()) or not all(k in hashes for k in files):
        raise ValueError("Missing files or mismatched audio on device")
    (args.out / "hashes.txt").write_text(listing + "\n", encoding="utf8")
    failed = set()
    for run in range(1, args.rounds + 1):
        keys = list(clips) if run % 2 else list(reversed(clips))
        order = args.out / "order.tsv"
        order.write_bytes("".join(f"{k}\t{language}\n" for k in [keys[0], *keys]).encode())
        adb("push", str(order), args.dir + "/order.tsv")
        for engine in args.engines if run % 2 else reversed(args.engines):
            exe, model, backend, *extra = RUNNERS[engine]
            if engine in failed:
                continue
            for _ in range(30):
                start = thermal(shell)
                if start["thermal"] < 2 and start["battery_C"] < 40:
                    break
                time.sleep(10)
            else:
                raise RuntimeError("Phone did not cool")
            name = f"{engine}-t{args.threads}" + (f"-w{args.window}" if backend else "")
            command = " ".join(x for x in [f"./{exe}", backend, model, str(args.threads),
                                             "order.tsv", *extra] if x)
            env = f"cd {args.dir} && export LD_LIBRARY_PATH=. HEARTH_WINDOW_MS={args.window} && "
            library = paired_library(engine)
            if library:
                mode = "control" if engine.startswith("control-") else "require"
                env += f"export HEARTH_I8MM_MODE={mode} && "
            trace = args.out / f"{name}-{run}"
            print(f"Pass {run} {name} {start}", flush=True)
            with trace.with_suffix(".tsv").open("wb") as stdout, trace.with_suffix(".log").open("wb") as stderr:
                with subprocess.Popen([args.adb, "shell", env + "exec " + command],
                                      stdout=stdout, stderr=stderr) as process:
                    try:
                        deadline = time.monotonic() + 600
                        while process.poll() is None:
                            try:
                                process.wait(timeout=5)
                            except subprocess.TimeoutExpired:
                                if time.monotonic() > deadline or thermal(shell)["thermal"] >= 3:
                                    raise RuntimeError("Timeout or severe thermal status, results incomplete")
                    finally:
                        if process.poll() is None:
                            process.kill()
            stop = thermal(shell)
            if stop["thermal"] >= 3:
                raise RuntimeError("Severe thermal status, results incomplete")
            try:
                if process.returncode:
                    raise ValueError(f"exit {process.returncode}")
                measured = list(parse_tsv(trace.with_suffix(".tsv").read_text(encoding="utf8"),
                                          [keys[0], *keys]))[1:]
            except ValueError as err:
                print(f"{name} failed: {err}. See {trace}.log", flush=True)
                failed.add(engine)
                continue
            with (args.out / f"{name}.jsonl").open("a", encoding="utf8") as out:
                for row in measured:
                    row.update(platform=platform, engine=name, language=language, run=run,
                               model_sha256=hashes[model], executable_sha256=hashes[exe],
                               start=start, stop=stop)
                    if library:
                        row["library_sha256"] = hashes[library]
                        row["protocol"] = (f"hearth-{backend}-cpu-{language}-t{args.threads}-w{args.window}"
                                           "-frames100-pause600-rc3-warm")
                    if engine.startswith("speechcpp-"):
                        mode = "cohere-verbatim-whole" if engine.endswith("-nano") else "nemotron-100ms-chunk320"
                        row["protocol"] = f"speechcpp-cpu-{mode}-hint-{language}-t{args.threads}-warm"
                    out.write(json.dumps(row, ensure_ascii=False) + "\n")
            print(f"{sum(row['ms'] for row in measured):.1f} ms {stop}", flush=True)
    if failed:
        raise SystemExit(f"Failed configurations: {sorted(failed)}")


if __name__ == "__main__":
    main()
