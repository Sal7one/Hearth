#!/usr/bin/env python3
"""Build the ARMv8.2 dot-product copies of Hearth's GGML engines for arm64 phones.

Usage: build-arm-dotprod.py [--stage | --variant NAME] [ENGINE ...]

Each library uses the pinned source, adapter and CMake recipe of the baseline it
sits beside. Only GGML's CPU code gets a newer -march. The app checks the CPU before
opening one, so the baseline libraries stay in the APK. Runs on Windows, macOS and
Linux with the pinned NDK, CMake 3.26 and Ninja. It never touches a device or weights.
"""
import argparse
import hashlib
import json
import os
import platform
import re
import shutil
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO / "scripts"))
from native_abis import ABIS, source_set_digest, verify_elf

CPP = REPO / "common-jni/src/main/cpp"
WORK = Path(os.environ.get("HEARTH_DOTPROD_BUILD", REPO / "build/arm-dotprod"))
LIBS = REPO / "common-jni/src/main/jniLibs"
RECORD = REPO / "common-jni/src/main/assets/licenses/arm-dotprod/runtime-build.json"
MARCH = "armv8.2-a+dotprod"
# Only dotprod ships. The benchmark app compares it with the others: +i8mm needs a newer CPU, and
# repacking copies the weights out of the memory-mapped file, so a 2 GB model would need 2 GB of RAM.
VARIANTS = {"dotprod": (MARCH, False), "baseline": ("armv8-a", False), "dotprod_repack": (MARCH, True),
            "i8mm": (MARCH + "+i8mm", False), "i8mm_repack": (MARCH + "+i8mm", True)}
NDK_VERSION = "27.0.12077973"
SYSTEM_LIBRARIES = {"libc++_shared.so", "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so"}
TRANSLATION = "Java_com_sal7one_common_1jni_translation_LocalTranslationNative_"


def pin(header, name):
    return re.search(rf'#define {name} "([0-9a-f]{{40}})"', (CPP / "speech" / header).read_text(encoding="utf-8")).group(1)


LLAMA = ("https://github.com/ggml-org/llama.cpp.git", pin("modern_cpu/versions.h", "HEARTH_AUDAR_REVISION"),
         "HEARTH_LLAMA_SOURCE", ["build/translation-runtime/llama.cpp", "build/desktop-dependencies/llama.cpp"])
