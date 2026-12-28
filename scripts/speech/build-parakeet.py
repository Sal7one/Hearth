#!/usr/bin/env python3
"""Build the pinned transcribe.cpp runtime. No model weights or SDK are downloaded.

Desktop production uses --output to stage one self-contained Hearth plugin.
Without --output this builds the static libraries and Windows benchmark tools.
The android-cpu target is the unpatched comparison build, not an APK input.
"""
import argparse
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/desktop"))
import windows_stages as win  # noqa: E402

REMOTE = "https://github.com/anomalyco/transcribe.cpp"
VERSION = ROOT / "common-jni/src/main/cpp/speech/parakeet/versions.h"
LICENSES = {"LICENSE": "transcribe.cpp-LICENSE.txt", "ggml/LICENSE": "ggml-LICENSE.txt",
            "src/third_party/miniz/LICENSE": "miniz-LICENSE.txt",
            "src/third_party/silero_vad/LICENSE": "silero-vad-LICENSE.txt"}
TARGETS = {"windows-cpu": "win-cpu", "windows-vulkan": "win-vulkan",
           "macos-cpu": "mac-cpu", "android-cpu": "android"}


def pin(android):
    key = "ANDROID" if android else "DESKTOP"
    match = re.search(rf'^#define HEARTH_PARAKEET_{key}_REVISION "([a-f0-9]{{40}})"$',
                      VERSION.read_text(encoding="utf-8"), re.M)
    if not match:
        raise ValueError("Missing pinned transcribe.cpp revision for " + key)
    return match[1]


def checkout(source, revision):
    """Never overwrite an existing checkout, even inside the ignored build cache."""
    if not source.exists():
        source.mkdir(parents=True)
        win.run(["git", "init", "-q", source])
        win.run(["git", "-C", source, "remote", "add", "origin", REMOTE])
    if not (source / ".git").exists():
        raise ValueError(f"Not a dedicated runtime checkout: {source}")
    git = ["git", "-C", str(source), "-c", "core.autocrlf=false"]
    if subprocess.check_output([*git, "status", "--porcelain"], text=True).strip():
        raise ValueError(f"Local changes in runtime checkout: {source}")
    head = subprocess.run([*git, "rev-parse", "--verify", "HEAD"], capture_output=True, text=True)
    if head.returncode:
        win.run([*git, "fetch", "--depth=1", REMOTE, revision])
        win.run([*git, "checkout", "-q", "--detach", revision])
    if subprocess.check_output([*git, "rev-parse", "HEAD"], text=True).strip() != revision:
        raise ValueError(f"Expected transcribe.cpp {revision} at {source}. Use a fresh --root.")
    for name, notice in LICENSES.items():
        path = ROOT / "common-jni/src/main/assets/licenses/parakeet" / notice
        if (source / name).read_text(encoding="utf-8") != path.read_text(encoding="utf-8"):
            raise ValueError(f"Bundled license differs from transcribe.cpp at {revision}: {name}")


def windows_config(production):
    installation = win._crt_module.discover()[0]
    env = win.msvc_environment(installation)
    ninja = win.ninja_program(installation)
    # The shader sub-build needs the same Ninja and x64 toolchain.
    path = next(key for key in env if key.upper() == "PATH")
    env[path] = str(ninja.parent) + os.pathsep + env[path]
    env["CMAKE_BUILD_PARALLEL_LEVEL"] = "1"
    runtime = "MultiThreaded" if production else "MultiThreadedDLL"
    return env, ["-G", "Ninja", f"-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}",
                 "-DCMAKE_TRY_COMPILE_CONFIGURATION=Release", "-DCMAKE_C_COMPILER=cl",
                 "-DCMAKE_CXX_COMPILER=cl", f"-DCMAKE_MSVC_RUNTIME_LIBRARY={runtime}"]


def android_config():
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "")
    ndk = sdk / "ndk/27.0.12077973/build/cmake/android.toolchain.cmake"
    ninja = sdk / ("cmake/3.22.1/bin/ninja.exe" if os.name == "nt" else "cmake/3.22.1/bin/ninja")
    if not ndk.is_file() or not ninja.is_file():
        raise ValueError("Set ANDROID_HOME with NDK 27.0.12077973 and CMake 3.22.1")
    return ["-G", "Ninja", f"-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}", f"-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}",
            "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-28", "-DANDROID_STL=c++_shared",
            "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON", "-DGGML_CPU_ARM_ARCH=armv8-a", "-DGGML_OPENMP=OFF",
            "-DCMAKE_C_FLAGS=-fvisibility=hidden -ffunction-sections -fdata-sections",
            "-DCMAKE_CXX_FLAGS=-fvisibility=hidden -ffunction-sections -fdata-sections -fvisibility-inlines-hidden"]


