"""Compare production Kotlin/JNI CPU dispatch with the same APK's pre-I8MM path.

Use Python 3.11+ after installing the isolated ARM64 common-jni test APK.
Run scripts/speech/hex-compare/fixtures.py --hearth-only to prepare the audio.
No APK installation, microphone, network requests or user app storage access.
The dedicated test package holds the staged models until it is uninstalled.

Run with --serial SERIAL --cohere PATH --nemo PATH. The two passes reverse
the order of both variants and clips. Each test creates a fresh process,
loads the model, warms up on one clip, checks silence, then times all seven
clips as fast as possible through the normal session API. --expect-fallback
instead requires the production path to stay on a non-I8MM runtime.
"""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "scripts/speech/alternatives"))
import android as replay
import score

PACKAGE = "com.sal7one.common_jni.test"
TEST = "com.sal7one.common_jni.speech.I8mmSpeechDeviceTest"
TARGET = "files/i8mm-smoke"
CORPUS = ROOT / "build/hex-match/corpus/manifest.tsv"
MANIFEST_SHA = "48cc60ca274bbbdb55302aa17622b785bb129dd3c47306c9bb44220ca3f5bf5d"
COHERE = "cohere-transcribe-2.0-nano-Q8_0.gguf"
NEMO = "nemotron-3.5-asr-streaming-0.6b.q8_0.gguf"
MODELS = {
    "cohere": (COHERE, 527797280, "2afb16bce03e75f2c25aefc3dbc0eaba8734a98a6ddb3bba50147d6b6fcbcd89"),
    "nemo": (NEMO, 741548352, "a5c435f294eea8f88ce68dd27b8c3bfea7f777cb2fbba04fcd30eaa555f429ae"),
}


def verified_inputs(args):
    if hashlib.sha256(CORPUS.read_bytes()).hexdigest() != MANIFEST_SHA:
        raise ValueError("Rebuild the seven bundled English clips with fixtures.py --hearth-only")
    score.languages(CORPUS, True)
    files = [(CORPUS, "manifest.tsv", MANIFEST_SHA, None)]
    with CORPUS.open(encoding="utf8", newline="") as manifest:
        for row in csv.DictReader(manifest, delimiter="\t"):
            name = "wavs/" + row["id"] + ".wav"
            files.append((CORPUS.parent / name, name, row["sha256"], name))
    for engine in args.engines:
        name, size, digest = MODELS[engine]
        source = args.cohere if engine == "cohere" else args.nemo
        with source.open("rb") as data:
            if source.stat().st_size != size or hashlib.file_digest(data, "sha256").hexdigest() != digest:
                raise ValueError(f"Unexpected weights for {name}")
        files.append((source, f"{engine}/{name}", digest, COHERE if engine == "cohere" else "nemotron.gguf"))
    return files


