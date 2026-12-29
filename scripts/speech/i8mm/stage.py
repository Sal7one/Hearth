#!/usr/bin/env python3
"""Build or verify Hearth's ARM64 Q8 speech variants and optional NeMo CPU fallbacks."""
import argparse
import hashlib
import json
from pathlib import Path
import runpy
import subprocess
import sys
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
NATIVE = ROOT / "common-jni/src/main"
LIBS = NATIVE / "jniLibs"
LICENSES = NATIVE / "assets/licenses"
RECORD = LICENSES / "arm-i8mm/runtime-build.json"
ABI = "arm64-v8a"
MARCH = "armv8.2-a+dotprod+i8mm"
SUFFIX = "_i8mm_q8.so"
BUILDERS = {"transcribe_cpp": ("cohere", "runtime.json"), "nemotron": ("nemo", "metadata.json")}
SPEECH = "common-jni/src/main/cpp/speech"
RECIPE = runpy.run_path(str(ROOT / "scripts/build-arm-dotprod.py"))
from native_abis import source_set_digest, verify_elf


def require(ok, detail):
    if not ok:
        raise ValueError(detail)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def check_sources(engine, sources):
    folder = "scripts/speech/i8mm/" + BUILDERS[engine][0]
    required = {f"{folder}/build.py", "scripts/build-arm-dotprod.py", "scripts/native_abis.py",
                f"{SPEECH}/backend_abi.h", *RECIPE["ENGINES"][engine][4]}
    if engine == "transcribe_cpp":
        required.update([f"{folder}/encoder-repack.h", f"{SPEECH}/expansion/transcribe_cpp_backend.cpp"])
    else:
        required.update([f"{folder}/hearth_i8mm.h", f"{folder}/interim.cmake",
                         f"{SPEECH}/backends/nemotron_backend.cpp"])
    require(required <= sources.keys(), f"{engine}: missing source pins {required - sources.keys()}")
    for name, digest in sources.items():
        path = (ROOT / name).resolve()
        require(path.is_relative_to(ROOT) and path.relative_to(ROOT).as_posix() == name,
                f"{engine}: invalid source path {name}")
        require(RECIPE["text_sha256"](path) == digest, f"{engine}: rebuild after change to {name}")


def check_toolchain(record):
    require(record["ndk"] == RECIPE["NDK_VERSION"] and record["platform"] == "android-28"
            and record["march"] == MARCH and record["repack"] is True, "Unexpected I8MM configuration")


def check_dependencies(engine, record):
    if engine == "transcribe_cpp":
        baseline = json.loads((LICENSES / "speech-expansion/runtime-build.json").read_bytes())
        ggml = baseline["vendoredGgmlUpstreamRevision"]
    else:
        ggml = "c03b4e2bcece5134827881af90242086daf75be5"
        require(record["sentencePieceRevision"] == RECIPE["SENTENCEPIECE"][1], "Unexpected SentencePiece pin")
    require(record["ggmlRevision"] == ggml, f"{engine}: unexpected GGML pin")


def inspect_build(engine, tools):
    folder, metadata = BUILDERS[engine]
    work = ROOT / "build/i8mm" / folder
    record = json.loads((work / metadata).read_bytes())
    lib, _, spec, exports, _ = RECIPE["ENGINES"][engine]
    name = lib + SUFFIX
    require(record["sourceRevision"] == spec[1] and record["sourceRepo"].removesuffix(".git") ==
            spec[0].removesuffix(".git"), f"{engine}: unexpected build inputs")
    check_toolchain(record)
    check_dependencies(engine, record)
    sources = record["sources"]
    check_sources(engine, sources)
    # The shared inspector checks ARM64, SMMLA, dot-product instructions, SONAME,
    # exports, permitted dependencies, 16 KiB alignment and build-path leakage.
    path = work / name
    result = RECIPE["inspect"](path, name, exports, tools, (ROOT, work), MARCH)
    data = path.read_bytes()
    require(record["sha256"] == result["sha256"] == sha(data), f"{name}: build digest mismatch")
    result.update(engine=engine, sourceRepo=spec[0], sourceRevision=spec[1],
                  compiler=record["compiler"], ggmlRevision=record["ggmlRevision"],
                  sources=dict(sorted(sources.items())), sourceSetSha256=source_set_digest(sources))
    if engine == "nemotron":
        result["sentencePieceRevision"] = record["sentencePieceRevision"]
    return result, data


