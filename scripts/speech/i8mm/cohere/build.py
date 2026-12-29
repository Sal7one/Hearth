"""Build the isolated ARM64 Nano Q8 CPU backend. Never patch the baseline sources."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import tempfile
import urllib.request

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
OUT = ROOT / "build/i8mm/cohere"
spec = importlib.util.spec_from_file_location("recipes", ROOT / "scripts/build-arm-dotprod.py")
r = importlib.util.module_from_spec(spec)
spec.loader.exec_module(r)
LIB, TARGET, SOURCE, EXPORTS, RECIPES = r.ENGINES["transcribe_cpp"]
GGML = "2ca32666e16586ff4e8008b8c92f2e534b8e4f51"  # vendored by this transcribe.cpp revision
ARCHIVE_SHA256 = "2549f11a50447b95db742844b0c1f7c9eb4a9fa9408aa23ff800e34aa7a1a8a2"
MARCH = r.MARCH + "+i8mm"
NAME = LIB + "_i8mm_q8.so"
EXT = ".exe" if os.name == "nt" else ""


def unpack(archive, dest):
    if not archive.exists():
        url = f"https://codeload.github.com/handy-computer/transcribe.cpp/tar.gz/{SOURCE[1]}"
        with urllib.request.urlopen(url, timeout=120) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != ARCHIVE_SHA256:
            raise SystemExit("Unexpected transcribe.cpp download")
        archive.write_bytes(data)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != ARCHIVE_SHA256:
        raise SystemExit(f"Unexpected transcribe.cpp archive: {archive}")
    dest.mkdir()
    r.run("tar", "--strip-components=1", "-xf", archive, "-C", dest)


def replace(path, before, after):
    text = path.read_text(encoding='utf-8')
    if text.count(before) != 1:
        raise SystemExit(f"Unexpected source in {path}: {before}")
    path.write_text(text.replace(before, after), encoding='utf-8', newline='\n')


def patch(src):
    folder = src / "src/arch/cohere_v2"
    shutil.copyfile(HERE / "encoder-repack.h", folder / "encoder-repack.h")
    replace(folder / "cohere_v2.h", "    Weights        weights;",
            "    Weights        weights;\n    ggml_context * i8mm_ctx = nullptr;\n"
            "    ggml_backend_buffer_t i8mm_buffer = nullptr;")
    loader = folder / "model.cpp"
    replace(loader, '#include "weights.h"', '#include "weights.h"\n#include "encoder-repack.h"')
    replace(loader, 'CohereV2Model::~CohereV2Model() {',
            'CohereV2Model::~CohereV2Model() {\n    if (i8mm_ctx) ggml_free(i8mm_ctx);\n'
            '    if (i8mm_buffer) safe_buffer_free(i8mm_buffer);')
    replace(loader, 'if (const auto st = pack_weights(*m); st != TRANSCRIBE_OK) {\n'
            '        return st;\n    }\n    return TRANSCRIBE_OK;',
            'if (const auto st = pack_weights(*m); st != TRANSCRIBE_OK) {\n'
            '        return st;\n    }\n    return hearth_repack_encoder(*m);')


def ninja_for(ndk):
    # Use the same Ninja to collect compiler dependencies and to build them.
    bundled = ndk.parents[1] / "cmake/3.22.1/bin"
    if (bundled / ("ninja" + EXT)).is_file():
        os.environ["PATH"] = str(bundled) + os.pathsep + os.environ["PATH"]
    return Path(shutil.which("ninja") or "ninja").as_posix()


def build(work, ndk, tools, jobs):
    src, obj = work / "src", work / "out"
    patch(src)
    recipe = (ROOT / "scripts/speech/transcribe-cpp.cmake").read_text(encoding="utf-8")
    (work / "CMakeLists.txt").write_text(
        recipe + f"set_target_properties({TARGET} PROPERTIES OUTPUT_NAME {TARGET}_i8mm_q8)\n",
        encoding="utf-8", newline="\n")
    maps = (f"-ffile-prefix-map={work.as_posix()}=build-i8mm -ffile-prefix-map={ndk.as_posix()}=ndk "
            f"-ffile-prefix-map={r.CPP.as_posix()}=common-jni/src/main/cpp")
    adapter = ROOT / "scripts/speech/expansion/adapter.cmake"
    # Resolve CMake before preferring the NDK-compatible Ninja. The CMake
    # bundled beside that Ninja predates the minimum needed by transcribe.cpp.
    cmake = shutil.which("cmake") or "cmake"
    r.run(cmake, "-G", "Ninja", "-S", work, "-B", obj, f"-DCMAKE_MAKE_PROGRAM={ninja_for(ndk)}",
          f"-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}/build/cmake/android.toolchain.cmake",
          "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-28", "-DANDROID_STL=c++_shared",
          "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON", "-DCMAKE_BUILD_TYPE=Release",
          "-DCMAKE_POLICY_VERSION_MINIMUM=3.10", f"-DHEARTH_CPP={r.CPP.as_posix()}",
          f"-DTRANSCRIBE_SOURCE={src.as_posix()}", f"-DCMAKE_PROJECT_{TARGET}_INCLUDE={adapter.as_posix()}",
          f"-DGGML_CPU_ARM_ARCH={MARCH}", "-DGGML_CPU_REPACK=ON",
          f"-DCMAKE_C_FLAGS={maps}", f"-DCMAKE_CXX_FLAGS={maps}", "-DTRANSCRIBE_INSTALL=OFF",
          "-DCMAKE_DISABLE_FIND_PACKAGE_Git=TRUE", "-DGIT_EXE=OFF")
    r.run(cmake, "--build", obj, "--target", TARGET, "-j", jobs)
    r.run(tools / ("llvm-strip" + EXT), "--strip-unneeded", obj / NAME, "-o", work / NAME)


def inspect(work, ndk, tools):
    entry = r.inspect(work / NAME, NAME, EXPORTS, tools, (ROOT, work, ndk), MARCH)
    inputs = {*RECIPES, "scripts/build-arm-dotprod.py", "scripts/native_abis.py",
              "scripts/speech/i8mm/cohere/build.py", "scripts/speech/i8mm/cohere/encoder-repack.h",
              *r.compiled_sources(work / "out")}
    entry.update(march=MARCH, sourceRepo=SOURCE[0], sourceRevision=SOURCE[1], ggmlRevision=GGML,
                 ndk=r.NDK_VERSION, platform="android-28", repack=True,
                 compiler=r.output(tools / ("clang" + EXT), "--version").splitlines()[0],
                 sources={name: r.text_sha256(ROOT / name) for name in sorted(inputs)})
    return json.dumps(entry, indent=2) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--archive", type=Path, default=OUT / "transcribe.tar.gz")
    parser.add_argument("--out", type=Path, default=OUT)
    args = parser.parse_args()
    ndk, tools = r.toolchain()
    args.out.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUT) as temp:
        work = Path(temp)
        unpack(args.archive, work / "src")
        build(work, ndk, tools, os.environ.get("HEARTH_BUILD_JOBS", "4"))
        metadata = inspect(work, ndk, tools)
        shutil.copyfile(work / NAME, args.out / NAME)
        (args.out / "runtime.json").write_text(metadata, encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
