#!/usr/bin/env python3
"""Run Hex's native.cpp on Windows using CPU decode, one warmup per model and corpus."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import subprocess
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from score import corpus

MODELS = {
    "110m": "parakeet-tdt_ctc-110m-Q8_0.gguf",
    "unified": "parakeet-unified-en-0.6b-Q8_0.gguf",
    "cohere-nano-q8": "cohere-transcribe-2.0-nano-Q8_0.gguf",
    "nemotron-q8": "nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf",
}
SUITES = {
    "fleurs": ("corpus", "win_native", 3),
    "hjfk": ("hex-corpus", "win_native_hjfk", 3),
    "vocab": ("hex-corpus/vocabulary", "win_native_vocab", 1),
}


def digest(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def plan(folder, rounds):
    ids = list(corpus(folder / "manifest.tsv", verify=True))
    if any(not re.fullmatch(r"[\w.-]+", key, re.ASCII) for key in ids):
        raise ValueError("Invalid clip identifier")
    return [(0, ids[0])] + [
        (index, key)
        for index in range(1, rounds + 1)
        for key in ids
    ]


def measure(exe, model, threads, folder, raw, order, name):
    prefix = raw / name
    clips = prefix.with_suffix(".in.tsv")
    clips.write_text("".join(f"{key}\ten\n" for _, key in order), encoding="ascii", newline="\n")
    output = prefix.with_suffix(".tsv")
    with output.open("wb") as out, prefix.with_suffix(".log").open("wb") as log:
        subprocess.run([exe, model, str(threads), clips], cwd=folder,
                       stdout=out, stderr=log, check=True)
    rows = output.read_text(encoding="utf-8").splitlines()
    for (run, expected), row in zip(order, rows, strict=True):
        key, ms, cpu, load, rss, text = row.split("\t", 5)
        if key != expected or not all(math.isfinite(float(v)) and float(v) >= 0
                                      for v in (ms, cpu, load, rss)) or float(ms) == 0:
            raise ValueError(f"Invalid native.cpp record for {expected}")
        yield dict(platform="Windows", engine="hex-native-" + name, run=run, id=key,
                   ms=float(ms), cpu_ms=float(cpu), load_ms=float(load), rss_kib=int(rss),
                   text=text, execution="Hex native.cpp CPU / whole clip / no language hint",
                   threads_requested=threads)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work", type=Path, default=Path("build/hex-match"))
    parser.add_argument("--results", type=Path)
    parser.add_argument("--engines", nargs="+", choices=MODELS, default=list(MODELS))
    parser.add_argument("--suites", nargs="+", choices=SUITES, default=list(SUITES))
    parser.add_argument("--threads", type=int, choices=range(1, 5), default=4)
    args = parser.parse_args()
    work = args.work.resolve()
    exe = work / "android-hex/hexnative.exe"
    binary_hash = digest(exe)
    models = work / "models/hex"
    records = json.loads((models / "manifest.json").read_text(encoding="utf-8"))
    pins = {m["file"]: m["sha256"] for m in records["models"]}
    results = (args.results or work / "results").resolve()
    results.mkdir(exist_ok=True, parents=True)
    for suite in args.suites:
        subdir, stem, rounds = SUITES[suite]
        folder = work / subdir
        order = plan(folder, rounds)
        raw = work / "android-hex" / stem
        raw.mkdir(exist_ok=True, parents=True)
        selected = ["110m"] if suite == "vocab" else args.engines
        with (results / (stem + ".jsonl")).open("x", encoding="utf-8", newline="\n") as result:
            for name in selected:
                model = models / MODELS[name]
                if digest(model) != pins[model.name]:
                    raise ValueError(f"Model digest changed for {model.name}")
                print(suite, name, flush=True)
                for row in measure(exe, model, args.threads, folder, raw, order, name):
                    row["weights_sha256"] = {model.name: pins[model.name]}
                    row["binary_sha256"] = binary_hash
                    print(json.dumps(row, ensure_ascii=False), file=result, flush=True)


if __name__ == "__main__":
    main()
