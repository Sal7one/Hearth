#!/usr/bin/env python3
"""Build Hex's unmodified Android benchmark with its release sources or a Windows clock shim."""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import urllib.request

HEX = "02da46dba7b7e4ce07b0882f9e2329590b09a983"
DESKTOP = "e5570b1e4584eacfb075d245366dc22a940e0f6e"
ANDROID = {
    "transcribe": ("anomalyco/transcribe.cpp", "60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19",
                   "45dbe23f9d061ba9182ff93770c61fa608cd53c8f3b6503c4efca1c9fd1045f6",
                   ["ggml-no-debugger", "transcribe-parakeet-only"]),
    "whisper": ("ggml-org/whisper.cpp", "d1be6fde11ac6e0407606b4e42fe72d34add8037",
                "645445da884df6dbd52b30f82d7be7c01d1767c938714e477e786b88d529e9f4",
                ["ggml-no-debugger", "whisper-state-timings", "whisper-threadpool",
                 "whisper-language-choice"]),
}
HERE = Path(__file__).resolve().parent


def run(*args, cwd):
    subprocess.run(args, cwd=cwd, check=True)


def require_revision(path, revision):
    actual = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=path, text=True).strip()
    if actual != revision:
        raise ValueError(f"Expected revision {revision} in {path}")
    run("git", "diff", "--quiet", "HEAD", cwd=path)


def android(work, stage, bench, ndk, jobs, target):
    # The app uses a separate ggml build per backend and applies different patches.
    repo, revision, sha, patches = ANDROID[target]
    english = target == "transcribe"
    src, out = ("src", "out") if english else ("whisper", "wout")
    binary = "englishbench" if english else "whisperbench"
    cmake_dir = ndk.parents[1] / "cmake/3.22.1/bin"
    suffix = ".exe" if os.name == "nt" else ""
    cmake = cmake_dir / ("cmake" + suffix)
    ninja = cmake_dir / ("ninja" + suffix)
    host = platform.system().lower()
    compiler = ndk / f"toolchains/llvm/prebuilt/{host}-x86_64/bin" / ("clang++" + suffix)
    patch = shutil.which("patch")
    if patch is None and os.name == "nt":
        patch = Path(shutil.which("git")).resolve().parents[1] / "usr/bin/patch.exe"
    if not patch or not all(p.is_file() for p in (compiler, cmake, ninja, Path(patch))):
        raise RuntimeError("Install the NDK, SDK CMake 3.22.1, Ninja and GNU patch")
    if (stage / src).exists() or (stage / out).exists():
        raise ValueError(f"Build in a clean staging folder. Found {src} or {out}.")
    archive = stage / ("tcpp-60bed89.tar.gz" if english else "whisper.tar.gz")
    if not archive.exists():
        url = f"https://codeload.github.com/{repo}/tar.gz/{revision}"
        with urllib.request.urlopen(url, timeout=120) as response, archive.open("xb") as file:
            shutil.copyfileobj(response, file)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != sha:
        raise ValueError(f"Unexpected source archive digest for {target}")
    (stage / src).mkdir()
    # This optional documentation symlink cannot be created on many Windows hosts.
    run("tar", "--exclude=*/ggml/.pi/SYSTEM.md", "--strip-components=1", "-xf", archive,
        "-C", src, cwd=stage)
    patch_dir = work / "hex/android/app/src/main/cpp"
    for name in patches:
        path = os.path.relpath(patch_dir / (name + ".patch"), stage / src)
        run(patch, "-p1", "-N", "-t", "-F0", "-i", Path(path).as_posix(), cwd=stage / src)

    flags = "-fvisibility=hidden -ffunction-sections -fdata-sections"
    disabled = ["GGML_NATIVE", "GGML_OPENMP", "GGML_LLAMAFILE"]
    if english:
        disabled.extend("TRANSCRIBE_" + key for key in (
            "BUILD_TESTS", "BUILD_EXAMPLES", "BUILD_TOOLS", "METAL", "VULKAN",
            "USE_SYSTEM_BLAS", "USE_OPENMP", "BUILD_SHARED", "GGML_BACKEND_DL", "INSTALL"))
    else:
        disabled.extend(["BUILD_SHARED_LIBS", "WHISPER_BUILD_TESTS", "WHISPER_BUILD_EXAMPLES",
                         "WHISPER_BUILD_SERVER"])
    # Hex requests GGML_LLAMAFILE=OFF. The pinned transcribe.cpp forces it back on.
    run(cmake, "-G", "Ninja", "-S", src, "-B", out,
        f"-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}/build/cmake/android.toolchain.cmake",
        "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-31", "-DANDROID_STL=c++_static",
        "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON", f"-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}",
        "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_POSITION_INDEPENDENT_CODE=ON",
        f"-DCMAKE_C_FLAGS={flags}", f"-DCMAKE_CXX_FLAGS={flags} -fvisibility-inlines-hidden",
        *[f"-D{key}=OFF" for key in disabled], "-DGGML_CPU_ARM_ARCH=armv8-a", cwd=stage)
    run(cmake, "--build", out, "--target", target, "--parallel", str(jobs), cwd=stage)
    run(compiler, "--target=aarch64-linux-android31", "-std=c++17", "-fPIE", "-pie", "-O3",
        "-DNDEBUG", "-DTRANSCRIBE" if english else "-Iwhisper/ggml/include", f"-I{src}/include",
        bench, "-Wl,--start-group", f"{out}/src/lib{target}.a",
        *[f"{out}/ggml/src/lib{x}.a" for x in ("ggml", "ggml-cpu", "ggml-base")],
        "-Wl,--end-group", "-static-libstdc++", "-landroid", "-llog", "-Wl,--gc-sections",
        "-Wl,--exclude-libs,ALL", "-Wl,-z,max-page-size=16384", "-o", binary, cwd=stage)


