"""Stage and exercise three English GGUFs in an already installed common-jni test APK.

Run from Hearth with Python 3.11+:
    python scripts/speech/parakeet/android_smoke.py --serial SERIAL
Use --check-only to verify the local inputs without adb. No install, uninstall,
user files, microphone, network calls or global device settings are involved.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import subprocess

ROOT = Path(__file__).resolve().parents[3]
INPUTS = ROOT / "build/hex-match"
PACKAGE = "com.sal7one.common_jni.test"
TEST = "com.sal7one.common_jni.speech.GgufSpeechDeviceTest"
WAV = "fleurs-en-1994.wav"
MODELS = {
    "parakeet-tdt-ctc-110m": "parakeet-tdt_ctc-110m-Q8_0.gguf",
    "parakeet-unified-en-0.6b": "parakeet-unified-en-0.6b-Q8_0.gguf",
    "cohere-transcribe-2.0-nano-q8": "cohere-transcribe-2.0-nano-Q8_0.gguf",
}


def verified_inputs(folder, wav):
    records = ROOT / "docs/benchmarks/2026-12-28-hex/data/hex-weights.json"
    pins = {m["file"]: m for m in json.loads(records.read_text(encoding="utf8"))["models"]}
    files = [(wav, WAV, "87b07077bb93243d060a9711b36095a7b3be3530ef6035a3e91179c049293b3e")]
    for profile, name in MODELS.items():
        files.append((folder / name, f"{profile}/{name}", pins[name]["sha256"]))
    for source, _, expected in files:
        with source.open("rb") as data:
            if hashlib.file_digest(data, "sha256").hexdigest() != expected:
                raise SystemExit(f"Unexpected SHA-256 for {source}")
        print("Verified", source.name, flush=True)
    return files


def main():
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial")
    parser.add_argument("--adb", default=str(Path(sdk) / "platform-tools/adb") if sdk else "adb")
    parser.add_argument("--models", type=Path, default=INPUTS / "models/hex")
    parser.add_argument("--wav", type=Path, default=INPUTS / "corpus/wavs" / WAV)
    parser.add_argument("--check-only", action="store_true")
    args = parser.parse_args()
    if not args.check_only and not args.serial:
        parser.error("--serial is required for a device run")
    files = verified_inputs(args.models, args.wav)
    if args.check_only:
        return
    device = [args.adb, "-s", args.serial]
    adb = [*device, "shell", "-T"]
    # Windows adb shell truncates redirected binary stdin at byte 0x1A.
    # Push one file at a time and pipe on Android, keeping the staging file
    # inside a private temporary directory owned by the shell user.
    staging = subprocess.check_output([*adb, "mktemp", "-d", "/data/local/tmp/hearth-gguf.XXXXXXXX"],
                                      text=True, timeout=15).strip()
    if not re.fullmatch(r"/data/local/tmp/hearth-gguf\.[A-Za-z0-9]{8}", staging):
        raise SystemExit("Invalid device staging directory")
    temporary = staging + "/fixture"
    try:
        for source, relative, expected in files:
            dest = "files/gguf-smoke/" + relative
            parent = dest.rsplit("/", 1)[0]
            cmd = (f"mkdir -p {parent} && cat > {dest}.part && "
                   f"test $(sha256sum {dest}.part | cut -d' ' -f1) = {expected} && mv {dest}.part {dest}")
            print("Staging", relative, flush=True)
            subprocess.run([*device, "push", str(source), temporary], timeout=240, check=True)
            subprocess.run([*adb, f"cat {temporary} | run-as {PACKAGE} sh -c {shlex.quote(cmd)}"],
                           stdin=subprocess.DEVNULL, timeout=240, check=True)
    finally:
        subprocess.run([*adb, "rm", "-f", temporary], timeout=15, check=True)
        subprocess.run([*adb, "rmdir", staging], timeout=15, check=True)
    result = subprocess.run([*adb, "am", "instrument", "-w", "-r", "-e", "class", TEST,
                             "-e", "hearthGgufSmoke", "true", f"{PACKAGE}/androidx.test.runner.AndroidJUnitRunner"],
                            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, timeout=300, check=True)
    output = result.stdout.decode("utf8", "replace")
    print(output)
    # AndroidJUnitRunner can report an ignored test or failed assumption as OK.
    if "OK (1 test)" not in output or "INSTRUMENTATION_STATUS_CODE: 0" not in output or "INSTRUMENTATION_STATUS_CODE: -" in output:
        raise SystemExit("Instrumentation did not run and pass the real-model test")


if __name__ == "__main__":
    main()