# engine: baseline library, CMake target, source, exported symbols, recipe files. Ninja reports the compiled files.
ENGINES = {
    "translation": ("libtransiber_translation", "transiber_translation", LLAMA,
                    [TRANSLATION + m for m in ("promptProtocolVersion", "create", "translate", "cancel", "destroy")],
                    ["scripts/translation/CMakeLists.txt", "common-jni/src/main/cpp/translation/exports.map"]),
    "nemotron": ("libhearth_nemotron", "nemo_speech_asr_c",
                 ("https://github.com/NVIDIA/NeMo-Speech.cpp.git", pin("backend_versions.h", "HEARTH_NEMO_REVISION"),
                  "HEARTH_NEMO_SOURCE", ["build/speech-runtimes/src/nemo"]),
                 ["hearth_speech_backend_v1"],
                 ["scripts/speech/nemo-inject.cmake", "common-jni/src/main/cpp/speech/backends/exports.map"]),
    "transcribepsy": ("libhearth_transcribepsy", "hearth_transcribepsy",
                      ("https://github.com/tether-ai-research/qvac-transcribepsy.git",
                       pin("backend_versions.h", "HEARTH_TRANSCRIBEPSY_REVISION"),
                       "HEARTH_TRANSCRIBEPSY_SOURCE", ["build/speech-runtimes/src/transcribepsy"]),
                      ["hearth_speech_backend_v1"],
                      ["scripts/speech/transcribepsy.cmake", "common-jni/src/main/cpp/speech/backends/exports.map"]),
    "transcribe_cpp": ("libhearth_transcribe_cpp", "hearth_transcribe_cpp",
                       ("https://github.com/handy-computer/transcribe.cpp.git",
                        pin("expansion/versions.h", "HEARTH_TRANSCRIBE_CPP_REVISION"),
                        "HEARTH_TRANSCRIBE_SOURCE", ["build/speech-expansion/src/transcribe.cpp"]),
                       ["hearth_cohere_backend_v1", "hearth_cohere_v2_backend_v1", "hearth_funasr_backend_v1", "hearth_voxtral_backend_v1"],
                       ["scripts/speech/transcribe-cpp.cmake", "scripts/speech/expansion/adapter.cmake",
                        "common-jni/src/main/cpp/speech/expansion/exports.map"]),
    "audar": ("libhearth_audar", "hearth_audar", LLAMA, ["hearth_audar_backend_v1"],
              ["scripts/speech/modern_cpu/audar.cmake", "common-jni/src/main/cpp/speech/modern_cpu/audar.map"]),
    "owsm": ("libhearth_owsm", "hearth_owsm",
             ("https://github.com/0xShug0/audio.cpp.git", pin("modern_cpu/versions.h", "HEARTH_OWSM_REVISION"),
              "HEARTH_AUDIOCPP_SOURCE", ["build/speech-modern/src/audio.cpp"]),
             ["hearth_owsm_backend_v1"],
             ["scripts/speech/modern_cpu/owsm.cmake", "scripts/speech/modern_cpu/prepare-owsm.py",
              "common-jni/src/main/cpp/speech/modern_cpu/owsm.map"]),
}
SENTENCEPIECE = ("https://github.com/google/sentencepiece.git", pin("backend_versions.h", "HEARTH_SENTENCEPIECE_REVISION"),
                 "HEARTH_SENTENCEPIECE_SOURCE", ["build/speech-runtimes/src/sentencepiece"])


def run(*command):
    subprocess.run([str(part) for part in command], check=True)


def output(*command):
    return subprocess.check_output([str(part) for part in command], text=True, encoding="utf-8")


def git(source, *arguments):
    return output("git", "-C", source, *arguments).strip()


def checkout(spec):
    url, revision, variable, candidates = spec
    if os.environ.get(variable):
        source = Path(os.environ[variable])
    else:
        source = next((REPO / c for c in candidates if (REPO / c / ".git").exists()), REPO / candidates[0])
        if not (source / ".git").exists():
            run("git", "clone", "--filter=blob:none", "--no-checkout", url, source)
        if subprocess.run(["git", "-C", str(source), "cat-file", "-e", revision + "^{commit}"], capture_output=True).returncode:
            run("git", "-C", source, "fetch", "--depth", "1", "origin", revision)
        if git(source, "rev-parse", "HEAD") != revision:
            run("git", "-C", source, "checkout", "--detach", revision)
    if git(source, "rev-parse", "HEAD") != revision:
        raise SystemExit(f"{source} is not at the pinned revision {revision}")
    return source.resolve()


def require_clean(source, allowed=()):
    changed = [line[3:] for line in git(source, "status", "--porcelain", "--untracked-files=no").splitlines()]
    # git() strips the first line's leading space, so compare by suffix.
    unexpected = [name for name in changed if not any(name.endswith(a) or a.endswith(name) for a in allowed)]
    if unexpected:
        raise SystemExit(f"{source} has local changes: {unexpected}")


def text_sha256(path):
    """Hash with LF endings, so Windows, macOS and Linux checkouts agree."""
    return hashlib.sha256(path.read_bytes().replace(b"\r\n", b"\n")).hexdigest()


def toolchain():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or Path.home() / "Library/Android/sdk"
    ndk = Path(os.environ.get("ANDROID_NDK_HOME") or Path(sdk) / "ndk" / NDK_VERSION)
    if f"Pkg.Revision = {NDK_VERSION}" not in (ndk / "source.properties").read_text():
        raise SystemExit(f"NDK {NDK_VERSION} is required: {ndk}")
    host = {"Windows": "windows-x86_64", "Darwin": "darwin-x86_64", "Linux": "linux-x86_64"}[platform.system()]
    return ndk, ndk / "toolchains/llvm/prebuilt" / host / "bin"


