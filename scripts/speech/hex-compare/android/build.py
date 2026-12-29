#!/usr/bin/env python3
"""Build the Android arm64 Hearth comparator from the repo root.

    python scripts/speech/hex-compare/android/build.py --ndk <Android NDK path>

Build :app:assemblePlayQa first. This copies the exact APK runtimes.
Build the optional benchmark bridge separately and place its .so next to
hearthbench. No model, deployment or device operations occur here.
"""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import subprocess
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[4]
SOURCE = Path("common-jni/src/main/cpp")
APK = ROOT / "app/build/outputs/apk/play/qa/app-play-arm64-v8a-qa.apk"
OUT = ROOT / "build/hex-match/android-hearth"
LIBS = (
    "c++_shared", "hearth_whisper_dotprod", "hearth_transcribe_cpp",
    "hearth_transcribe_cpp_dotprod", "hearth_nemotron", "hearth_nemotron_dotprod",
    "hearth_qwen", "hearth_tinyasr", "hearth_transcribepsy",
    "hearth_transcribepsy_dotprod", "onnxruntime",
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--apk", type=Path, default=APK)
    parser.add_argument("--output", type=Path, default=OUT)
    args = parser.parse_args()
    if args.ndk is None:
        parser.error("Set ANDROID_NDK_HOME or pass --ndk (tested with 27.0.12077973)")
    host = platform.system().lower()
    compiler = args.ndk.resolve() / f"toolchains/llvm/prebuilt/{host}-x86_64/bin/clang++"
    if host == "windows":
        compiler = compiler.with_suffix(".exe")
    if not compiler.is_file():
        parser.error(f"Missing NDK compiler at {compiler}")
    if not args.apk.is_file():
        parser.error(f"Missing Android arm64 Play QA build at {args.apk}")
    dest = args.output.resolve()
    dest.mkdir(parents=True, exist_ok=True)
    exe = dest / "hearthbench"
    subprocess.run([
        str(compiler), "--target=aarch64-linux-android28", "-std=c++17", "-O3",
        "-DNDEBUG", "-fPIE", "-pie", "-Wall", "-Wextra", f"-I{SOURCE}",
        f"-I{SOURCE}/whisper/upstream/include", f"-I{SOURCE}/whisper/upstream/ggml/include",
        "scripts/speech/hex-compare/android/hearthbench.cpp", f"{SOURCE}/speech/speech_session.cpp",
        f"{SOURCE}/common/engine_interface.cpp", f"{SOURCE}/common/json_utils.cpp",
        "-ldl", "-llog", "-Wl,-z,max-page-size=16384", "-o", str(exe),
    ], cwd=ROOT, check=True)
    print(hashlib.sha256(exe.read_bytes()).hexdigest(), exe.name)
    with ZipFile(args.apk) as apk:
        # Earlier APKs predate these independent CPU engines.
        extra = tuple(lib for lib in ("hearth_parakeet", "hearth_tstt",
                                      "hearth_transcribe_cpp_i8mm_q8", "hearth_nemotron_i8mm_q8")
                      if f"lib/arm64-v8a/lib{lib}.so" in apk.namelist())
        for lib in LIBS + extra:
            name = f"lib{lib}.so"
            data = apk.read(f"lib/arm64-v8a/{name}")
            (dest / name).write_bytes(data)
            print(hashlib.sha256(data).hexdigest(), name)


if __name__ == "__main__":
    main()