def nemo_fallbacks(packed, files=None, tools=None):
    # Baseline and dotprod share the exact same language patch and pinned
    # adapter as I8MM. Keep the original all-engine snapshots intact.
    sources = dict(packed["sources"])
    del sources["scripts/speech/i8mm/nemo/hearth_i8mm.h"]
    digest = source_set_digest(sources)
    for variant, group, name in (("baseline", "speech", "libhearth_nemotron.so"),
                                 ("dotprod", "arm-dotprod", "libhearth_nemotron_dotprod.so")):
        manifest = LICENSES / group / "runtime-build.json"
        record = json.loads(manifest.read_bytes())
        item, = (a for a in record["artifacts"] if a["abi"] == ABI and a["file"] == name)
        march = RECIPE["VARIANTS"][variant][0]
        if files is not None:
            work = ROOT / "build/i8mm/nemo"
            built = json.loads((work / (variant + ".json")).read_bytes())
            require(built["sources"] == sources and built["march"] == march and not built["repack"],
                    f"{name}: incompatible adapter or CPU configuration")
            for key in ("sourceRepo", "sourceRevision", "sentencePieceRevision", "ggmlRevision", "compiler"):
                require(built[key] == packed[key], f"{name}: different {key} from I8MM")
            require(built["ndk"] == RECIPE["NDK_VERSION"] and built["platform"] == "android-28", name)
            result = RECIPE["inspect"](work / name, name, ["hearth_speech_backend_v1"], tools, (ROOT, work), march)
            data = (work / name).read_bytes()
            require(built["sha256"] == result["sha256"] == sha(data), f"{name}: digest mismatch")
            item.update(result, nemoSourcesSha256=digest)
            files[LIBS / ABI / name] = data
            files[manifest] = (json.dumps(record, indent=2) + "\n").encode()
        else:
            data = (LIBS / ABI / name).read_bytes()
            verify_elf(ABI, data)
            require(item["bytes"] == len(data) and item["sha256"] == sha(data)
                    and item.get("nemoSourcesSha256") == digest, f"{name}: rebuild and stage NeMo with --fallbacks")
        yield item


def stage(rebuild, write, fallbacks=False):
    _, tools = RECIPE["toolchain"]()
    files, artifacts = {}, []
    for engine, (folder, _) in BUILDERS.items():
        if rebuild:
            extra = ["--fallbacks"] if fallbacks and engine == "nemotron" else []
            subprocess.run([sys.executable, "-B", HERE / folder / "build.py", *extra], cwd=ROOT, check=True)
        item, data = inspect_build(engine, tools)
        files[LIBS / ABI / item["file"]] = data
        artifacts.append(item)
    manifest = dict(abi=2, architectures=[ABI], ndk=RECIPE["NDK_VERSION"], platform="android-28",
                    march=MARCH, repack=True, acceleration="cpu", artifacts=artifacts)
    files[RECORD] = (json.dumps(manifest, indent=2) + "\n").encode()
    # Update only the selected pins. Never bless an unrelated library from a dirty checkout.
    sums = LIBS / "SHA256SUMS"
    packed = next(i for i in artifacts if i["engine"] == "nemotron")
    # Check existing receipts before publishing when no fallback build was
    # requested. A changed shared recipe requires rebuilding all three.
    variants = list(nemo_fallbacks(packed, files if fallbacks else None, tools))
    selected = artifacts + variants if fallbacks else artifacts
    pins = {f"{ABI}/{item['file']}": item["sha256"] for item in selected}
    lines = [line for line in sums.read_text().splitlines() if line.split()[1] not in pins]
    lines.extend(f"{digest}  {name}" for name, digest in pins.items())
    files[sums] = ("\n".join(sorted(lines, key=lambda line: line.split()[1])) + "\n").encode()
    # The second build can take minutes. Refuse to stage a mixed source snapshot
    # if a recipe or shared header was edited while the other engine compiled.
    for item in artifacts:
        check_sources(item["engine"], item["sources"])
    for path, data in files.items():
        if path.is_file() and path.read_bytes() == data:
            continue
        require(write, f"Rebuilt output differs from {path.relative_to(ROOT)}")
        path.write_bytes(data)


