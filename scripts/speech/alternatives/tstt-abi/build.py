#!/usr/bin/env python3
"""Build and verify the arm64 tstt plugin for Hearth Bench."""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import re
import runpy
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
BACKEND = ROOT / "common-jni/src/main/cpp/speech/tstt"
OUT = ROOT / "build/alternatives/tstt-abi"


def build(ndk, out, jobs):
    upstream = runpy.run_path(str(HERE.parent / "tstt/build.py"))
    revision = upstream["REVISION"]
    if f'#define HEARTH_TSTT_REVISION "{revision}"' not in (BACKEND / "versions.h").read_text():
        raise SystemExit("Backend revision differs from the pinned tstt build")
    base = upstream["OUTPUT"]
    upstream["build"](ndk, base, jobs, library_only=True)
    out.mkdir(parents=True, exist_ok=True)
    tag = platform.system().lower() + "-x86_64"
    tools = ndk / "toolchains/llvm/prebuilt" / tag / "bin"
    suffix = ".exe" if sys.platform == "win32" else ""
    library = out / "libhearth_tstt.so"
    subprocess.run([
        tools / ("clang++" + suffix), "--target=aarch64-linux-android28",
        "-std=c++17", "-O3", "-fPIC", "-fvisibility=hidden", "-march=armv8-a",
        "-Wall", "-Wextra", "-ffunction-sections", "-fdata-sections",
        "-D_FORTIFY_SOURCE=2", "-fstack-protector-strong", "-shared",
        "-I", base / "src/src", BACKEND / "tstt_backend.cpp", base / "libtstt.a", "-lm",
        "-Wl,--no-undefined,--gc-sections,-z,now,-z,relro,-z,max-page-size=16384",
        f"-Wl,--version-script={HERE / 'exports.map'},-soname,{library.name}",
        "-Wl,--build-id=sha1", "-s", "-o", library,
    ], check=True)
    program = subprocess.check_output([tools / ("llvm-readelf" + suffix), "-lW", library], text=True)
    loads = re.findall(r"^\s*LOAD\s+.*?(0x[0-9a-fA-F]+)\s*$", program, re.MULTILINE)
    if not loads or any(int(value, 16) < 16384 for value in loads):
        raise SystemExit("Expected 16 KiB aligned load segments")
    symbols = subprocess.check_output([tools / ("llvm-nm" + suffix), "-D", "--defined-only",
                                       library], text=True).splitlines()
    if [line.split()[-1] for line in symbols] != ["hearth_speech_backend_v1"]:
        raise SystemExit(f"Unexpected exports: {symbols}")
    (out / "tstt-LICENSE.txt").write_bytes((base / "src/LICENSE").read_bytes())
    print(hashlib.sha256(library.read_bytes()).hexdigest(), library)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--out", type=Path, default=OUT)
    parser.add_argument("--jobs", type=int, default=3)
    args = parser.parse_args()
    if not args.ndk or not args.ndk.is_dir():
        parser.error("set --ndk or ANDROID_NDK_HOME to your Android NDK directory")
    build(args.ndk.resolve(), args.out.resolve(), args.jobs)