def check_exports(plugin, vulkan):
    stems = ["hearth_speech_backend_v1", "hearth_parakeet_file_backend_v1"]
    if plugin.suffix == ".dll":
        stems.extend(["hearth_cohere_v2_backend_v1", "hearth_cohere_v2_file_backend_v1"])
        if vulkan:
            stems.append("hearth_parakeet_vulkan_ready")
        win.require_symbols(plugin, stems)
        win.require_system_imports(plugin, driver=("vulkan-1.dll",) if vulkan else ())
        return
    symbols = subprocess.check_output(["nm", "-gU", str(plugin)], text=True)
    exports = {line.split()[-1] for line in symbols.splitlines() if line.strip()}
    if any("_" + name not in exports for name in stems):
        raise RuntimeError(f"Missing Parakeet backend exports: {plugin.name}")
    for line in subprocess.check_output(["otool", "-L", str(plugin)], text=True).splitlines()[1:]:
        entry = line.strip().split(" ")[0]
        if entry != "@rpath/" + plugin.name and not entry.startswith(("/usr/lib/", "/System/Library/")):
            raise RuntimeError(f"Unbundled Parakeet dependency: {entry}")


def build(args):
    windows = args.target.startswith("windows-")
    android = args.target == "android-cpu"
    vulkan = args.target == "windows-vulkan"
    if android and args.output:
        raise ValueError("Use scripts/speech/parakeet for Android production builds")
    if not android and platform.system() != ("Windows" if windows else "Darwin"):
        raise ValueError(f"Build {args.target} on its native host")
    if vulkan and not os.environ.get("VULKAN_SDK"):
        raise ValueError("Set VULKAN_SDK to the official LunarG SDK including glslc and SPIRV-Headers")
    root = args.root.resolve()
    source = root / ("android-src" if android else "src")
    binary = root / TARGETS[args.target]
    checkout(source, pin(android))
    env, flags = (windows_config(bool(args.output)) if windows else
                  (None, android_config() if android else ["-DCMAKE_OSX_DEPLOYMENT_TARGET=13.0"]))
    tools = windows and not args.output
    options = ["-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_POSITION_INDEPENDENT_CODE=ON",
               "-DTRANSCRIBE_BUILD_TESTS=OFF", "-DTRANSCRIBE_USE_SYSTEM_BLAS=OFF", "-DTRANSCRIBE_METAL=OFF",
               "-DTRANSCRIBE_BUILD_EXAMPLES=" + ("ON" if tools else "OFF"),
               "-DTRANSCRIBE_BUILD_TOOLS=" + ("ON" if tools else "OFF"),
               "-DTRANSCRIBE_USE_OPENMP=OFF", "-DTRANSCRIBE_BUILD_SHARED=OFF",
               "-DTRANSCRIBE_GGML_BACKEND_DL=OFF", "-DTRANSCRIBE_INSTALL=OFF", "-DGGML_NATIVE=OFF",
               "-DTRANSCRIBE_VULKAN=" + ("ON" if vulkan else "OFF")]
    if windows:
        options += ["-DGGML_AVX2=ON", "-DGGML_AVX=ON", "-DGGML_FMA=ON", "-DGGML_F16C=ON"]
    if vulkan:
        # These are the tensor types used by the pinned Q8_0 models.
        options += ["-DGGML_VULKAN_SHADER_TYPES=f32,f16,q8_0,q5_0", "-DGGML_VULKAN_MUL_MAT_ID=OFF"]
    win.run(["cmake", "-S", source, "-B", binary, *flags, *options], env=env)
    targets = ["transcribe-cli", "transcribe-bench"] if tools else ["transcribe"]
    win.run(["cmake", "--build", binary, "--config", "Release", "--parallel", args.jobs, "--target", *targets], env=env)
    if not args.output:
        return
    adapter = root / (binary.name + "-adapter")
    win.run(["cmake", "-S", ROOT / "scripts/desktop/parakeet", "-B", adapter, *flags, "-DCMAKE_BUILD_TYPE=Release",
             f"-DHEARTH_ROOT={ROOT.as_posix()}", f"-DTRANSCRIBE_SOURCE={source.as_posix()}",
             f"-DTRANSCRIBE_BUILD={binary.as_posix()}", "-DHEARTH_PARAKEET_VULKAN=" + ("ON" if vulkan else "OFF")], env=env)
    win.run(["cmake", "--build", adapter, "--config", "Release", "--parallel", args.jobs], env=env)
    stem = "hearth_parakeet_vulkan" if vulkan else "hearth_parakeet"
    plugin = adapter / (stem + ".dll" if windows else "lib" + stem + ".dylib")
    check_exports(plugin, vulkan)
    args.output.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(plugin, args.output / plugin.name)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--target", choices=TARGETS, required=True)
    cli.add_argument("--root", type=Path, required=True, help="Dedicated cache for either benchmarks or production")
    cli.add_argument("--output", type=Path, help="Stage the production Hearth plugin here")
    cli.add_argument("--jobs", type=int, default=2)
    build(cli.parse_args())
