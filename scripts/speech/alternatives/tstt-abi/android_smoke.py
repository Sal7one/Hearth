#!/usr/bin/env python3
"""Exercise the local tstt models in an already installed ARM64 common-jni test APK.

Run with Python 3.11+ and --serial SERIAL or use --check-only without adb.
No package installation, model download, microphone capture or app data changes
outside the dedicated test package. Staged inputs remain there for repeat runs.
"""
import argparse
import hashlib
import os
from pathlib import Path
import re
import runpy
import shlex
import subprocess

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
PINS = runpy.run_path(str(HERE.parent / "tstt/fetch.py"))["ASSETS"]
PACKAGE = "com.sal7one.common_jni.test"
TEST = "com.sal7one.common_jni.speech.TsttSpeechDeviceTest"
WAV = "fleurs-en-1994.wav"
WAV_SHA = "d60aa8aa316014d4a1fe9156a48ff51f18b8d3cdde16edefc965551bb1225302"
MODELS = {
    "tstt-conformer-small": "tiny.q8.tstt",
    "tstt-parakeet-110m": "accurate.q8.tstt",
    "tstt-cohere-nano-q8": "cohere_nano.q8.tstt",
}


def verified_inputs(models, cohere):
    files = [(ROOT / "app/src/main/assets/benchmark/audio/en/1994.wav", WAV, WAV_SHA)]
    for profile, name in MODELS.items():
        source = models / name
        if name == "cohere_nano.q8.tstt" and (cohere or not source.exists()):
            source = cohere or ROOT / "build/alternatives/tstt-cohere" / name
        size, expected = PINS[name]
        if source.stat().st_size != size:
            raise SystemExit(f"Unexpected model length for {source}")
        files.append((source, f"{profile}/{name}", expected))
    for source, _, expected in files:
        with source.open("rb") as data:
            if hashlib.file_digest(data, "sha256").hexdigest() != expected:
                raise SystemExit(f"Unexpected SHA-256 for {source}")
        print("Verified", source.name, flush=True)
    return files


def stage(device, files):
    # Avoid redirecting binary stdin through Windows adb shell, which truncates
    # at 0x1A. Pipe on-device between the shell and the test package instead.
    shell = [*device, "shell", "-T"]
    temp = subprocess.check_output([*shell, "mktemp", "-d", "/data/local/tmp/hearth-tstt.XXXXXXXX"],
                                   text=True, timeout=15).strip()
    if not re.fullmatch(r"/data/local/tmp/hearth-tstt\.[A-Za-z0-9]{8}", temp):
        raise SystemExit("Invalid device staging directory")
    fixture = temp + "/fixture"
    try:
        for source, relative, expected in files:
            # All device paths are fixed. No user-selected path enters the shell.
            dest = "files/tstt-smoke/" + relative
            parent = dest.rsplit("/", 1)[0]
            cmd = (f"mkdir -p {parent} && cat > {dest}.part && "
                   f"test $(sha256sum {dest}.part | cut -d' ' -f1) = {expected} && mv {dest}.part {dest}")
            print("Staging", relative, flush=True)
            subprocess.run([*device, "push", str(source.resolve()), fixture], timeout=240, check=True)
            subprocess.run([*shell, f"cat {fixture} | run-as {PACKAGE} sh -c {shlex.quote(cmd)}"],
                           stdin=subprocess.DEVNULL, timeout=240, check=True)
    finally:
        subprocess.run([*shell, "rm", "-f", fixture], timeout=15, check=True)
        subprocess.run([*shell, "rmdir", temp], timeout=15, check=True)


def main():
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial")
    parser.add_argument("--adb", default=str(Path(sdk) / "platform-tools/adb") if sdk else "adb")
    parser.add_argument("--models", type=Path, default=ROOT / "build/alternatives/tstt/models")
    parser.add_argument("--cohere", type=Path, help="Optional path to the Cohere Nano Q8 file")
    parser.add_argument("--check-only", action="store_true")
    args = parser.parse_args()
    if not args.check_only and not args.serial:
        parser.error("--serial is required for a device run")
    files = verified_inputs(args.models, args.cohere)
    if args.check_only:
        return
    device = [args.adb, "-s", args.serial]
    stage(device, files)
    result = subprocess.run([*device, "shell", "-T", "am", "instrument", "-w", "-r", "-e", "class", TEST,
                             "-e", "hearthTsttSmoke", "true", f"{PACKAGE}/androidx.test.runner.AndroidJUnitRunner"],
                            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, timeout=300, check=True)
    output = result.stdout.decode("utf8", "replace")
    print(output)
    # AndroidJUnitRunner can summarize a failed assumption as OK.
    if ("OK (1 test)" not in output or "INSTRUMENTATION_STATUS_CODE: 0" not in output
            or "INSTRUMENTATION_STATUS_CODE: -" in output):
        raise SystemExit("Instrumentation did not run and pass the real-model test")


if __name__ == "__main__":
    main()
