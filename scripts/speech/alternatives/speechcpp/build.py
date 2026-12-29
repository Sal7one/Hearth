#!/usr/bin/env python3
"""Build the isolated speech.cpp CPU benchmark for Android arm64-v8a."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess


HERE = Path(__file__).resolve().parent
WORK = HERE.parents[3] / "build/alternatives/speechcpp"
SOURCE = WORK / "source"
SPEECH = "94dd8f5fa0d622f88068a090306c3a88553d2dce"
GGML = "2e0321200c448d94b3528ff69e432125967a8430"


def git(path, *command):
    # Long upstream design note filenames can exceed MAX_PATH on Windows.
    return subprocess.check_output(
        ["git", "-c", "core.longpaths=true", "-C", path, *command], text=True,
    ).strip()


def checkout(path, name, revision, offline):
    head = ""
    if (path / ".git").exists():
        # A previous interrupted fetch can leave a clean, unborn repository.
        try:
            head = git(path, "rev-parse", "--verify", "--quiet", "HEAD")
        except subprocess.CalledProcessError as error:
            if error.returncode != 1:
                raise
    if not head:
        if offline:
            raise SystemExit(f"Missing offline dependency: {path}")
        if path.exists() and any(entry.name != ".git" for entry in path.iterdir()):
            raise SystemExit(f"Refusing to write into nonempty {path}")
        path.mkdir(parents=True, exist_ok=True)
        if not (path / ".git").exists():
            git(path, "init", "--quiet")
        git(path, "fetch", "--depth", "1", f"https://github.com/nyosegawa/{name}.git", revision)
        git(path, "checkout", "--detach", revision)
        head = git(path, "rev-parse", "HEAD")
    if head != revision:
        raise SystemExit(f"Expected {name} at {revision} in {path}")


def repacked_loader(out):
    """Group tensors by buffer type, so some CPU weights may use ggml's packed layout."""
    original = SOURCE / "src/common/model-file.cpp"
    data = original.read_text(encoding="utf-8")
    changes = [
        ('#include "model-file.h"', '#include "model-file.h"\n#include "encoder-repack.h"'),
        ("std::vector<ggml_backend_t> backends;", "std::vector<ggml_backend_buffer_type_t> backends;"),
        ("ggml_backend_t backend = place(name);", """auto * device = place(name);
        if (!device) continue;
        auto * backend = encoder_storage(device, architecture_, ggml_get_tensor(ctx_.get(), name), kReadPiece);"""),
        ("ggml_backend_alloc_ctx_tensors(kept_[i].get(), backends[i])",
         "ggml_backend_alloc_ctx_tensors_from_buft(kept_[i].get(), backends[i])"),
        ("ggml_backend_name(backends[i])", "ggml_backend_buft_name(backends[i])"),
        ("ggml_backend_buffer_set_usage(buffers_.back().get(), GGML_BACKEND_BUFFER_USAGE_WEIGHTS);",
         """ggml_backend_buffer_set_usage(buffers_.back().get(), GGML_BACKEND_BUFFER_USAGE_WEIGHTS);
        if (backends[i] == ggml_backend_cpu_repack_buffer_type()) verify_repack(kept_[i].get());"""),
    ]
    for before, after in changes:
        if data.count(before) != 1:
            raise SystemExit(f"Unexpected speech.cpp loader near {before}")
        data = data.replace(before, after)
    out.mkdir(exist_ok=True, parents=True)
    generated = out / "model-file-repacked.cpp"
    if not generated.exists() or generated.read_text(encoding="utf-8") != data:
        generated.write_text(data, encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--offline", action="store_true", help="Use previously fetched checkouts only")
    variant = parser.add_mutually_exclusive_group()
    variant.add_argument("--generic", action="store_true", help="Build for ARMv8.0 without dot product")
    variant.add_argument("--i8mm-repack", action="store_true", help="Use I8MM and repack Q8 encoder weights")
    parser.add_argument("--jobs", type=int, default=4)
    args = parser.parse_args()
    if not args.ndk or args.jobs <= 0:
        parser.error("Pass --ndk PATH or set ANDROID_NDK_HOME and use a positive job count")
    ndk = args.ndk.resolve()
    toolchain = ndk / "build/cmake/android.toolchain.cmake"
    if not toolchain.is_file():
        parser.error(f"Missing Android NDK toolchain at {toolchain}")
    suffix = ".exe" if os.name == "nt" else ""
    sdk_bin = ndk.parent.parent / "cmake/3.22.1/bin"

    def tool(name):
        binary = sdk_bin / (name + suffix)
        return str(binary) if binary.is_file() else name

    checkout(SOURCE, "speech.cpp", SPEECH, args.offline)
    if git(SOURCE, "rev-parse", "HEAD:ggml") != GGML:
        raise SystemExit("Unexpected ggml submodule reference")
    checkout(SOURCE / "ggml", "ggml", GGML, args.offline)
    for directory in (SOURCE, SOURCE / "ggml"):
        if git(directory, "status", "--porcelain", "--untracked-files=all", "--ignore-submodules=none"):
            raise SystemExit(f"Local changes in pinned source: {directory}")

    out = WORK / ("out-armv8" if args.generic else "out")
    arch = "armv8-a" if args.generic else "armv8.2-a+dotprod+fp16"
    if args.i8mm_repack:
        out = WORK / "out-i8mm"
        arch += "+i8mm"
        repacked_loader(out)
    subprocess.run([
        tool("cmake"), "-S", HERE, "-B", out, "-G", "Ninja",
        f"-DCMAKE_MAKE_PROGRAM={tool('ninja')}", f"-DCMAKE_TOOLCHAIN_FILE={toolchain.as_posix()}",
        f"-DSPEECHCPP_ROOT={SOURCE.as_posix()}", f"-DSPEECHCPP_REV={SPEECH}",
        "-DANDROID_PLATFORM=android-28", "-DANDROID_ABI=arm64-v8a", "-DANDROID_STL=c++_static",
        "-DCMAKE_BUILD_TYPE=Release", "-DGGML_NATIVE=OFF", "-DGGML_OPENMP=OFF",
        f"-DGGML_CPU_ARM_ARCH={arch}", "-DGGML_VULKAN=OFF", "-DGGML_LLAMAFILE=OFF",
        "-DGGML_CPU_REPACK=ON", f"-DHEARTH_I8MM_REPACK={'ON' if args.i8mm_repack else 'OFF'}",
    ], check=True)
    subprocess.run([tool("cmake"), "--build", out, "--target", "speechcpp-bench", "-j", str(args.jobs)],
                   check=True)
    exe = out / "speechcpp-bench"
    host = platform.system().lower() + "-x86_64"
    strip = ndk / "toolchains/llvm/prebuilt" / host / "bin" / ("llvm-strip" + suffix)
    subprocess.run([strip, "--strip-debug", exe], check=True)
    for path, name in [(SOURCE, "speech.cpp"), (SOURCE / "ggml", "ggml")]:
        shutil.copyfile(path / "LICENSE", out / (name + "-LICENSE.txt"))
    metadata = {
        "speech.cpp": SPEECH, "ggml": GGML, "arch": arch, "device": "cpu", "repacked": args.i8mm_repack,
        "ndk": next(line.partition("=")[2].strip() for line in (ndk / "source.properties").read_text().splitlines()
                    if line.startswith("Pkg.Revision")),
        "sha256": hashlib.sha256(exe.read_bytes()).hexdigest(), "size": exe.stat().st_size,
    }
    report = json.dumps(metadata, indent=2)
    (out / "speechcpp-bench.json").write_text(report + "\n", encoding="utf-8")
    print(exe)
    print(report)


if __name__ == "__main__":
    main()
