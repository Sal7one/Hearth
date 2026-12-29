"""Build Hearth's Android ARM64 Nemotron 3.5 library and optional CPU fallbacks."""
import argparse
import importlib.util
import json
import os
from pathlib import Path
import shutil
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
OUT = ROOT / "build/i8mm/nemo"
spec = importlib.util.spec_from_file_location("recipes", ROOT / "scripts/build-arm-dotprod.py")
r = importlib.util.module_from_spec(spec)
spec.loader.exec_module(r)
r.WORK = OUT
LIB, TARGET, SOURCE, EXPORTS, RECIPES = r.ENGINES["nemotron"]
GGML = "c03b4e2bcece5134827881af90242086daf75be5"
MARCH = r.MARCH + "+i8mm"


def pinned_copy(source, dest, revision):
    """Only patch our private checkout. The shared sources also build the fallback."""
    if r.git(source, "rev-parse", "HEAD") != revision:
        raise SystemExit(f"Unexpected checkout of {source}")
    archive = OUT / (revision + ".zip")
    r.run("git", "-C", source, "archive", "--format=zip", "-o", archive, revision,
          "--", ".", ":(exclude)src/tts", ":(exclude)test_files")
    with zipfile.ZipFile(archive) as z:
        z.extractall(dest)
    # Keep the existing CMake preparation recipe's status probes inside this
    # private work tree. Archive input always comes from a pinned commit.
    r.run("git", "init", "-q", dest)


def replace(text, before, after):
    if text.count(before) != 1:
        raise SystemExit(f"NeMo loader changed around {before!r}")
    return text.replace(before, after)


def patch(source):
    path = source / "src/runtime/ggml/tensor_container.cpp"
    text = path.read_text(encoding="utf-8")
    text = replace(text, '#include "runtime.h"', '#include "runtime.h"\n#include "hearth_i8mm.h"')
    anchor = "    ggml_bf_context bf_ctx = get_ctx_of_buffer_type(buft);"
    text = replace(text, anchor, """    // The persistent weight alone uses packed storage. Keep the layer's
    // graph and activation arena on NeMo's ordinary CPU buffer.
    const auto storage = hearth_weight_storage(buft, name, meta);
    ggml_bf_context bf_ctx = get_ctx_of_buffer_type(storage);""")
    anchor = "        backend_buffers.emplace_back(buf);\n    }\n}"
    text = replace(text, anchor, """        backend_buffers.emplace_back(buf);
        if (buft == ggml_backend_cpu_repack_buffer_type()) {
            hearth_check_packed_context(bf_ctx.ctx);
        }
    }
}""")
    path.write_text(text, encoding="utf-8", newline="\n")
    shutil.copyfile(HERE / "hearth_i8mm.h", path.with_name("hearth_i8mm.h"))

    path = source / "src/asr/encoder/rel_pos_attention.cpp"
    text = path.read_text(encoding="utf-8")
    anchor = '        const char* parts[3] = {".linear_q.weight", ".linear_k.weight", ".linear_v.weight"};'
    text = replace(text, anchor, """        // A packed buffer requires a single write of the entire matrix.
        // The loader reuses its scratch buffer, so copy each third before the next read.
        std::vector<char> stacked(ggml_nbytes(w.tensor));
""" + anchor)
    text = replace(text, """                ggml_backend_tensor_set(w.tensor, data, i * third, third);
            }
        }
        if (planar_q8) {""", """                std::copy_n(data, third, stacked.data() + i * third);
            }
        }
        if (!planar_q8) {
            ggml_backend_tensor_set(w.tensor, stacked.data(), 0, stacked.size());
        }
        if (planar_q8) {""")
    path.write_text("#include <algorithm>\n#include <vector>\n" + text, encoding="utf-8", newline="\n")

    # Upstream builds the cache-aware encoder lazily on the first audio push.
    # Build it during stream creation instead, after right context is final,
    # while Hearth can still fall back without dropping any audio.
    path = source / "src/asr/runner.cpp"
    text = path.read_text(encoding="utf-8")
    text = replace(text, """    // The per-stream K/V/conv cache is device-resident (cache_state_), allocated
    // lazily on first encode. Only attn_mask stays host-side - it's a per-call""",
                   """    if (enc_cfg_.n_layers != 24 || enc_cfg_.d_model != 1024)
        throw std::runtime_error("Nemotron I8MM requires the 0.6B streaming encoder");
    cache_state_ = model_->make_cache_state();

    // Only attn_mask stays host-side - it's a per-call""")
    path.write_text(text, encoding="utf-8", newline="\n")

    path = source / "src/asr/recognizer.cpp"
    text = path.read_text(encoding="utf-8")
    text = replace(text, """    return std::make_unique<BufferedStreamRunner>(
        static_cast<CtcModel*>(model_.get()), cfg_, flashlight_resources_, vad_model_);""",
                   """    throw std::runtime_error("Nemotron I8MM requires a streaming transducer");""")
    path.write_text(text, encoding="utf-8", newline="\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fallbacks", action="store_true", help="Also rebuild baseline and dot-product")
    options = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    ndk, tools = r.toolchain()
    jobs = os.environ.get("HEARTH_BUILD_JOBS", "4")
    cache = r.checkout(SOURCE)
    if r.git(cache, "rev-parse", "HEAD:ggml") != GGML:
        raise SystemExit("Unexpected NeMo ggml revision")
    if not (cache / "ggml/CMakeLists.txt").exists():
        r.run("git", "-C", cache, "submodule", "update", "--init", "--depth", "1", "ggml")
    build_variant(cache, ndk, tools, jobs, True)
    if options.fallbacks:
        build_variant(cache, ndk, tools, jobs, False)


