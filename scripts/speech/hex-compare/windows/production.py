"""Verify the production Windows speech plugins on CPU and the default Vulkan adapter.

Prepare fixtures and the app image as in README.md. Run from the repository root:
python scripts/speech/hex-compare/windows/production.py --output build/hex-match/production-windows.json
"""
import argparse
from pathlib import Path
import json
import os
from statistics import median
import subprocess
import sys
import tempfile

import run

sys.path.insert(0, str(run.HERE.parent))
from score import corpus, edits, words

DATA = run.ROOT / "docs/benchmarks/2026-12-28-hex/data"
CORPORA = {"fleurs": run.MATCH / "corpus", "jfk": run.MATCH / "hex-corpus"}
MODELS = ("parakeet-110m", "parakeet-unified", "cohere-nano-q8")
LIBRARIES = {"cpu": "hearth_parakeet", "vulkan": "hearth_parakeet_vulkan"}


def accuracy(references, observed, weights, device, name):
    """Compare against the recorded first measured pass of the same official Hex model."""
    official = {}
    for line in (DATA / f"{name}-hex-service.jsonl").read_text(encoding="utf-8").splitlines():
        row = json.loads(line)
        if row["run"] == 1 and row["weights_sha256"] == weights and device in row["engine"].lower().split():
            official[row["id"]] = row["text"]
    if official.keys() != references.keys():
        raise ValueError(f"Missing matched {device} Hex comparison for {name}")
    count = sum(len(ref) for _, ref in references.values())
    errors = {key: edits(ref, words(observed[key])) for key, (_, ref) in references.items()}
    return dict(reference_words=count, edits=sum(errors.values()), wer_percent=100 * sum(errors.values()) / count,
                edits_by_clip=errors, hex_normalized_differences=[
                    key for key in official if words(official[key]) != words(observed[key])])


def verify(args, work):
    # This process and its JVM children use the driver's default device list.
    os.environ.pop("GGML_VK_VISIBLE_DEVICES", None)
    native = json.loads((run.NATIVE / "manifest.json").read_text(encoding="utf-8"))
    libraries = {}
    for lib in (*LIBRARIES.values(), "hearth_desktop_backend_speech"):
        dll = lib + ".dll"
        libraries[dll] = run.digest(run.NATIVE / dll)
        if libraries[dll] != native["files"][dll]:
            raise ValueError(f"Native manifest mismatch for {dll}")
    pins = json.loads((DATA / "hex-weights.json").read_text(encoding="utf-8"))
    weights = {item["file"]: item["sha256"] for item in pins["models"]}
    refs, clips = {}, []
    for name, folder in CORPORA.items():
        manifest = folder / "manifest.tsv"
        if manifest.read_text(encoding="utf-8-sig") != (DATA / f"{name}.tsv").read_text(encoding="utf-8-sig"):
            raise ValueError(f"Unexpected {name} manifest")
        refs[name] = corpus(manifest, True)
        clips.extend(run.wavs(folder))

    classes = run.ROOT / "desktop-runtime/build/classes/kotlin/main"
    classpath = os.pathsep.join(map(str, (work, classes, run.APP / "*")))
    subprocess.run(["javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                    "-cp", classpath, "-d", work, run.HERE / "HearthBatch.java"], check=True)
    results = {}
    for model in MODELS:
        path = run.ENGINES[model][-1]
        backend = "cohere_v2" if model == "cohere-nano-q8" else "parakeet"
        entry = f"hearth_{backend}_file_backend_v1"
        pin = {path.name: weights[path.name]}
        if run.digest(path) != weights[path.name]:
            raise ValueError(f"Unexpected model file for {model}")
        item = results[model] = dict(weights_sha256=pin, entry=entry)
        for device, lib in LIBRARIES.items():
            key = f"production-{model}-{device}"
            run.ENGINES[key] = (lib, backend, entry, device, path)
            rows = list(run.benchmark(key, args, clips, classpath, work))
            execution = rows[0]["execution"]
            if rows[0]["library_sha256"] != libraries[lib + ".dll"] or rows[0]["weights_sha256"] != pin:
                raise ValueError(f"Unexpected model or native library for {key}")
            if f"primary compute: {device} /" not in execution or rows[0]["benchmark_plugin"]:
                raise ValueError(f"Wrong backend for {key}: {execution}")
            print(execution, flush=True)
            observed = {r["id"]: r["text"] for r in rows if r["run"] == 1}
            item[device] = dict(execution=execution, transcripts=observed,
                                **{n: accuracy(refs[n], observed, pin, device, n) for n in refs})
            if args.timings:
                measured = [r for r in rows if r["run"] > 0]
                durations = {clip: [r["ms"] for r in measured if r["id"] == clip] for clip in observed}
                item[device]["timing"] = dict(
                    open_ms=rows[0]["load_ms"], first_clip_ms=rows[0]["ms"], clip_ms=durations,
                    fleurs_ms=round(sum(median(durations[k]) for k in refs["fleurs"]), 3),
                    changed_transcripts=sum(r["text"] != observed[r["id"]] for r in measured),
                )
        item["identical_transcripts"] = item["cpu"]["transcripts"] == item["vulkan"]["transcripts"]
    if any(run.digest(run.NATIVE / dll) != sha for dll, sha in libraries.items()):
        raise ValueError("The native bundle changed during verification. Re-run after staging finishes.")
    return dict(platform="windows-x64", runner="HearthBatch / DesktopBackendSpeechEngine / JNI",
                transcribe_revision=native["upstreams"]["parakeetRevision"], library_sha256=libraries,
                threads=args.threads, language="en", ggml_vk_visible_devices=None,
                normalization="hearth", passes=args.rounds, warmup=clips[0].stem, results=results)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--timings", action="store_true", help="Time three measured passes after the first clip")
    parser.set_defaults(model=None, rounds=1, threads=4)
    args = parser.parse_args()
    if args.timings:
        args.rounds = 3
    if args.output.exists():
        parser.error("Use a new output path")
    run.WORK.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=run.WORK) as temp:
        report = verify(args, Path(temp))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("x", encoding="utf-8", newline="\n") as stream:
        print(json.dumps(report, ensure_ascii=False, indent=2), file=stream)


if __name__ == "__main__":
    main()
