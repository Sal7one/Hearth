#!/usr/bin/env python3
"""Build the isolated ARM64 CrispASR comparator. No APK or phone access."""

import argparse
import hashlib
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess

HERE = Path(__file__).resolve().parent
WORK = HERE.parents[3] / "build/alternatives/crispasr"
SRC = WORK / "src"
REVISION = "aabd3aa3b0b40a48034de91737e7ec0c6f25cdbf"
GGML = "abbef7995b463e47c98e96005504a583612fda0e"
# GGUFs converted by cstr. See README for the corresponding model licenses.
MODELS = {
    "110m": ("parakeet-tdt_ctc-110m-GGUF", "6432cc0f804c91dae1e8d4dacf27c02c3627a7e7",
             "parakeet-tdt_ctc-110m-q8_0.gguf", 126617600,
             "5f98a5f29a02c8164ff2288a24bf24f98c7cd9ffd1a206747b9360d0193cfc78"),
    "phonon2": ("phonon2-GGUF", "3ed3e6ad6e7ce63affffeede37328ff756efaa2f",
                "phonon2-q8_0.gguf", 674342560,
                "a8c4a874195b83604ceb5d87c0e9b5ddf641ef1d5ec2d8e1ca2a040d25b2563a"),
    "xasr": ("x-asr-zh-en-GGUF", "acb1a95eac809719a2c86d1048471f96fc6444ad",
             "x-asr-zh-en-q8_0.gguf", 168189920,
             "1ca120084a1517cf02d96e44cdd9a9544f0c887f6d0149c9f85d151be6833a61"),
}


def sha256(path):
    with path.open("rb") as data:
        return hashlib.file_digest(data, "sha256").hexdigest()


def prepare_sources(fetch):
    if fetch and not SRC.exists():
        subprocess.run(["git", "init", SRC], check=True)
        git = ["git", "-C", SRC, "-c", "core.autocrlf=false"]
        subprocess.run([*git, "remote", "add", "origin",
                        "https://github.com/CrispStrobe/CrispASR.git"], check=True)
        subprocess.run([*git, "fetch", "--depth=1", "--filter=blob:none", "origin", REVISION], check=True)
        subprocess.run([*git, "sparse-checkout", "set", "--cone", "src", "include", "ggml"], check=True)
        subprocess.run([*git, "checkout", "--detach", REVISION], check=True)
        subprocess.run([*git, "submodule", "update", "--init", "--depth=1", "--", "ggml"], check=True)
    for directory, revision in [(SRC, REVISION), (SRC / "ggml", GGML)]:
        if not (directory / ".git").exists():
            raise SystemExit(f"Missing {directory} at {revision}. Use --fetch on a fresh build directory.")
        git = ["git", "-C", directory]
        if (subprocess.check_output([*git, "rev-parse", "HEAD"], text=True).strip() != revision or
                subprocess.check_output([*git, "status", "--porcelain"])):
            raise SystemExit(f"Expected clean {directory} at {revision}")
        print(directory, revision)


def fetch_model(name):
    repo, revision, filename, size, digest = MODELS[name]
    path = WORK / filename
    if not path.exists():
        temp = path.with_suffix(".gguf.partial")
        url = f"https://huggingface.co/cstr/{repo}/resolve/{revision}/{filename}"
        subprocess.run(["curl", "-fsSL", "--retry", "3", "--proto", "=https", "--max-filesize",
                        str(size), "--output", temp, url], check=True)
        if temp.stat().st_size != size or sha256(temp) != digest:
            raise SystemExit(f"Incorrect size or hash for {temp}")
        temp.replace(path)
    elif path.stat().st_size != size or sha256(path) != digest:
        raise SystemExit(f"Incorrect size or hash for {path}")
    print(digest, filename)


def verify_binary(binary, tools):
    subprocess.run([tools / "llvm-strip", "--strip-debug", binary], check=True)
    elf = subprocess.check_output([tools / "llvm-readelf", "-hld", binary], text=True)
    loads = [int(line.split()[-1], 16) for line in elf.splitlines() if line.strip().startswith("LOAD ")]
    libs = set(re.findall(r"Shared library: \[([^]]+)\]", elf))
    if ("AArch64" not in elf or not loads or min(loads) < 16384 or
            not libs or libs - {"libc.so", "libm.so", "libdl.so", "liblog.so"}):
        raise SystemExit(f"Unexpected Android ELF in {binary}: {libs}, {loads}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--fetch", action="store_true", help="Fetch source into the ignored build tree")
    parser.add_argument("--models", nargs="+", choices=MODELS, default=[],
                        help="Download missing benchmark models and verify their SHA-256")
    parser.add_argument("--dotprod", action="store_true", help="Require ARMv8.2-A with dot product and FP16")
    args = parser.parse_args()
    if not args.ndk:
        parser.error("Set ANDROID_NDK_HOME or pass --ndk")
    ndk = args.ndk.resolve()
    tools = ndk / "toolchains/llvm/prebuilt" / (platform.system().lower() + "-x86_64") / "bin"
    if not tools.is_dir():
        parser.error(f"Missing NDK toolchain under {tools}")
    prepare_sources(args.fetch)
    out = WORK / ("out" if args.dotprod else "out-baseline")
    arch = "armv8.2-a+dotprod+fp16" if args.dotprod else "armv8-a"
    sdk_bin = ndk.parents[1] / "cmake/3.22.1/bin"
    cmake = shutil.which("cmake", path=str(sdk_bin)) or "cmake"
    ninja = shutil.which("ninja", path=str(sdk_bin)) or shutil.which("ninja")
    if ninja is None:
        parser.error("Install Ninja or Android SDK CMake 3.22.1")
    subprocess.run([cmake, "-S", HERE, "-B", out, "-G", "Ninja",
                    f"-DCRISPASR_ROOT={SRC.as_posix()}",
                    f"-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}/build/cmake/android.toolchain.cmake",
                    f"-DCMAKE_MAKE_PROGRAM={Path(ninja).as_posix()}", "-DANDROID_ABI=arm64-v8a",
                    "-DANDROID_PLATFORM=android-28", "-DANDROID_STL=c++_static",
                    "-DCMAKE_BUILD_TYPE=Release", f"-DGGML_CPU_ARM_ARCH={arch}"], check=True)
    runners = ("crispasr-bench", "crispasr-xbench")
    subprocess.run([cmake, "--build", out, "--target", *runners, "-j3"], check=True)
    for runner in runners:
        verify_binary(out / runner, tools)
        print(sha256(out / runner), out / runner, arch)
    for source, dest in [(SRC / "LICENSE", "CrispASR-LICENSE.txt"),
                         (SRC / "ggml/LICENSE", "ggml-LICENSE.txt"),
                         (SRC / "THIRD_PARTY_NOTICES.txt", "THIRD_PARTY_NOTICES.txt")]:
        shutil.copyfile(source, out / dest)
    for name in args.models:
        fetch_model(name)


if __name__ == "__main__":
    main()
