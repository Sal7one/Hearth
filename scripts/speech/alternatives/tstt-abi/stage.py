#!/usr/bin/env python3
"""Rebuild the ARM64 tstt app plugin and check or update its pinned assets."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
sys.path.insert(0, str(ROOT / "scripts"))
from native_abis import source_set_digest, verify_elf

NATIVE = ROOT / "common-jni/src/main"
CPP = NATIVE / "cpp"
ASSETS = NATIVE / "assets/licenses/tstt"
LIB = "libhearth_tstt.so"
ABI = "arm64-v8a"
NDK = "27.0.12077973"
LICENSE = "tstt-LICENSE.txt"
INPUTS = (
    CPP / "speech/tstt/tstt_backend.cpp", CPP / "speech/tstt/versions.h",
    CPP / "speech/backend_abi.h", CPP / "speech/backends/backend_guard.h",
    CPP / "speech/utterance_segmenter.h", CPP / "common/audio_gate.h", CPP / "common/pcm_validation.h",
    HERE.parent / "tstt/build.py", HERE / "build.py", HERE / "exports.map",
)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def snapshot():
    return {path.relative_to(ROOT).as_posix(): sha(path.read_bytes().replace(b"\r\n", b"\n"))
            for path in INPUTS}


def rebuild(ndk, out, jobs):
    if f"Pkg.Revision = {NDK}" not in (ndk / "source.properties").read_text().splitlines():
        raise ValueError(f"Use Android NDK {NDK}")
    inputs = snapshot()
    upstream = runpy.run_path(str(HERE.parent / "tstt/build.py"))
    runpy.run_path(str(HERE / "build.py"))["build"](ndk, out, jobs)
    data = (out / LIB).read_bytes()
    verify_elf(ABI, data)
    exe = "llvm-readelf.exe" if os.name == "nt" else "llvm-readelf"
    readelf = next((ndk / "toolchains/llvm/prebuilt").glob(f"*/bin/{exe}"))
    info = subprocess.check_output([readelf, "-dW", out / LIB], text=True)
    deps = sorted(re.findall(r"\(NEEDED\).*?\[(.*?)\]", info))
    if deps != ["libc++_shared.so", "libc.so", "libdl.so", "libm.so"]:
        raise ValueError(f"Unexpected dependencies: {deps}")
    if re.findall(r"\(SONAME\).*?\[(.*?)\]", info) != [LIB]:
        raise ValueError(f"Expected SONAME {LIB}")
    license_bytes = (out / LICENSE).read_bytes()
    source = upstream["OUTPUT"] / "src"
    upstream["sources"](source)
    if license_bytes != (source / "LICENSE").read_bytes() or inputs != snapshot():
        raise ValueError("Build inputs changed during compilation")
    artifact = dict(abi=ABI, file=LIB, bytes=len(data), sha256=sha(data), acceleration="cpu",
                    dependencies=deps, minPageAlignment=16384, sourceSetSha256=source_set_digest(inputs))
    manifest = dict(abi=2, architectures=[ABI], backends=["tstt"], publicExports=["hearth_speech_backend_v1"],
                    sourceRepository=upstream["REPO"], sourceRevision=upstream["REVISION"],
                    adapterSources=inputs, ndk=NDK, api=28, march="armv8-a",
                    runtimeKernels=["neon", "dotprod", "fp16"], modelWeightsIncluded=False,
                    artifacts=[artifact], notices={LICENSE: sha(license_bytes)})
    libroot = NATIVE / "jniLibs"
    checksums = libroot / "SHA256SUMS"
    key = f"{ABI}/{LIB}"
    # Leave the hashes of unrelated libraries intact even if a local binary has changed.
    lines = [line for line in checksums.read_text().splitlines() if line.split(None, 1)[1] != key]
    lines.append(f"{sha(data)}  {key}")
    lines.sort(key=lambda line: line.split(None, 1)[1])
    return {
        libroot / key: data,
        ASSETS / LICENSE: license_bytes,
        ASSETS / "runtime-build.json": (json.dumps(manifest, indent=2) + "\n").encode(),
        checksums: ("\n".join(lines) + "\n").encode(),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--jobs", type=int, default=3)
    parser.add_argument("--stage", action="store_true", help="Replace tracked assets after validation")
    args = parser.parse_args()
    if not args.ndk or not args.ndk.is_dir():
        parser.error("Set --ndk or ANDROID_NDK_HOME to the Android NDK directory")
    work = ROOT / "build/alternatives"
    work.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=work) as out:
        outputs = rebuild(args.ndk.resolve(), Path(out), args.jobs)
    for path, data in outputs.items():
        if args.stage:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
        elif not path.is_file() or path.read_bytes() != data:
            raise SystemExit(f"Rebuild differs from {path}")
    print("Staged tstt runtime" if args.stage else "Rebuild matches staged tstt runtime")


if __name__ == "__main__":
    main()