def windows(work, stage, bench):
    # Use the same AVX2 static libraries as the Hearth JNI comparison.
    source = work / "tcpp/src"
    require_revision(source, DESKTOP)
    build = work / "tcpp/win-cpu"
    run("cl.exe", "/nologo", "/std:c++17", "/O2", "/MD", "/EHsc", "/DTRANSCRIBE",
        "/DTRANSCRIBE_STATIC", "/DNDEBUG", f"/I{source / 'include'}", f"/I{HERE / 'winshim'}",
        "/c", bench, "/Fohexnative.obj", cwd=stage)
    run("link.exe", "/nologo", "/SUBSYSTEM:CONSOLE", "/MACHINE:X64", "/OPT:REF", "/OPT:ICF",
        "/OUT:hexnative.exe", "hexnative.obj", build / "src/transcribe.lib",
        *[build / "ggml/src" / (x + ".lib") for x in ("ggml", "ggml-cpu", "ggml-base")],
        "kernel32.lib", "user32.lib", "gdi32.lib", "winspool.lib", "shell32.lib", "ole32.lib",
        "oleaut32.lib", "uuid.lib", "comdlg32.lib", "advapi32.lib", "psapi.lib", cwd=stage)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("platform", choices=["android", "windows"])
    parser.add_argument("--work", type=Path, default=Path("build/hex-match"))
    parser.add_argument("--ndk", type=Path, default=os.getenv("ANDROID_NDK_HOME"))
    parser.add_argument("--jobs", type=int, default=4)
    args = parser.parse_args()
    work = args.work.resolve()
    require_revision(work / "hex", HEX)
    stage = work / "android-hex"
    stage.mkdir(exist_ok=True)
    bench = work / "hex/android/benchmark/native.cpp"
    if args.platform == "windows":
        windows(work, stage, bench)
    else:
        if not args.ndk or args.jobs < 1:
            parser.error("Specify an NDK and a positive job count")
        for target in ANDROID:
            android(work, stage, bench, args.ndk.resolve(), args.jobs, target)


if __name__ == "__main__":
    main()
