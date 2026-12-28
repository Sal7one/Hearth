#!/usr/bin/env python3
"""Compare one timing metric on a shared speech corpus, using Hearth Bench scoring.

Manifest TSV columns: id, language, duration_ms, reference, sha256 (whole WAV).
Each JSONL observation has platform, engine, run, id, ms and text. Optional
load_ms and rss_kib are separate from ms. Use distinct engine labels for each
model, runtime, compute path and thread setting. Run 0 is optional warmup.
Measured runs start at 1 and must each contain every clip exactly once.

python score.py corpus/manifest.tsv device.jsonl desktop.jsonl --verify-wavs --json summary.json
"""
import argparse
import csv
import hashlib
import json
import math
import re
import unicodedata
import wave
from collections import defaultdict
from pathlib import Path
from statistics import median


def words(text, normalization="hearth"):
    if normalization == "hex-vocabulary":
        # scripts/vocabulary-eval.py splits at all punctuation, even apostrophes.
        return [word.lower() for word in re.findall(r"[^\W_]+", text)]
    if normalization == "hex-android":
        # android/benchmark/score.py preserves internal apostrophes after NFC.
        text = unicodedata.normalize("NFC", text).casefold().replace("’", "'")
        return re.findall(r"[^\W_]+(?:'[^\W_]+)*", text)
    # Same as bench/Report.kt: lowercase Unicode letters, numbers and ASCII apostrophes.
    return re.findall(r"(?:[^\W_]|')+", text.lower())


def edits(reference, hypothesis):
    previous = list(range(len(hypothesis) + 1))
    for i, token in enumerate(reference, 1):
        current = [i]
        for j, other in enumerate(hypothesis, 1):
            current.append(min(previous[j] + 1, current[-1] + 1, previous[j - 1] + (token != other)))
        previous = current
    return previous[-1]


def corpus(path, verify, normalization="hearth"):
    clips = {}
    with path.open(encoding="utf-8-sig", newline="") as stream:
        rows = csv.DictReader(stream, delimiter="\t")
        if not {"id", "language", "duration_ms", "reference", "sha256"} <= set(rows.fieldnames or []):
            raise ValueError(f"{path}: unsupported manifest header")
        for row in rows:
            key = row["id"]
            if not key or key in clips or Path(key).name != key:
                raise ValueError(f"{path}:{rows.line_num}: invalid or duplicate clip ID {key!r}")
            duration = float(row["duration_ms"])
            if not math.isfinite(duration) or duration <= 0 or not re.fullmatch("[0-9a-fA-F]{64}", row["sha256"]):
                raise ValueError(f"{key}: invalid duration or SHA-256")
            if verify:
                wav = path.parent / "wavs" / (key + ".wav")
                if hashlib.sha256(wav.read_bytes()).hexdigest() != row["sha256"].lower():
                    raise ValueError(f"{key}: WAV hash mismatch")
                with wave.open(str(wav)) as source:
                    if (source.getnchannels(), source.getsampwidth(), source.getframerate()) != (1, 2, 16000):
                        raise ValueError(f"{key}: expected mono PCM16 at 16 kHz")
                    if abs(duration - source.getnframes() / 16) > 1:
                        raise ValueError(f"{key}: WAV duration mismatch")
            clips[key] = (duration, words(row["reference"], normalization))
    if not clips or not sum(len(ref) for _, ref in clips.values()):
        raise ValueError("No reference words to score")
    return clips


def observations(paths, clips):
    groups = defaultdict(lambda: defaultdict(dict))
    for path in paths:
        with path.open(encoding="utf-8-sig") as stream:
            for line_number, line in enumerate(stream, 1):
                if not line.strip():
                    continue
                where = f"{path}:{line_number}"
                row = json.loads(line)
                if not isinstance(row, dict) or row.get("error"):
                    raise ValueError(f"{where}: failed observation")
                for field in ("platform", "engine", "id", "text"):
                    if not isinstance(row.get(field), str) or (field != "text" and not row[field].strip()):
                        raise ValueError(f"{where}: missing or invalid {field}")
                key, run = row["id"], row.get("run")
                if key not in clips or type(run) is not int or run < 0:
                    raise ValueError(f"{where}: unknown clip {key!r} or invalid run {run!r}")
                for field in ("ms", "load_ms", "rss_kib"):
                    value = row.get(field)
                    if field != "ms" and value is None:
                        continue
                    if (type(value) not in (int, float) or not math.isfinite(value)
                            or value < 0 or (field == "ms" and value == 0 and run != 0)):
                        raise ValueError(f"{where}: invalid {field} for {key}")
                by_id = groups[row["platform"], row["engine"]][run]
                if key in by_id:
                    raise ValueError(f"{where}: duplicate {key} in run {run}")
                by_id[key] = row
    if not groups:
        raise ValueError("No measurements")
    return groups