def build_variant(cache, ndk, tools, jobs, packed):
    source = OUT / ("src" if packed else "interim-src")
    pinned_copy(cache, source, SOURCE[1])
    pinned_copy(cache / "ggml", source / "ggml", GGML)
    project, flags = r.prepare("nemotron", source, ndk, jobs)
    if packed:
        patch(source)
    for variant in (["obj"] if packed else ["dotprod", "baseline"]):
        build = OUT / variant
        march = MARCH if packed else r.VARIANTS[variant][0]
        suffix = {"obj": "_i8mm_q8", "dotprod": "_dotprod", "baseline": ""}[variant]
        r.configure(project, build, ndk, [(build, "build"), (source, "nemo"), (OUT, "work"), (ROOT, "hearth")],
                    [*flags, f"-DCMAKE_PROJECT_nemo_speech_INCLUDE={(HERE / 'interim.cmake').as_posix()}",
                     f"-DGGML_CPU_ARM_ARCH={march}", f"-DGGML_CPU_REPACK={'ON' if packed else 'OFF'}",
                     f"-DCMAKE_RELEASE_POSTFIX={suffix}"])
        r.run("cmake", "--build", build, "--target", TARGET, "-j", jobs)
        finalize(tools, source, build, march, suffix, packed)


def finalize(tools, source, build, march, suffix, packed):
    name = LIB + suffix + ".so"
    built = next(build.rglob(name))
    final = OUT / name
    ext = ".exe" if os.name == "nt" else ""
    r.run(tools / ("llvm-strip" + ext), "--strip-unneeded", built, "-o", final)
    entry = r.inspect(final, name, EXPORTS, tools, (ROOT, source, OUT), march)
    inputs = {*RECIPES, "scripts/build-arm-dotprod.py", "scripts/native_abis.py",
              *(f"scripts/speech/i8mm/nemo/{s}" for s in ("build.py", "interim.cmake")),
              *r.compiled_sources(build)}
    if packed:
        inputs.add("scripts/speech/i8mm/nemo/hearth_i8mm.h")
    entry.update(march=march, sourceRepo=SOURCE[0], sourceRevision=SOURCE[1],
                 ggmlRevision=GGML, sentencePieceRevision=r.SENTENCEPIECE[1],
                 ndk=r.NDK_VERSION, platform="android-28", repack=packed,
                 compiler=r.output(tools / ("clang" + ext), "--version").splitlines()[0],
                 sources={key: r.text_sha256(ROOT / key) for key in sorted(inputs)})
    manifest = OUT / ("metadata.json" if packed else build.name + ".json")
    manifest.write_text(json.dumps(entry, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(name, entry["sha256"])


if __name__ == "__main__":
    main()
