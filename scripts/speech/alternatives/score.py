#!/usr/bin/env python3
"""Score paired Android speech runs, one device and language at a time.

python score.py manifest.tsv hearth.jsonl other.jsonl --baseline hearth --verify-wavs --json results.json

Use the hex-compare TSV (id, language, duration_ms, reference, sha256) and JSONL
(platform, engine, run, id, ms, text, optional load_ms and rss_kib). Name the
device in platform. Give each configuration a unique engine. Run 0 is a warm-up.
Number each complete measured pass 1..N. Supply --runs N to require a planned count.

For matched timing, also record model_sha256 (weights or a pinned file manifest)
and protocol (one string identifying the decoder head, language hint, chunking,
threads, compute path, timing boundaries and text settings). Omit either if
unknown. Different exports and unmatched settings get system scores only.
Only compare ms for the same work. Warm decoding time excludes model loading
and cannot establish live subtitle latency.
"""
import argparse
import csv
import importlib.util
import json
from pathlib import Path
import re
from statistics import median
import unicodedata
import wave


# Reuse the checked WAV reader, observation validation, edit distance and
# Hearth Bench word normalization. The sibling directory has a hyphen.
_spec = importlib.util.spec_from_file_location(
    "hearth_hex_score", Path(__file__).resolve().parents[1] / "hex-compare" / "score.py")
hex_score = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(hex_score)


def languages(path, verify):
    clips = hex_score.corpus(path, verify)
    groups = {}
    with path.open(encoding="utf-8-sig", newline="") as stream:
        for row in csv.DictReader(stream, delimiter="\t"):
            language = (row["language"] or "").lower().replace("_", "-")
            if not re.fullmatch(r"[a-z]{2,3}(?:-[a-z0-9]{1,8})*", language):
                raise ValueError(f"{row['id']}: missing or invalid language")
            groups.setdefault(language, {})[row["id"]] = clips[row["id"]]
    return clips, groups


def settings(row):
    if row.get("failed") or row.get("status") not in (None, "ok", "success"):
        raise ValueError(f"{row['engine']} {row['id']}: failed observation")
    if row.get("fallback"):
        raise ValueError(f"{row['engine']}: label fallback runs with their actual backend and score separately")
    digest = row.get("model_sha256")
    if digest is not None and not (isinstance(digest, str) and re.fullmatch("[a-fA-F0-9]{64}", digest)):
        raise ValueError(f"{row['engine']}: invalid model_sha256")
    protocol = row.get("protocol")
    if protocol is not None and not (isinstance(protocol, str) and protocol.strip()):
        raise ValueError(f"{row['engine']}: invalid protocol")
    return digest.lower() if digest else None, protocol


def summarize(platform, engine, runs, language, clips):
    # Hex's scorer calculates per-clip medians and pools edits per pass.
    # For Mandarin, split normalized words into characters on both sides.
    cer = language.split("-")[0] in {"zh", "cmn"}
    def characters(words):
        return [c for c in unicodedata.normalize("NFC", "".join(words)) if c.isalnum()]

    data, identities = {}, set()
    for run, observations in runs.items():
        data[run] = {}
        for key, row in observations.items():
            if key not in clips:
                continue
            identity = settings(row)
            if run:
                identities.add(identity)
            if "language" in row and str(row["language"]).lower().replace("_", "-") != language:
                raise ValueError(f"{engine} {key}: language differs from manifest")
            if cer:
                row = dict(row, text=" ".join(characters(hex_score.words(row["text"]))))
            data[run][key] = row
    if len(identities) != 1:
        raise ValueError(f"{engine} {language}: model or protocol changed within a configuration")
    digest, protocol = identities.pop()
    if cer:
        clips = {key: (ms, characters(ref)) for key, (ms, ref) in clips.items()}
    units = sum(len(ref) for _, ref in clips.values())
    if not units:
        raise ValueError(f"{language}: no reference units to score")
    audio = sum(ms for ms, _ in clips.values())
    result = hex_score.summarize((platform, engine), data, clips, audio, units, "decode", "hearth")
    if cer and result["runs"] > 1:
        # Punctuation changes still count as changed output, even when CER is unchanged.
        changed = [key for key in clips if len({runs[r][key]["text"] for r in runs if r}) > 1]
        result.update(changed_ids=changed, stable_texts=not changed)
    result.update(language=language, clips=len(clips), audio_ms=audio,
                  model_sha256=digest, protocol=protocol, reference_units=units,
                  error_metric="CER" if cer else "WER",
                  error_percent_by_run=result.pop("wer_percent_by_run"),
                  error_percent=result.pop("wer_percent"))
    return result


