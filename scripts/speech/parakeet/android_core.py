"""Prepare the pinned Parakeet-only transcribe.cpp source and Android ARM64 static archives."""
import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import urllib.request

ROOT = Path(__file__).resolve().parents[3]
WORK = ROOT / "build/parakeet-android"
NDK = "27.0.12077973"
ARCH = "arm64-v8a"
PIN = "60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19"
URL = f"https://codeload.github.com/anomalyco/transcribe.cpp/tar.gz/{PIN}"
ARCHIVE_SHA = "45dbe23f9d061ba9182ff93770c61fa608cd53c8f3b6503c4efca1c9fd1045f6"
HEX_PIN = "02da46dba7b7e4ce07b0882f9e2329590b09a983"
HEX_PINS = {
    "LICENSE": "0c267f186f600c6f4d9d229d1792861361f2c433cfb23054fece61f227006344",
    "android/app/src/main/cpp/ggml-no-debugger.patch":
        "6f095f620f16cd86fb0d950c58473eacdb3a60afa144215259fa4018ce06036d",
    "android/app/src/main/cpp/transcribe-parakeet-only.patch":
        "d8dcec359a88adb9ca939f0ac11b258ac363ac7fb3ad1e454dfde067a8f0de9c",
}
SUFFIX = ".exe" if os.name == "nt" else ""
PREFIX = "toolchains/llvm/prebuilt/" + platform.system().lower() + "-x86_64/bin"


def sha(data):
    return hashlib.sha256(data).hexdigest()


def source(url, local, expected, text=False):
    if local:
        data = local.read_bytes()
    else:
        with urllib.request.urlopen(url, timeout=120) as response:
            data = response.read()
    if text:
        data = data.replace(b"\r\n", b"\n")
    if sha(data) != expected:
        raise ValueError(f"Unexpected SHA-256 for {url}")
    return data


def run(*cmd, cwd):
    subprocess.run(cmd, cwd=cwd, check=True)


def prepare(folder, archive, hex_source):
    src = folder / "src"
    src.mkdir()
    packed = folder / "source.tar.gz"
    packed.write_bytes(source(URL, archive, ARCHIVE_SHA))
    # A documentation symlink cannot be created on all Windows hosts.
    run("tar", "--exclude=*/ggml/.pi/SYSTEM.md", "--strip-components=1", "-xf",
        packed, "-C", src, cwd=folder)
    patch = shutil.which("patch")
    if not patch and os.name == "nt" and shutil.which("git"):
        patch = str(Path(shutil.which("git")).resolve().parents[1] / "usr/bin/patch.exe")
    if not patch:
        raise RuntimeError("Install GNU patch")
    for relative, expected in HEX_PINS.items():
        url = f"https://raw.githubusercontent.com/anomalyco/hex/{HEX_PIN}/{relative}"
        local = hex_source / relative if hex_source else None
        staged = folder / Path(relative).name
        staged.write_bytes(source(url, local, expected, text=True))
        if staged.suffix == ".patch":
            run(patch, "-p1", "-N", "-t", "-F0", "-i", "../" + staged.name, cwd=src)


def build_core(folder, ndk, jobs):
    if f"Pkg.Revision = {NDK}" not in (ndk / "source.properties").read_text():
        raise ValueError(f"Expected Android NDK {NDK}")
    cmake_dir = ndk.parents[1] / "cmake/3.22.1/bin"
    cmake = cmake_dir / ("cmake" + SUFFIX)
    ninja = cmake_dir / ("ninja" + SUFFIX)
    flags = (f"-ffile-prefix-map={folder.as_posix()}=parakeet "
             "-fvisibility=hidden -ffunction-sections -fdata-sections")
    off = ["TRANSCRIBE_BUILD_TESTS", "TRANSCRIBE_BUILD_EXAMPLES", "TRANSCRIBE_BUILD_TOOLS",
           "TRANSCRIBE_METAL", "TRANSCRIBE_VULKAN", "TRANSCRIBE_USE_SYSTEM_BLAS",
           "TRANSCRIBE_USE_OPENMP", "TRANSCRIBE_BUILD_SHARED", "TRANSCRIBE_GGML_BACKEND_DL",
           "TRANSCRIBE_INSTALL", "GGML_NATIVE", "GGML_OPENMP"]
    run(cmake, "-G", "Ninja", "-S", "src", "-B", "out",
        f"-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}/build/cmake/android.toolchain.cmake",
        f"-DANDROID_ABI={ARCH}", "-DANDROID_PLATFORM=android-28", "-DANDROID_STL=c++_shared",
        "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON", f"-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}",
        "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_POSITION_INDEPENDENT_CODE=ON",
        f"-DCMAKE_C_FLAGS={flags}", f"-DCMAKE_CXX_FLAGS={flags} -fvisibility-inlines-hidden",
        *[f"-D{key}=OFF" for key in off], "-DGGML_CPU_ARM_ARCH=armv8-a",
        "-DGIT_EXE=OFF", "-DGGML_BUILD_COMMIT=d7cb574", cwd=folder)
    run(cmake, "--build", "out", "--target", "transcribe", "--parallel", str(jobs), cwd=folder)
