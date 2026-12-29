#!/usr/bin/env python3
"""Build, validate and optionally stage the Parakeet Android speech plugin."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

from android_core import (ARCH, ARCHIVE_SHA, HEX_PIN, HEX_PINS, NDK, PIN, PREFIX, ROOT, SUFFIX,
                          URL, WORK, build_core, prepare, run, sha)

sys.path.insert(0, str(ROOT / "scripts"))
from native_abis import source_set_digest, verify_elf

LIB = "libhearth_parakeet.so"
NATIVE = ROOT / "common-jni/src/main"
CPP = NATIVE / "cpp"
BACKEND = CPP / "speech/parakeet/parakeet_backend.cpp"
NOTICES = NATIVE / "assets/licenses/parakeet"
HERE = Path(__file__).resolve().parent
SOURCES = [BACKEND, BACKEND.with_name("versions.h"), BACKEND.with_name("live_config.h"), CPP / "speech/backend_abi.h",
           CPP / "speech/backends/backend_guard.h", CPP / "speech/utterance_segmenter.h",
           CPP / "common/audio_gate.h", CPP / "common/pcm_validation.h",
           HERE / "android_core.py", HERE / "build.py", HERE / "exports.map"]


def snapshot():
    # Existing Windows checkouts can predate the LF rules in .gitattributes.
    # Pin the same text bytes a fresh checkout will have on every host.
    return {p.relative_to(ROOT).as_posix(): sha(p.read_bytes().replace(b"\r\n", b"\n")) for p in SOURCES}


def link(folder, ndk):
    tools = ndk / PREFIX
    run(tools / ("clang++" + SUFFIX), "--target=aarch64-linux-android28", "-std=c++17",
        "-DTRANSCRIBE_STATIC", "-O3", "-DNDEBUG", "-fvisibility=hidden", "-fvisibility-inlines-hidden",
        "-ffunction-sections", "-fdata-sections", "-fPIC", "-shared", "-Isrc/include",
        f"-ffile-prefix-map={ROOT.as_posix()}=hearth", BACKEND.as_posix(),
        "-Wl,--start-group", "out/src/libtranscribe.a", "out/ggml/src/libggml.a",
        "out/ggml/src/libggml-cpu.a", "out/ggml/src/libggml-base.a", "-Wl,--end-group",
        "-landroid", "-llog", "-Wl,--gc-sections", "-Wl,--exclude-libs,ALL", "-Wl,--no-undefined",
        "-Wl,-z,max-page-size=16384", f"-Wl,-soname,{LIB}", "-Wl,--build-id=sha1",
        f"-Wl,--version-script={(HERE / 'exports.map').as_posix()}", "-o", LIB, cwd=folder)
    run(tools / ("llvm-strip" + SUFFIX), "--strip-unneeded", LIB, cwd=folder)


def validate(folder, ndk, inputs):
    binary = folder / LIB
    data = binary.read_bytes()
    verify_elf(ARCH, data)
    if any(path.encode() in data for path in (str(ROOT), ROOT.as_posix(), ndk.as_posix())):
        raise ValueError("Plugin contains an absolute build path")
    if PIN.encode() not in data or f'HEARTH_PARAKEET_ANDROID_REVISION "{PIN}"' not in (
            BACKEND.with_name("versions.h").read_text()):
        raise ValueError("Adapter and transcribe.cpp revisions must match")
    readelf = ndk / PREFIX / ("llvm-readelf" + SUFFIX)
    elf = subprocess.check_output([readelf, "-W", "-l", "-d", "--dyn-syms", binary], text=True)
    needed = sorted(re.findall(r"\(NEEDED\).*?\[(.*?)\]", elf))
    allowed = {"libandroid.so", "liblog.so", "libc++_shared.so", "libm.so", "libdl.so", "libc.so"}
    if set(needed) - allowed or re.findall(r"\(SONAME\).*?\[(.*?)\]", elf) != [LIB]:
        raise ValueError(f"Unexpected Android dependencies or library name: {needed}")
    exports = sorted(line.split()[-1] for line in elf.splitlines()
                     if re.search(r"\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+", line))
    aligns = [int(line.split()[-1], 16) for line in elf.splitlines() if line.strip().startswith("LOAD ")]
    if exports != ["hearth_speech_backend_v1"] or not aligns or min(aligns) < 16384:
        raise ValueError(f"Check Parakeet exports and ELF alignment: {exports}, {aligns}")
    notices = {name + "-LICENSE.txt": (folder / original).read_bytes().replace(b"\r\n", b"\n")
               for name, original in {
                   "transcribe.cpp": "src/LICENSE", "ggml": "src/ggml/LICENSE",
                   "miniz": "src/src/third_party/miniz/LICENSE",
                   "silero-vad": "src/src/third_party/silero_vad/LICENSE", "Hex": "LICENSE",
               }.items()}
    notices["README.txt"] = (
        "Hearth Parakeet CPU speech adapter for Android arm64-v8a. No model weights included.\n"
        f"Runtime: https://github.com/anomalyco/transcribe.cpp/tree/{PIN}\n"
        f"Hex Android patches: https://github.com/anomalyco/hex/tree/{HEX_PIN}/android/app/src/main/cpp\n"
        "The patches disable debugger launches and limit the native registry to Parakeet.\n"
        "Native sources and patches are MIT licensed. Model weights have separate terms.\n"
        "See runtime-build.json and scripts/speech/parakeet/README.md for source pins and rebuild steps.\n"
    ).encode("utf-8")
    artifact = dict(abi=ARCH, file=LIB, bytes=len(data), sha256=sha(data), acceleration="cpu",
                    dependencies=needed, minPageAlignment=min(aligns), sourceSetSha256=source_set_digest(inputs))
    manifest = dict(abi=2, architectures=[ARCH], backends=["parakeet"], publicExports=exports,
                    sourceArchive=URL, sourceArchiveSha256=ARCHIVE_SHA, sourceRevision=PIN,
                    hexRevision=HEX_PIN, hexSources=HEX_PINS, adapterSources=inputs, ndk=NDK,
                    api=28, march="armv8-a", modelWeightsIncluded=False, artifacts=[artifact],
                    notices={name: sha(content) for name, content in notices.items()})
    notices["runtime-build.json"] = (json.dumps(manifest, indent=2) + "\n").encode("utf-8")
    if inputs != snapshot():
        raise ValueError("Source changed during the build")
    return data, notices


def publish(data, notices):
    libroot = NATIVE / "jniLibs"
    manifest = libroot / "SHA256SUMS"
    # Only update this plugin. Do not bless an unrelated changed binary.
    lines = manifest.read_text(encoding="utf-8").splitlines()
    key = f"{ARCH}/{LIB}"
    updated = [line for line in lines if line.split(None, 1)[1] != key]
    updated.append(f"{sha(data)}  {key}")
    updated.sort(key=lambda line: line.split(None, 1)[1])
    NOTICES.mkdir(parents=True, exist_ok=True)
    for name, content in notices.items():
        (NOTICES / name).write_bytes(content)
    (libroot / ARCH / LIB).write_bytes(data)
    manifest.write_bytes(("\n".join(updated) + "\n").encode("utf-8"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.getenv("ANDROID_NDK_HOME"))
    parser.add_argument("--archive", type=Path, help="Verified transcribe.cpp tar.gz for an offline rebuild")
    parser.add_argument("--hex-source", type=Path, help="Existing checkout with Hex's pinned patches and license")
    parser.add_argument("--jobs", type=int, default=4)
    parser.add_argument("--stage", action="store_true", help="Update common-jni, license assets and checksums")
    args = parser.parse_args()
    if not args.ndk or args.jobs < 1:
        parser.error("Specify the Android NDK and a positive job count")
    ndk = args.ndk.resolve()
    inputs = snapshot()
    WORK.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=WORK) as tmp:
        folder = Path(tmp)
        prepare(folder, args.archive, args.hex_source)
        build_core(folder, ndk, args.jobs)
        link(folder, ndk)
        data, notices = validate(folder, ndk, inputs)
        (WORK / LIB).write_bytes(data)
        (WORK / "runtime-build.json").write_bytes(notices["runtime-build.json"])
        if args.stage:
            publish(data, notices)
        print(f"{len(data)} bytes, SHA-256 {sha(data)}, staged={args.stage}")


if __name__ == "__main__":
    main()