def comparison(baseline, other):
    if not baseline["model_sha256"] or baseline["model_sha256"] != other["model_sha256"]:
        return "system only (weights)", None
    if not baseline["protocol"] or baseline["protocol"] != other["protocol"]:
        return "system only (protocol)", None
    if baseline["runs"] < 2:
        return "matched, one pass", None
    if not baseline["stable_texts"] or not other["stable_texts"]:
        return "matched, unstable text", None
    if other["edits"] > baseline["edits"]:
        return "matched, more errors", None
    if other["total_ms"] >= baseline["total_ms"] or any(
            b >= a for a, b in zip(baseline["round_ms"], other["round_ms"])):
        return "matched, no consistent gain", None
    return "matched", baseline["total_ms"] / other["total_ms"]


def score(manifest, observations, baseline, verify=False, expected_runs=None):
    clips, by_language = languages(manifest, verify)
    data = hex_score.observations(observations, clips)
    results = []
    for platform in sorted({key[0] for key in data}):
        engines = sorted(engine for device, engine in data if device == platform)
        if baseline not in engines or len(engines) < 2:
            raise ValueError(f"{platform}: need baseline {baseline!r} and a candidate on the same device")
        count = sum(run > 0 for run in data[platform, baseline])
        if not count or (expected_runs is not None and count != expected_runs):
            raise ValueError(f"{platform}: unexpected number of measured passes ({count})")
        numbers = list(range(1, count + 1))
        for engine in engines:
            runs = data[platform, engine]
            if sorted(run for run in runs if run) != numbers:
                raise ValueError(f"{platform} {engine}: expected paired passes 1..{count}")
            for run in numbers:
                if missing := clips.keys() - runs[run].keys():
                    raise ValueError(f"{platform} {engine} run {run}: missing {sorted(missing)}")
        for language, subset in sorted(by_language.items()):
            reference = summarize(platform, baseline, data[platform, baseline], language, subset)
            results.append(dict(reference, comparison="baseline", speedup=None))
            for engine in engines:
                if engine != baseline:
                    candidate = summarize(platform, engine, data[platform, engine], language, subset)
                    reason, gain = comparison(reference, candidate)
                    results.append(dict(candidate, comparison=reason, speedup=gain))
    return dict(baseline=baseline, results=results)


def report(summary):
    print("Warm decode sums per-clip medians. Run 0 excluded. Accuracy uses pass 1. "
          "Speedup requires repeated gains with matched weights and protocol, stable text and no error increase.")
    print("| Device | Language | Engine | Runs | Decode ms | Peak MiB | Edits by pass | Error | Comparison | Speedup |")
    print("|---|---|---|---:|---:|---:|---|---|---|---:|")
    for row in summary["results"]:
        fields = (row["platform"], row["language"], row["engine"], row["runs"], f"{row['total_ms']:.1f}",
                  f"{row['peak_rss_mib']:.1f}" if row["peak_rss_mib"] else "-",
                  ", ".join(map(str, row["edits_by_run"])), f"{row['error_metric']} {row['error_percent']:.2f}%",
                  row["comparison"], f"{row['speedup']:.3f}x" if row["speedup"] else "-")
        print("| " + " | ".join(str(v).replace("|", r"\|").replace("\n", " ") for v in fields) + " |")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("observations", type=Path, nargs="+")
    parser.add_argument("--baseline", required=True)
    parser.add_argument("--runs", type=int)
    parser.add_argument("--verify-wavs", action="store_true")
    parser.add_argument("--json", type=Path)
    args = parser.parse_args()
    try:
        summary = score(args.manifest, args.observations, args.baseline, args.verify_wavs, args.runs)
        if args.json:
            args.json.write_text(json.dumps(summary, ensure_ascii=False, indent=2, allow_nan=False) + "\n",
                                 encoding="utf-8")
        report(summary)
    except (OSError, ValueError, TypeError, wave.Error, EOFError) as exc:
        parser.error(str(exc))


if __name__ == "__main__":
    main()