def configure(project, build, ndk, sources, flags):
    # Assertions compile __FILE__ in. Keep the builder's folders out of the library.
    maps = " ".join(f"-ffile-prefix-map={path.as_posix()}={name}" for path, name in sources)
    run("cmake", "-S", project, "-B", build, "-G", "Ninja", "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_POLICY_VERSION_MINIMUM=3.10",
        "-DCMAKE_POSITION_INDEPENDENT_CODE=ON", f"-DCMAKE_TOOLCHAIN_FILE={(ndk / 'build/cmake/android.toolchain.cmake').as_posix()}",
        "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-28", "-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
        "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384", f"-DCMAKE_C_FLAGS={maps}", f"-DCMAKE_CXX_FLAGS={maps}", *flags)


def prepare(engine, source, ndk, jobs):
    """The project folder and flags its baseline script uses for this engine."""
    cpp = f"-DHEARTH_CPP={CPP.as_posix()}"
    project = WORK / "projects" / engine
    if engine == "translation":
        require_clean(source)
        return REPO / "scripts/translation", [f"-DLLAMA_SOURCE={source.as_posix()}", f"-DCPP={CPP.as_posix()}"]
    if engine == "nemotron":
        # The same two edits as scripts/speech/build-runtimes.sh: keep upstream's C++ and GGML private to our library.
        require_clean(source, ("src/asr/CMakeLists.txt", "src/asr/c_api.map"))
        if not (source / "ggml/CMakeLists.txt").is_file():
            run("git", "-C", source, "submodule", "update", "--init", "--depth", "1", "ggml")
        listing = source / "src/asr/CMakeLists.txt"
        text = listing.read_text(encoding="utf-8")
        shared, static = (f"add_library(nemo_speech_asr {kind} ${{ASR_SOURCES}})" for kind in ("SHARED", "STATIC"))
        if text.count(shared) + text.count(static) != 1:
            raise SystemExit("NeMo's ASR target changed")
        if shared in text:
            listing.write_text(text.replace(shared, static), encoding="utf-8")
        (source / "src/asr/c_api.map").write_text((CPP / "speech/backends/exports.map").read_text(encoding="utf-8"), encoding="utf-8")
        pieces = checkout(SENTENCEPIECE)
        require_clean(pieces)
        built = WORK / "sentencepiece"
        configure(pieces, built, ndk, [(pieces, "sentencepiece"), (built, "build")],
                  ["-DSPM_ENABLE_SHARED=OFF", "-DSPM_BUILD_TEST=OFF", "-DSPM_ENABLE_TCMALLOC=OFF"])
        run("cmake", "--build", built, "--target", "sentencepiece-static", "-j", jobs)
        off = ["GGML_NATIVE", "GGML_OPENMP", "GGML_CPU_KLEIDIAI", "GGML_METAL", "GGML_CUDA", "NEMO_SPEECH_GGML_PATCHED"]
        off += ["NEMO_SPEECH_BUILD_" + part for part in ("DIAR", "TTS", "NMT", "CLI", "MIC_CAPTURE", "HTTP", "GRPC", "TESTS", "EXAMPLES", "TOOLS")]
        return source, [cpp, f"-DCMAKE_PROJECT_nemo_speech_INCLUDE={(REPO / 'scripts/speech/nemo-inject.cmake').as_posix()}",
                        "-DBUILD_SHARED_LIBS=OFF", "-DNEMO_SPEECH_BUILD_ASR=ON", *(f"-D{name}=OFF" for name in off),
                        f"-DSENTENCEPIECE_STATIC_LIB={(built / 'src/libsentencepiece.a').as_posix()}",
                        f"-DSENTENCEPIECE_INCLUDE_DIR={(pieces / 'src').as_posix()}"]
    require_clean(source)
    recipe, variable = {"transcribepsy": ("transcribepsy.cmake", "TRANSCRIBEPSY_SOURCE"),
                        "transcribe_cpp": ("transcribe-cpp.cmake", "TRANSCRIBE_SOURCE"),
                        "audar": ("modern_cpu/audar.cmake", "LLAMA_SOURCE"),
                        "owsm": ("modern_cpu/owsm.cmake", "AUDIOCPP_SOURCE")}[engine]
    project.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(REPO / "scripts/speech" / recipe, project / "CMakeLists.txt")
    flags = [cpp, f"-D{variable}={source.as_posix()}"]
    if engine == "transcribe_cpp":
        flags.append(f"-DCMAKE_PROJECT_hearth_transcribe_cpp_INCLUDE={(REPO / 'scripts/speech/expansion/adapter.cmake').as_posix()}")
    if engine == "owsm":
        prepared = WORK / "prepared-owsm"
        subprocess.run([sys.executable, "-X", "utf8", str(REPO / "scripts/speech/modern_cpu/prepare-owsm.py"), str(source), str(prepared)], check=True)
        flags.append(f"-DOWSM_PREPARED={prepared.as_posix()}")
    return project, flags


