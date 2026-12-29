#!/usr/bin/env python3
"""Publish the 2026-12-29 Samsung replays. Use --check to re-score the public files offline."""
import argparse
import csv
import hashlib
import io
import json
import math
from pathlib import Path
import re
import tempfile

from android import RUNNERS
from corpus.verify import SHA256
import score


ROOT = Path(__file__).resolve().parents[3]
WORK = ROOT / "build/alternatives"
DATA = ROOT / "docs/benchmarks/2026-12-29-android-speech/data"
ENGLISH = "48cc60ca274bbbdb55302aa17622b785bb129dd3c47306c9bb44220ca3f5bf5d"
PARAKEET = "hearth-110-t4-w12000"
NANO = "hearth-nano-t4-w12000"
# Only reviewed public FLEURS sets. Never scan arbitrary local recordings.
SUITES = {
    "pilot1": ("bench-en", PARAKEET, 1),
    "paired6": ("bench-en", PARAKEET, 6),
    "helden": ("heldout-en", PARAKEET, 2),
    "nano6": ("bench-en", NANO, 6),
    "i8nano": ("bench-en", "speechcpp-nano-t4", 2),
    "i8nemo": ("bench-en", "speechcpp-nemo-t4", 2),
    "es": ("pilot-es", NANO, 1),
    "ru": ("pilot-ru", "giga-ctc-dot-t4", 1),
    "ar": ("pilot-ar", NANO, 1),
    "zh": ("pilot-zh", NANO, 1),
}


def digest(path):
    # A checkout may use CRLF while the source manifests are pinned with LF.
    return hashlib.sha256(path.read_bytes().replace(b"\r\n", b"\n")).hexdigest()


def manifest_for(corpus, folder, check):
    part, language = corpus.split("-")
    source = ROOT / "build/hex-match/corpus" if part == "bench" else WORK / "corpus" / part / language
    manifest = folder / (corpus + ".tsv")
    if not check:
        manifest.write_bytes((source / "manifest.tsv").read_bytes().replace(b"\r\n", b"\n"))
    if digest(manifest) != (ENGLISH if part == "bench" else SHA256[part][language]):
        raise ValueError(f"Unexpected reference manifest {corpus}")
    return manifest


def thermal(row):
    level, temp = row["thermal"], row["battery_C"]
    if type(level) is not int or level not in range(3) or type(temp) not in (float, int) or not math.isfinite(temp):
        raise ValueError("Unexpected device temperature or severe thermal status")
    return [level, temp]


def export_suite(source, manifest, target, baseline, passes):
    hashes = {name: value for value, name in
              (line.split() for line in (source / "hashes.txt").read_text().splitlines())}
    with manifest.open(encoding="utf-8", newline="") as stream:
        wavs = {"wavs/" + r["id"] + ".wav": r["sha256"] for r in csv.DictReader(stream, delimiter="\t")}
    if wavs != {k: v for k, v in hashes.items() if k.startswith("wavs/")}:
        raise ValueError(f"{source.name}: device WAV hashes differ from reference")

    paths = sorted(source.glob("*.jsonl"))
    scored = score.score(manifest, paths, baseline, expected_runs=passes)
    if scored != json.loads((source / "summary.json").read_bytes()):
        raise ValueError(f"{source.name}: local summary differs from re-scored observations")
    engines, files = {}, set()
    with target.open("w", encoding="utf-8", newline="\n") as out:
        for path in paths:
            name = path.stem
            runner = re.fullmatch(r"([a-z0-9-]+)-t[1-8](?:-w(?:4000|12000))?", name)
            if not runner or runner[1] not in RUNNERS:
                raise ValueError(f"Unexpected engine {name}")
            exe, model = RUNNERS[runner[1]][:2]
            files.update([exe, model])
            temperatures = {}
            for line in path.read_text(encoding="utf-8").splitlines():
                row = json.loads(line)
                if (row["platform"] != "SM-S908E" or row["engine"] != name or
                        not re.fullmatch("[a-f0-9]{64}", hashes[exe]) or
                        row["executable_sha256"] != hashes[exe] or row["model_sha256"] != hashes[model]):
                    raise ValueError(f"Unexpected device, executable or model for {name}")
                if (type(row["cpu_ms"]) not in (int, float) or row["cpu_ms"] < 0 or
                        re.search(r"[A-Za-z]:[\\/]|/(?:data|home|Users|sdcard|storage|tmp)/", row["text"])):
                    raise ValueError(f"Review observation {name} {row['id']}")
                state = thermal(row["start"]) + thermal(row["stop"])
                if temperatures.setdefault(row["run"], state) != state:
                    raise ValueError(f"Conflicting thermal data for {name}")
                # The scorer can consume this JSONL directly. Keep per-process
                # readings and binary provenance once per pass in the index.
                clean = {key: row[key] for key in ("platform", "engine", "run", "id", "ms", "cpu_ms",
                                                   "load_ms", "rss_kib", "model_sha256", "text")}
                if "protocol" in row:
                    clean["protocol"] = row["protocol"]
                out.write(json.dumps(clean, ensure_ascii=False, separators=(",", ":"), allow_nan=False) + "\n")
            engines[name] = dict(executable=exe, model=model, temperatures=[temperatures[i] for i in range(1, passes + 1)])
    if files != hashes.keys() - wavs.keys():
        raise ValueError(f"{source.name}: missing a staged runner or model")
    if score.score(manifest, [target], baseline, expected_runs=passes) != scored:
        raise ValueError(f"{source.name}: sanitized scores differ from source")
    return dict(sha256=digest(target), files={k: hashes[k] for k in sorted(files)}, engines=engines)


