#!/usr/bin/env python3
"""Build every CPU variant the benchmark app compares, into build/bench/jniLibs.

Usage: build_libraries.py [ENGINE ...]     (default: all; HEARTH_BUILD_JOBS sets the parallelism)

Uses the pinned sources and recipes of scripts/build-arm-dotprod.py. Nothing here ships in Hearth:
the shipped libraries come from common-jni, so the app times exactly those as well.
"""
import importlib.util
import os
import shutil
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("recipes", REPO / "scripts/build-arm-dotprod.py")
recipes = importlib.util.module_from_spec(spec)
spec.loader.exec_module(recipes)
OUT = REPO / "build/bench/jniLibs/arm64-v8a"


def prepare_translation():
    """Keep the prompt-cache experiment and its host tests out of the pinned app runtime."""
    source = REPO / "common-jni/src/main/cpp/translation"
    target = REPO / "build/bench/translation"
    shutil.copytree(source, target, dirs_exist_ok=True)
    patch = REPO / "bench/src/main/cpp/prompt-cache.patch"
    subprocess.run(["git", "-c", "core.autocrlf=false", "apply", "--no-index", "--directory=build/bench/translation", "-"],
                   cwd=REPO, input=patch.read_bytes().replace(b"\r\n", b"\n"), check=True)
    return target


def main():
    ndk, tools = recipes.toolchain()
    jobs = os.environ.get("HEARTH_BUILD_JOBS", "4")
    OUT.mkdir(parents=True, exist_ok=True)
    engines = sys.argv[1:] or list(recipes.ENGINES)
    for engine in engines:
        library, target, source_spec, exports, _ = recipes.ENGINES[engine]
        source = recipes.checkout(source_spec)
        # Speech baselines and dotprod copies are in common-jni. Translation needs its own, to set the thread count.
        variants = list(recipes.VARIANTS) if engine == "translation" else ["dotprod_repack", "i8mm", "i8mm_repack"]
        if engine == "translation":
            translation = prepare_translation()
            library, target, exports = "libhearth_bench_translation", "hearth_bench_translation", ["hearth_bench_translation_v1"]
        for variant in variants:
            march, repack = recipes.VARIANTS[variant]
            name = f"{library}_{variant}.so"
            project, flags = recipes.prepare(engine, source, ndk, jobs)
            if engine == "translation":
                flags.append(f"-DHEARTH_BENCH_TRANSLATION={translation.as_posix()}")
                flags.append(f"-DCMAKE_PROJECT_transiber_translation_INCLUDE={(REPO / 'bench/src/main/cpp/translation_bench.cmake').as_posix()}")
            build = REPO / "build/bench/native" / f"{engine}-{variant}"
            recipes.configure(project, build, ndk, [(build, "build"), (recipes.WORK, "work"), (source, engine), (REPO, "hearth")],
                              [*flags, f"-DGGML_CPU_ARM_ARCH={march}", f"-DGGML_CPU_REPACK={'ON' if repack else 'OFF'}",
                               f"-DCMAKE_RELEASE_POSTFIX=_{variant}"])
            recipes.run("cmake", "--build", build, "--target", target, "-j", jobs)
            built = next(path for path in build.rglob(name))
            recipes.run(tools / ("llvm-strip.exe" if os.name == "nt" else "llvm-strip"), "--strip-unneeded", built, "-o", OUT / name)
            entry = recipes.inspect(OUT / name, name, exports, tools, (REPO, source, recipes.WORK), march)
            print(f"Built {name}: {entry['bytes']} bytes, {entry['dotProductInstructions']} dot products", flush=True)


if __name__ == "__main__":
    main()
