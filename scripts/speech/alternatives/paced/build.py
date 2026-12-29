"""Cross-compile the paced 16 kHz replay utility from an Android NDK."""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import subprocess

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.getenv("ANDROID_NDK_HOME"))
    args = parser.parse_args()
    if not args.ndk:
        parser.error("Set ANDROID_NDK_HOME or pass --ndk")
    host = platform.system().lower()
    compiler = args.ndk / f"toolchains/llvm/prebuilt/{host}-x86_64/bin/clang++"
    if host == "windows":
        compiler = compiler.with_suffix(".exe")
    if not compiler.is_file():
        parser.error(f"Missing compiler {compiler}")

    source = ROOT / "common-jni/src/main/cpp"
    out = ROOT / "build/alternatives/paced/pacedbench"
    out.parent.mkdir(exist_ok=True, parents=True)
    subprocess.run([
        compiler.resolve(), "--target=aarch64-linux-android28", "-std=c++17", "-O3",
        "-DNDEBUG", "-fPIE", "-pie", "-Wall", "-Wextra", "-I", source,
        HERE / "pacedbench.cpp", source / "speech/speech_session.cpp",
        source / "common/engine_interface.cpp", source / "common/json_utils.cpp",
        "-ldl", "-llog", "-Wl,-z,max-page-size=16384", "-o", out,
    ], check=True)
    print(hashlib.sha256(out.read_bytes()).hexdigest(), out)


if __name__ == "__main__":
    main()