def summarize(folder, index):
    stream = io.StringIO()
    writer = csv.writer(stream, lineterminator="\n")
    writer.writerow("suite manifest engine baseline passes clips audio_ms decode_ms realtime load_ms peak_mib "
                    "metric reference_units edits_by_pass error_percent_pass1 changed_clips".split())
    for suite, meta in index.items():
        corpus, baseline, passes = SUITES[suite]
        manifest = manifest_for(corpus, folder, True)
        path = folder / (suite + ".jsonl")
        if digest(path) != meta["sha256"]:
            raise ValueError(f"{suite}: changed observations")
        results = score.score(manifest, [path], baseline, expected_runs=passes)["results"]
        if set(meta["engines"]) != {r["engine"] for r in results}:
            raise ValueError(f"{suite}: mismatched engine list")
        for row in results:
            engine = meta["engines"][row["engine"]]
            if row["model_sha256"] != meta["files"][engine["model"]] or len(engine["temperatures"]) != passes:
                raise ValueError(f"{suite}: inconsistent model or pass metadata")
            writer.writerow([suite, manifest.name, row["engine"], int(row["engine"] == baseline), passes,
                             row["clips"], row["audio_ms"], round(row["total_ms"], 3),
                             round(row["realtime"], 3), row["median_load_ms"], round(row["peak_rss_mib"], 2),
                             row["error_metric"], row["reference_units"], "|".join(map(str, row["edits_by_run"])),
                             round(row["error_percent"], 4), len(row["changed_ids"]) if passes > 1 else ""])
        print(suite, len(results), "configurations,", passes, "passes,", sum(r["clips"] * passes for r in results), "rows")
    return stream.getvalue()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify the published files without device or build outputs")
    args = parser.parse_args()
    if args.check:
        index = json.loads((DATA / "runs.json").read_text(encoding="utf-8"))
        if not index or set(index) != {path.stem for path in DATA.glob("*.jsonl")}:
            raise SystemExit("Missing suite or incomplete run index")
        if summarize(DATA, index) != (DATA / "summary.csv").read_text(encoding="utf-8"):
            raise SystemExit("Published summary differs from observations")
        return

    index = {}
    with tempfile.TemporaryDirectory() as stage:
        folder = Path(stage)
        for suite, (corpus, baseline, passes) in SUITES.items():
            source = WORK / "benchmark" / suite
            if not (source / "summary.json").exists():
                print("Skipping absent or unfinished suite", suite)
                continue
            manifest = manifest_for(corpus, folder, False)
            index[suite] = export_suite(source, manifest, folder / (suite + ".jsonl"), baseline, passes)
        if not index or any(p.stem not in index for p in DATA.glob("*.jsonl")):
            raise SystemExit("Missing source runs. Restore local benchmark folders before exporting.")
        summary = summarize(folder, index)
        (folder / "summary.csv").write_bytes(summary.encode("utf-8"))
        (folder / "runs.json").write_bytes((json.dumps(index, indent=2) + "\n").encode("utf-8"))
        DATA.mkdir(parents=True, exist_ok=True)
        for path in folder.iterdir():
            (DATA / path.name).write_bytes(path.read_bytes())


if __name__ == "__main__":
    main()