def verify_pins():
    """Check source snapshots and release binaries without rebuilding or accessing the network."""
    record = json.loads(RECORD.read_bytes())
    check_toolchain(record)
    require(record["abi"] == 2 and record["architectures"] == [ABI] and record["acceleration"] == "cpu",
            "Unexpected I8MM ABI or acceleration")
    require(sorted(item["engine"] for item in record["artifacts"]) == sorted(BUILDERS), "Unexpected I8MM engines")
    pins = (LIBS / "SHA256SUMS").read_text().splitlines()
    variants = {}
    for item in record["artifacts"]:
        engine = item["engine"]
        lib, _, spec, _, _ = RECIPE["ENGINES"][engine]
        name = lib + SUFFIX
        require(item["sourceRepo"] == spec[0] and item["sourceRevision"] == spec[1]
                and item["abi"] == ABI and item["file"] == name, f"{name}: unexpected revision or ABI")
        check_dependencies(engine, item)
        check_sources(engine, item["sources"])
        require(item["sourceSetSha256"] == source_set_digest(item["sources"]), f"{name}: stale source set")
        path = LIBS / ABI / name
        data = path.read_bytes()
        verify_elf(ABI, data)
        require(item["bytes"] == len(data) and item["sha256"] == sha(data)
                and pins.count(f"{sha(data)}  {ABI}/{name}") == 1, f"{name}: incorrect size or digest")
        require(item["dotProductInstructions"] > 0 and item["minPageAlignment"] >= 16384
                and set(item["dependencies"]) <= RECIPE["SYSTEM_LIBRARIES"], f"{name}: unexpected ELF metadata")
        variants[name] = item
    for item in nemo_fallbacks(variants["libhearth_nemotron_i8mm_q8.so"]):
        require(pins.count(f"{item['sha256']}  {ABI}/{item['file']}") == 1, "Missing NeMo fallback checksum")
    return variants


def verify_apk(path, variants):
    """Also check the actual unmodified CPU fallback files in Quest or Android ARM64 APKs."""
    pins = {name: digest for digest, name in (line.split() for line in (LIBS / "SHA256SUMS").read_text().splitlines())}
    with zipfile.ZipFile(path) as apk:
        entries = apk.namelist()
        optimized = [name for name in entries if name.startswith("lib/") and name.endswith(SUFFIX)]
        require(sorted(optimized) == sorted(f"lib/{ABI}/{name}" for name in variants),
                f"{path}: missing or unexpected ARM64 I8MM libraries")
        for variant in variants:
            for suffix in (SUFFIX, "_dotprod.so", ".so"):
                name = f"{ABI}/{variant.removesuffix(SUFFIX)}{suffix}"
                require(entries.count("lib/" + name) == 1 and sha(apk.read("lib/" + name)) == pins[name],
                        f"{path}: missing, duplicate or changed {name}")
        for family in ("arm-i8mm", "speech/nemo-speech", "speech/sentencepiece", "speech/ggml",
                       "speech-expansion/transcribe.cpp"):
            notices = [p for p in (LICENSES / family).rglob("*") if p.is_file()]
            require(notices, f"{family}: missing notices")
            for notice in notices:
                name = "assets/licenses/" + notice.relative_to(LICENSES).as_posix()
                require(entries.count(name) == 1 and apk.read(name) == notice.read_bytes(),
                        f"{path}: missing, duplicate or changed {name}")
    print(f"{path.name}: verified both ARM64 variants, four fallbacks and notices")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build", action="store_true", help="Rebuild and compare with the checked-in artifacts")
    parser.add_argument("--stage", action="store_true", help="Install both verified outputs from build/i8mm")
    parser.add_argument("--fallbacks", action="store_true", help="Include both ARM64 NeMo CPU fallback outputs")
    parser.add_argument("--verify-apk", type=Path, action="append", default=[], help="Check an ARM64 APK")
    args = parser.parse_args()
    if args.build or args.stage:
        stage(args.build, args.stage, args.fallbacks)
    variants = verify_pins()
    for file, item in variants.items():
        print(file, item["sha256"])
    for apk in args.verify_apk:
        verify_apk(apk, variants)


if __name__ == "__main__":
    main()
