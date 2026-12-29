"""Build a self-contained ARM64 GigaAM / Canary comparator. No APK or device changes."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
OUT = ROOT / "build/alternatives/gigaam"
sys.path.insert(0, str(ROOT / "scripts/speech/parakeet"))
import android_core as core


def build(ndk, archive, dotprod, jobs):
    # Reuse Hearth's pinned source and build settings without the Parakeet-only patch.
    # Build in an isolated directory so no existing APK, CI or Hex artifacts change.
    with tempfile.TemporaryDirectory(dir=OUT) as scratch:
        work = Path(scratch)
        packed = work / "transcribe.tar.gz"
        packed.write_bytes(core.source(core.URL, archive, core.ARCHIVE_SHA))
        src = work / "src"
        src.mkdir()
        core.run("tar", "--exclude=*/ggml/.pi/SYSTEM.md", "--strip-components=1",
                 "-xf", packed, "-C", src, cwd=work)
        tools = ndk.parents[1] / "cmake/3.22.1/bin"
        cmake = tools / ("cmake" + core.SUFFIX)
        ninja = tools / ("ninja" + core.SUFFIX)
        arch = "armv8.2-a+dotprod+fp16" if dotprod else "armv8-a"
        # Keep host paths and the temporary directory name out of GGML assertions.
        remap = f'"-ffile-prefix-map={work.as_posix()}=gigacanary"'
        off = ["TRANSCRIBE_BUILD_TESTS", "TRANSCRIBE_BUILD_EXAMPLES", "TRANSCRIBE_BUILD_TOOLS",
               "TRANSCRIBE_METAL", "TRANSCRIBE_VULKAN", "TRANSCRIBE_USE_SYSTEM_BLAS",
               "TRANSCRIBE_USE_OPENMP", "TRANSCRIBE_BUILD_SHARED", "TRANSCRIBE_GGML_BACKEND_DL",
               "TRANSCRIBE_INSTALL", "GGML_NATIVE", "GGML_OPENMP", "GGML_CCACHE"]
        core.run(cmake, "-G", "Ninja", "-S", "src", "-B", "out",
                 f"-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}/build/cmake/android.toolchain.cmake",
                 "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-28", "-DANDROID_STL=c++_static",
                 "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON", f"-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}",
                 "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_POSITION_INDEPENDENT_CODE=ON",
                 f"-DCMAKE_C_FLAGS={remap}", f"-DCMAKE_CXX_FLAGS={remap}",
                 *[f"-D{k}=OFF" for k in off], f"-DGGML_CPU_ARM_ARCH={arch}",
                 "-DGIT_EXE=OFF", "-DGGML_BUILD_COMMIT=d7cb574", cwd=work)
        core.run(cmake, "--build", "out", "--target", "transcribe", "--parallel", str(jobs), cwd=work)
        link(ndk, src, work / "out", dotprod)


def link(ndk, src, libs, dotprod):
    compiler = ndk / core.PREFIX / ("clang++" + core.SUFFIX)
    output = OUT / ("gigabench-dotprod" if dotprod else "gigabench")
    archives = ["src/libtranscribe.a", "ggml/src/libggml.a", "ggml/src/libggml-cpu.a",
                "ggml/src/libggml-base.a"]
    flags = [
        compiler, "--target=aarch64-linux-android28", "-std=c++17", "-O3",
        f"-ffile-prefix-map={ROOT.as_posix()}=hearth",
        "-Wall", "-Wextra", "-Werror", "-static-libstdc++", "-DTRANSCRIBE_STATIC",
        f'-DTCPP_PIN="{core.PIN}"', f"-DDOTPROD={int(dotprod)}", f"-I{src / 'include'}",
        f"-I{ROOT / 'common-jni/src/main/cpp'}",
    ]
    static = [
        "-Wl,--start-group", *[libs / a for a in archives],
        "-Wl,--end-group", "-Wl,--gc-sections", "-Wl,-z,max-page-size=16384",
        "-landroid", "-llog", "-ldl", "-lm", "-s",
    ]
    lib = OUT / ("libhearth_gigacanary_dotprod.so" if dotprod else "libhearth_gigacanary.so")
    subprocess.run([*flags, "-fPIE", "-pie", HERE / "gigabench.cpp", *static, "-o", output], check=True)
    subprocess.run([*flags, "-fPIE", "-pie", HERE / "smoke.cpp", "-ldl", "-s",
                    "-Wl,-z,max-page-size=16384", "-o", OUT / "gigasmoke"], check=True)
    subprocess.run([*flags, "-shared", "-fPIC", "-fvisibility=hidden",
                    f"-Wl,--version-script={HERE / 'exports.map'}", f"-Wl,-soname,{lib.name}",
                    "-Wl,--no-undefined", HERE / "backend.cpp", *static, "-o", lib], check=True)
    print(core.sha(lib.read_bytes()), lib)
    for label, directory in (("transcribe", src), ("ggml", src / "ggml"),
                             ("miniz", src / "src/third_party/miniz"),
                             ("silero_vad", src / "src/third_party/silero_vad")):
        shutil.copyfile(directory / "LICENSE", OUT / f"{label}-LICENSE.txt")
    shutil.copyfile(src / "THIRD-PARTY-LICENSES.md", OUT / "THIRD-PARTY-LICENSES.md")
    print(core.sha(output.read_bytes()), output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--archive", type=Path, help="Local copy of the pinned codeload archive")
    parser.add_argument("--dotprod", action="store_true", help="Build separately for ARMv8.2 dotprod + FP16")
    parser.add_argument("--jobs", type=int, default=3)
    args = parser.parse_args()
    if not args.ndk or args.jobs < 1:
        parser.error("Provide --ndk and a positive job count")
    if f"Pkg.Revision = {core.NDK}" not in (args.ndk / "source.properties").read_text():
        parser.error(f"Expected Android NDK {core.NDK}")
    OUT.mkdir(parents=True, exist_ok=True)
    build(args.ndk.resolve(), args.archive, args.dotprod, args.jobs)