def command(device, *args, timeout=240):
    # Never include adb's serial-bearing command line in a report or exception.
    try:
        p = subprocess.run([*device, *args], stdin=subprocess.DEVNULL, capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        raise TimeoutError(f"adb {args[0]} timed out after {timeout} s") from None
    text = p.stdout.decode("utf8", "replace").strip()
    if p.returncode:
        raise RuntimeError(f"adb {args[0]} failed, exit {p.returncode}")
    return text


def stage(device, files, device_dir):
    def shell(cmd):
        return command(device, "shell", "-T", cmd)
    temp = shell("mktemp -d /data/local/tmp/hearth-i8mm.XXXXXXXX")
    if not re.fullmatch(r"/data/local/tmp/hearth-i8mm\.[A-Za-z0-9]{8}", temp):
        raise ValueError("Unexpected staging directory")
    fixture = temp + "/fixture"
    try:
        for source, relative, digest, cached in files:
            print("Staging", relative, flush=True)
            src = fixture
            if device_dir and cached:
                src = f"{device_dir}/{cached}"
            else:
                command(device, "push", "-Z", str(source.resolve()), fixture)
            dest = f"{TARGET}/{relative}"
            copy = (f"mkdir -p {dest.rsplit('/', 1)[0]} && cat > {dest}.part && "
                    f"test $(sha256sum {dest}.part | cut -d' ' -f1) = {digest} && mv {dest}.part {dest}")
            shell(f"cat {src} | run-as {PACKAGE} sh -c {shlex.quote(copy)}")
    finally:
        shell(f"rm -f {fixture} && rmdir {temp}")


def run_pass(device, engine, variant, number, expect_fallback):
    def shell(cmd):
        return command(device, "shell", "-T", cmd)
    for _ in range(30):
        start = replay.thermal(shell)
        if start["thermal"] < 2 and start["battery_C"] < 40:
            break
        time.sleep(10)
    else:
        raise RuntimeError("Phone did not cool down")
    print(engine, variant, number, start, flush=True)
    token = secrets.token_hex(8)
    packed = variant == "auto" and not expect_fallback
    raw = command(device, "shell", "-T", "am", "instrument", "-w", "-r", "-e", "class", TEST,
                  "-e", "hearthI8mm", engine, "-e", "variant", variant, "-e", "pass", str(number),
                  "-e", "token", token, "-e", "expectI8mm", str(packed).lower(),
                  f"{PACKAGE}/androidx.test.runner.AndroidJUnitRunner", timeout=450)
    if ("OK (1 test)" not in raw or "INSTRUMENTATION_STATUS_CODE: 0" not in raw or
            "INSTRUMENTATION_STATUS_CODE: -" in raw):
        print(raw[-2500:])
        raise RuntimeError(f"{engine} {variant} instrumentation failed or skipped")
    stop = replay.thermal(shell)
    if stop["thermal"] >= 3:
        raise RuntimeError("Severe thermal status")
    result = json.loads(shell(f"run-as {PACKAGE} cat {TARGET}/result.json"))
    if result["token"] != token or result["engine"] != engine or result["variant"] != variant:
        raise ValueError("Stale instrumentation output")
    rows = result["rows"]
    if len(rows) != 7 or any(r["run"] != number or r["engine"] != f"{engine}-{variant}" or
                             r["model_sha256"] != MODELS[engine][2] for r in rows):
        raise ValueError("Incomplete or mismatched clip measurements")
    for row in rows:
        if ("I8MM" in row["execution"]) != packed:
            raise ValueError("Native dispatch differs from expected variant")
        if variant == "auto" and expect_fallback:
            # This is a fallback smoke test. Do not claim a speedup from timing the same kernel twice.
            row["engine"] = f"{engine}-auto-unpacked"
            row["protocol"] = None
        row.update(start=start, stop=stop)
    print(f"{sum(r['ms'] for r in rows):.1f} ms", rows[0]["execution"], stop, flush=True)
    return rows


def compare_text(rows, baseline):
    control = {(r["run"], r["id"]): r["text"] for r in rows if r["engine"] == baseline}
    changed, changed_words = [], []
    for row in rows:
        if row["engine"] == baseline:
            continue
        key = row["run"], row["id"]
        old, new = control.pop(key), row["text"]
        if old != new:
            changed.append(key)
            if score.hex_score.words(old) != score.hex_score.words(new):
                changed_words.append(key)
    if control:
        raise ValueError("Unpaired transcripts")
    return dict(pairs=len(rows) // 2, changed_text=changed, changed_words=changed_words)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    parser.add_argument("--serial")
    parser.add_argument("--adb", default=os.environ.get("ADB") or (str(Path(sdk)/"platform-tools/adb") if sdk else "adb"))
    parser.add_argument("--engines", choices=list(MODELS), nargs="+", default=list(MODELS))
    parser.add_argument("--cohere", type=Path, default=ROOT / "build/hex-match/models/hex" / COHERE)
    parser.add_argument("--nemo", type=Path, default=ROOT / "build/release-desktop-1.1.0/nemotron.gguf")
    parser.add_argument("--device-dir", help="Reuse verified CLI weights and wavs/ under /data/local/tmp/<dir>")
    parser.add_argument("--rounds", type=int, choices=range(1, 7), default=2)
    parser.add_argument("--out", type=Path, default=ROOT / "build/i8mm/android-smoke")
    parser.add_argument("--expect-fallback", action="store_true", help="Require auto to use a non-I8MM backend")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check-only", action="store_true")
    mode.add_argument("--stage-only", action="store_true")
    mode.add_argument("--skip-stage", action="store_true")
    args = parser.parse_args()
    if args.device_dir and not re.fullmatch("/data/local/tmp/[a-zA-Z0-9_-]+", args.device_dir):
        parser.error("Specify one staging directory below /data/local/tmp")
    if len(set(args.engines)) != len(args.engines):
        parser.error("Duplicate engine")
    if not args.check_only and not args.serial:
        parser.error("--serial is required for device tests")
    files = verified_inputs(args)
    print("Verified", len(files), "local inputs", flush=True)
    if args.check_only:
        return
    device = [args.adb, "-s", args.serial]
    if not args.skip_stage:
        stage(device, files, args.device_dir)
    if args.stage_only:
        return
    args.out.mkdir(parents=True, exist_ok=True)
    for engine in args.engines:
        path = args.out / f"{engine}.jsonl"
        with path.open("x", encoding="utf8", newline="\n") as log:
            for number in range(1, args.rounds + 1):
                for variant in (("control", "auto") if number % 2 else ("auto", "control")):
                    for row in run_pass(device, engine, variant, number, args.expect_fallback):
                        log.write(json.dumps(row, ensure_ascii=False, allow_nan=False) + "\n")
                    log.flush()
        result = score.score(CORPUS, [path], f"{engine}-control", verify=True, expected_runs=args.rounds)
        score.report(result)
        result["paired_text"] = compare_text(
            [json.loads(line) for line in path.read_text(encoding="utf8").splitlines()], result["baseline"])
        print(engine, result["paired_text"], flush=True)
        (args.out / f"{engine}-summary.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf8")


if __name__ == "__main__":
    main()
