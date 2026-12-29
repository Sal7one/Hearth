#!/usr/bin/env python3
"""Build SPE Labs tstt for Android arm64, using only the NDK and a pinned source checkout."""
import argparse
import concurrent.futures
import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
OUTPUT = ROOT / "build/alternatives/tstt"
REVISION = "25a4f6602c93e3d04a7bf45077aecb45f444cc42"
REPO = "https://github.com/spelabs-ai/tstt.git"


def sources(tree: Path):
    if not tree.exists():
        tree.mkdir(parents=True)
        subprocess.run(["git", "init", "-q", tree], check=True)
        subprocess.run(["git", "-C", tree, "fetch", "--depth=1", REPO, REVISION], check=True)
        subprocess.run(["git", "-C", tree, "-c", "core.autocrlf=false", "checkout",
                        "--detach", REVISION], check=True)
    git = ["git", "-C", tree]
    if subprocess.check_output(git + ["rev-parse", "HEAD"], text=True).strip() != REVISION:
        raise SystemExit(f"Expected tstt {REVISION} in {tree}")
    if subprocess.check_output(git + ["status", "--porcelain", "--untracked-files=all",
                                      "--ignored", "--", "src", "LICENSE"]):
        raise SystemExit(f"Modified tstt sources in {tree}")


def build(ndk: Path, out: Path, jobs: int, library_only: bool):
    tree = out / "src"
    sources(tree)
    shutil.copyfile(tree / "LICENSE", out / "tstt-LICENSE.txt")
    tag = {"Windows": "windows", "Linux": "linux", "Darwin": "darwin"}[platform.system()]
    tools = ndk / "toolchains/llvm/prebuilt" / (tag + "-x86_64") / "bin"
    suffix = ".exe" if sys.platform == "win32" else ""
    cc = [tools / ("clang" + suffix), "--target=aarch64-linux-android28"]
    src = tree / "src"
    common = ["-std=c99", "-fPIC", "-fvisibility=hidden", "-ffunction-sections", "-fdata-sections",
              "-fstack-protector-strong", "-D_FORTIFY_SOURCE=2", "-Wall", "-Wextra",
              "-Wno-unused-function", "-I", src]
    base = ["-O3", "-march=armv8-a", "-DTSTT_DISPATCH_ARM64", "-DTSTT_COHERE"]
    units = [(name, name, base) for name in ("frontend", "model", "dispatch", "threads")]
    # Follow upstream's per-object dispatch. Keep the rest of the library ARMv8.0-safe.
    for variant, name, arch, flags in (
        ("neon", "kernels", "armv8-a", ["-DTSTT_NO_DOTPROD", "-DTSTT_EMIT_ARM64_TABLES"]),
        ("dotprod", "kernels_arm64_sdot", "armv8.2-a+dotprod", []),
        ("fp16", "kernels_arm64_fp16", "armv8.2-a+dotprod+fp16", []),
    ):
        units.append(("kernels_" + variant, name, [
            "-O2", "-fno-tree-vectorize", "-march=" + arch, "-DTSTT_KNAME=tstt_kernels_" + variant,
            *flags]))

    def compile_unit(unit):
        obj, name, flags = unit
        dest = out / (obj + ".o")
        subprocess.run([*cc, *common, *flags, "-c", src / (name + ".c"), "-o", dest], check=True)
        return dest

    with concurrent.futures.ThreadPoolExecutor(jobs) as pool:
        objects = list(pool.map(compile_unit, units))
    archive = out / "libtstt.a"
    temporary = archive.with_suffix(".new.a")
    temporary.unlink(missing_ok=True)
    subprocess.run([tools / ("llvm-ar" + suffix), "rcsD", temporary, *objects], check=True)
    temporary.replace(archive)
    artifacts = [archive]
    if not library_only:
        exe = out / "tsttbench"
        subprocess.run([*cc, *common, *base, "-fPIE", "-pie", f'-DTSTT_REV="{REVISION}"',
                        HERE / "tsttbench.c", archive, "-lm", "-Wl,-z,max-page-size=16384",
                        "-Wl,-z,relro,-z,now,--gc-sections,--build-id=sha1", "-s", "-o", exe], check=True)
        artifacts.append(exe)
    for path in artifacts:
        print(hashlib.sha256(path.read_bytes()).hexdigest(), path)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--out", type=Path, default=OUTPUT)
    parser.add_argument("--jobs", type=int, default=3)
    parser.add_argument("--library-only", action="store_true")
    args = parser.parse_args()
    if not args.ndk or not args.ndk.is_dir():
        parser.error("set --ndk or ANDROID_NDK_HOME to your Android NDK directory")
    build(args.ndk.resolve(), args.out.resolve(), args.jobs, args.library_only)