def compiled_sources(build):
    """Hearth files the compiler opened for this library, from Ninja's dependency log."""
    names = set()
    for line in output("ninja", "-C", build, "-t", "deps").splitlines():
        if not line.startswith(" "):
            continue
        path = Path(os.path.normpath(build / line.strip()))
        if path.is_relative_to(CPP):
            names.add(path.relative_to(REPO).as_posix())
    if not names:
        raise SystemExit(f"Ninja recorded no Hearth sources in {build}")
    return names


def inspect(binary, name, exports, tools, folders, march):
    """Refuse a library that is not the engine, ABI and instruction set it claims to be."""
    exe = ".exe" if os.name == "nt" else ""
    data = binary.read_bytes()
    verify_elf("arm64-v8a", data)
    for folder in folders:
        for spelling in {str(folder), folder.as_posix()}:
            if spelling.encode() in data:
                raise SystemExit(f"{name} contains the build folder {spelling}")
    dynamic = output(tools / f"llvm-readelf{exe}", "-d", binary)
    needed = re.findall(r"\(NEEDED\).*?\[(.*?)\]", dynamic)
    if set(needed) - SYSTEM_LIBRARIES:
        raise SystemExit(f"{name} needs unexpected libraries: {needed}")
    if re.findall(r"\(SONAME\).*?\[(.*?)\]", dynamic) != [name]:
        raise SystemExit(f"{name} has the wrong SONAME")
    symbols = output(tools / f"llvm-nm{exe}", "-D", "--defined-only", binary)
    exported = sorted(line.split()[-1] for line in symbols.splitlines() if line.split())
    if exported != sorted(exports):
        raise SystemExit(f"{name} exports {exported[:12]}")
    pages = [int(line.split()[-1], 16) for line in output(tools / f"llvm-readelf{exe}", "-lW", binary).splitlines() if line.strip().startswith("LOAD ")]
    if not pages or min(pages) < 16384:
        raise SystemExit(f"{name} is not aligned to 16 KB pages")
    code = output(tools / f"llvm-objdump{exe}", "-d", "--no-show-raw-insn", "--mattr=+all", binary)
    dot = len(re.findall(r"\t[su]dot\t", code))
    # +fp16 sums in half precision and +i8mm needs a newer CPU than the app checks for.
    matrix = re.findall(r"\t(?:us|[su])mmla\t|\t(?:us|su)dot\t", code)
    newer = re.findall(r"\tbf(?:dot|mmla)\t[^\n]*|\tf(?:mla|mls|mul|add|sub|div)\t[^\n]*\.[48]h[^\n]*", code)
    if bool(dot) != ("dotprod" in march) or bool(matrix) != ("i8mm" in march) or newer:
        raise SystemExit(f"{name}: {dot} dot products and {len(matrix)} matrix products for {march}, others: {newer[:3]}")
    return {"abi": "arm64-v8a", "file": name, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(),
            "dependencies": needed, "minPageAlignment": min(pages), "dotProductInstructions": dot}


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("engines", nargs="*", metavar="ENGINE", help=", ".join(ENGINES))
    parser.add_argument("--stage", action="store_true", help="copy all six into jniLibs and record how they were built")
    parser.add_argument("--variant", choices=VARIANTS, default="dotprod", help="build another variant for the benchmark app")
    options = parser.parse_args()
    engines = options.engines or list(ENGINES)
    if set(engines) - set(ENGINES):
        parser.error("Unknown engine: " + ", ".join(sorted(set(engines) - set(ENGINES))))
    if options.stage and (options.variant != "dotprod" or set(engines) != set(ENGINES)):
        parser.error("--stage needs all six dotprod engines, so the record describes one snapshot")
    march, repack = VARIANTS[options.variant]
    ndk, tools = toolchain()
    jobs = os.environ.get("HEARTH_BUILD_JOBS", "4")
    results = []
    for engine in engines:
        library, target, spec, exports, _ = ENGINES[engine]
        source = checkout(spec)
        project, flags = prepare(engine, source, ndk, jobs)
        build = WORK / options.variant / engine
        configure(project, build, ndk, [(build, "build"), (WORK, "work"), (source, engine), (REPO, "hearth")],
                  [*flags, f"-DGGML_CPU_ARM_ARCH={march}", f"-DGGML_CPU_REPACK={'ON' if repack else 'OFF'}",
                   f"-DCMAKE_RELEASE_POSTFIX=_{options.variant}"])
        run("cmake", "--build", build, "--target", target, "-j", jobs)
        name = f"{library}_{options.variant}.so"
        built = next(build.rglob(name))
        final = build / "stripped" / name
        final.parent.mkdir(exist_ok=True)
        run(tools / ("llvm-strip.exe" if os.name == "nt" else "llvm-strip"), "--strip-unneeded", built, "-o", final)
        entry = inspect(final, name, exports, tools, (REPO, source, WORK), march)
        results.append((engine, spec, final, entry, compiled_sources(build)))
        print(f"Built {name}: {entry['bytes']} bytes, {entry['dotProductInstructions']} dot products")
    if not options.stage:
        return
    recipes = {"scripts/build-arm-dotprod.py"}
    for engine, _, _, _, compiled in results:
        recipes.update(ENGINES[engine][4], compiled)
    snapshot = {name: text_sha256(REPO / name) for name in sorted(recipes)}
    artifacts = []
    for engine, spec, final, entry, _ in results:
        shutil.copyfile(final, LIBS / "arm64-v8a" / entry["file"])
        artifacts.append({"engine": engine, "sourceRepo": spec[0], "sourceRevision": spec[1], **entry,
                          "sourceSetSha256": source_set_digest(snapshot)})
    RECORD.parent.mkdir(parents=True, exist_ok=True)
    RECORD.write_text(json.dumps({
        "march": MARCH, "ndk": NDK_VERSION, "platform": "android-28", "repack": False,
        "selection": "Opened only when the CPU reports every feature the march allows; otherwise the baseline library beside it.",
        "sources": snapshot, "artifacts": artifacts}, indent=2) + "\n", encoding="utf-8", newline="\n")
    # native_abis.update_checksums writes backslashes and CRLF on Windows, and other records pin that file.
    libraries = sorted(path for abi in ABIS for path in (LIBS / abi).glob("*.so"))
    (LIBS / "SHA256SUMS").write_text("".join(
        f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.relative_to(LIBS).as_posix()}\n" for path in libraries),
        encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