def summarize(label, runs, clips, audio_ms, word_count, metric, normalization):
    platform, engine = label
    numbers = sorted(r for r in runs if r)
    if not numbers or numbers != list(range(1, len(numbers) + 1)):
        raise ValueError(f"{label}: expected consecutive measured runs starting at 1")
    for r in numbers:
        if missing := clips.keys() - runs[r].keys():
            raise ValueError(f"{label} run {r}: missing {sorted(missing)}")
    row_totals = [sum(row["ms"] for row in runs[r].values()) for r in numbers]
    clip_ms = {key: median(runs[r][key]["ms"] for r in numbers) for key in clips}
    total = sum(clip_ms.values())
    errors = [sum(edits(ref, words(runs[r][key]["text"], normalization))
                  for key, (_, ref) in clips.items()) for r in numbers]
    changes = [key for key in clips if len({runs[r][key]["text"] for r in numbers}) > 1]
    all_rows = [row for group in runs.values() for row in group.values()]
    memory = max((row.get("rss_kib") or 0 for row in all_rows), default=0)
    loads = [row["load_ms"] for row in all_rows if row.get("load_ms")]
    return dict(platform=platform, engine=engine, runs=len(numbers), warmup_clips=len(runs.get(0, {})),
                total_ms=total, median_round_ms=median(row_totals), round_ms=row_totals, clip_median_ms=clip_ms,
                realtime=audio_ms / total if metric != "release" else None,
                median_ms=median(clip_ms.values()), peak_rss_mib=memory / 1024 if memory else None,
                median_load_ms=median(loads) if loads else None, edits=errors[0], edits_by_run=errors,
                wer_percent=100 * errors[0] / word_count, wer_percent_by_run=[100 * e / word_count for e in errors],
                changed_ids=changes, stable_texts=not changes if len(numbers) > 1 else None)


def report(summary):
    print(f"{summary['clips']} clips, {summary['audio_ms']/1000:.3f} s, {summary['reference_words']} reference words.")
    print(f"Timing metric: {summary['metric']}. Run 0 excluded. Total sums per-clip medians. "
          f"WER uses run 1 with {summary['normalization']} normalization.")
    print("| Platform | Engine | Runs | Median clip ms | Total ms | Audio/time | Edits by run | WER | Changed clips | Peak RSS MiB |")
    print("|---|---|---:|---:|---:|---:|---|---:|---:|---:|")
    for row in summary["results"]:
        speed = f"{row['realtime']:.2f}×" if row["realtime"] else "—"
        rss = f"{row['peak_rss_mib']:.1f}" if row["peak_rss_mib"] else "—"
        changed = len(row["changed_ids"]) if row["runs"] > 1 else "—"
        fields = (row["platform"], row["engine"], row["runs"], f"{row['median_ms']:.2f}",
                  f"{row['total_ms']:.2f}", speed, ", ".join(map(str, row["edits_by_run"])),
                  f"{row['wer_percent']:.2f}%", changed, rss)
        print("| " + " | ".join(str(x).replace("|", r"\|").replace("\n", " ") for x in fields) + " |")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("observations", type=Path, nargs="+")
    parser.add_argument("--verify-wavs", action="store_true", help="Check sibling wavs/{id}.wav against the manifest")
    parser.add_argument("--metric", choices=["decode", "process", "release"], default="decode")
    parser.add_argument("--normalization", choices=["hearth", "hex-vocabulary", "hex-android"], default="hearth",
                        help="Word normalization from Hearth Bench (default) or either Hex scorer")
    parser.add_argument("--json", type=Path, help="Also write per-clip times and per-run accuracy to this file")
    args = parser.parse_args()
    try:
        clips = corpus(args.manifest, args.verify_wavs, args.normalization)
        audio_ms = sum(duration for duration, _ in clips.values())
        count = sum(len(ref) for _, ref in clips.values())
        groups = observations(args.observations, clips)
        results = [summarize(key, groups[key], clips, audio_ms, count, args.metric, args.normalization)
                   for key in sorted(groups)]
        summary = dict(metric=args.metric, normalization=args.normalization, clips=len(clips),
                       audio_ms=audio_ms, reference_words=count, results=results)
        if args.json:
            args.json.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        report(summary)
    except (OSError, TypeError, ValueError, wave.Error, EOFError) as exc:
        parser.error(str(exc))


if __name__ == "__main__":
    main()
