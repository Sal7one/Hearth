"""Make a publishable speech comparison from Hearth Bench schema 1 exports, offline.

python bench/speech_report.py results.json [more.json ...] --csv settings.csv --markdown summary.md
Use exports from a single physical phone and the same revision of the bundled English suite.
Only known speech model and configuration IDs, numerical metrics and fixed labels are printed.
"""
import argparse
import csv
import json
import math
import re
import statistics
import sys
from dataclasses import asdict, dataclass, fields
from pathlib import Path

SUITE = Path(__file__).resolve().parents[1] / "app/src/main/assets/benchmark/benchmark-suite.json"
# Plan.kt reference settings. Do not guess from the order of rows or a faster thread count.
# One list keeps the chart and the report in sync. Distinct exports keep their own IDs.
SPEECH_MODELS = {
    "whisper-tiny-q5_1": ("Whisper Tiny", "baseline-t8"),
    "whisper-large-v3-turbo-q5_0": ("Whisper Large v3 Turbo", "baseline-t8"),
    "nemotron-3.5-asr-0.6b": ("Nemotron 3.5 ASR", "baseline"),
    "transcribepsy-250m-eu-sub-q8": ("TranscribePsy 250M", "baseline-t4"),
    "cohere-transcribe-2.0-nano": ("Cohere Transcribe 2 Nano", "baseline-t4"),
    "cohere-transcribe-2.0": ("Cohere Transcribe 2 · 2B", "baseline-t4"),
    "cohere-nano-nemotron-3-speakers": ("Cohere Nano + Nemotron 3", "baseline-t4"),
    "fun-asr-mlt-nano-2512": ("Fun-ASR MLT Nano", "baseline-t4"),
    "voxtral-mini-4b-realtime-2602": ("Voxtral Mini Realtime", "baseline-t4"),
    "owsm-v4-base-102m": ("OWSM v4 Base", "baseline-t4"),
    "audar-asr-v1-flash": ("Audar V1 Flash", "baseline-t4"),
    "cohere-transcribe-arabic-07-2026": ("Cohere Transcribe Arabic", "baseline-t4"),
    "phonon-2": ("Phonon 2", "baseline-t4"),
    "phonon-2.5": ("Phonon 2.5", "baseline-t4"),
    "moonshine-tiny-en-v2": ("Moonshine Tiny EN", "baseline-t4"),
    "moonshine-base-en-v2": ("Moonshine Base EN", "baseline-t4"),
    "omnilingual-ctc-300m-v2-int8": ("Omnilingual CTC 300M", "baseline-t4"),
    "qwen3-asr-0.6b": ("Qwen3-ASR 0.6B", "baseline-t4"),
    "vosk-small-en-us-0.15": ("Vosk Small EN", "baseline"),
    "whisper-small-q5_1": ("Whisper Small", "baseline-t8"),
    "parakeet-tdt-ctc-110m": ("Parakeet 110M GGUF", "baseline-t4"),
    "parakeet-unified-en-0.6b": ("Parakeet Unified EN", "baseline-t4"),
    "cohere-transcribe-2.0-nano-q8": ("Cohere Nano Q8 GGUF", "baseline-t4"),
    "tinyasr-en-es-it-pt": ("TinyASR EN/ES/IT/PT", "baseline-t4"),
    "tinyasr-en-ru-uk": ("TinyASR EN/RU/UK", "baseline-t4"),
    "tinyasr-en-fa": ("TinyASR EN/FA", "baseline-t4"),
    "tinyasr-en-km": ("TinyASR EN/KM", "baseline-t4"),
    "tinyasr-uz": ("TinyASR EN/UZ", "baseline-t4"),
    "tstt-parakeet-110m": ("tstt · Parakeet 110M", "baseline-t4"),
    "tstt-conformer-small": ("tstt · Conformer Small", "baseline-t4"),
    "tstt-cohere-nano-q8": ("tstt · Cohere Nano Q8", "baseline-t4"),
}
BASELINES = {model: config for model, (_, config) in SPEECH_MODELS.items()}
VARIANTS = {"baseline", "dotprod", "dotprod_repack", "i8mm", "i8mm_repack", "i8mm_q8", "vulkan", "opencl"}


def same_export(runs):
    """One backend and one set of files, or a wholly legacy result without either field."""
    if all("implementation" not in run and "sha256" not in run for run in runs):
        return True
    first = runs[0]
    engine, pins = first.get("implementation"), first.get("sha256")
    if not isinstance(engine, str) or not engine.strip() or not isinstance(pins, dict) or not pins:
        return False
    if any(not name or not isinstance(digest, str) or not re.fullmatch("[0-9a-f]{64}", digest)
           for name, digest in pins.items()):
        return False
    return all(run.get("implementation") == engine and run.get("sha256") == pins for run in runs)


def references():
    cases = json.loads(SUITE.read_text(encoding="utf-8"))["cases"]
    return [case["reference"] for case in cases if case["source"] == "en" and case.get("audio")]


def wer(references, texts):
    """Report.kt scores summed edit distance per clip, divided by total reference words."""
    errors = count = 0
    for reference, text in zip(references, texts, strict=True):
        a, b = (re.findall(r"(?:[^\W_]|')+", s.lower()) for s in (reference, text))
        count += len(a)
        previous = list(range(len(b) + 1))
        for i, word in enumerate(a, 1):
            current = [i]
            for j, other in enumerate(b, 1):
                current.append(min(previous[j] + 1, current[-1] + 1, previous[j-1] + (word != other)))
            previous = current
        errors += previous[-1]
    return errors / count


def failure(runs, clips):
    for run in runs:
        error = run.get("error")
        if error is not None:
            for keyword, label in (("no text", "missing output"), ("crash", "crash"), ("out of memory", "out of memory"),
                                   ("stopped after", "timeout"), ("ended early", "early exit")):
                if keyword in error.lower():
                    return label
            return "engine error"
        texts = run.get("texts", [])
        if not isinstance(texts, list) or len(texts) != clips or not all(isinstance(t, str) and t.strip() for t in texts):
            return "missing output"
        rounds = run.get("milliseconds")
        if not rounds or any(len(r) != clips or not all(type(t) in (int, float) and math.isfinite(t) and t > 0
                                                        for t in r) for r in rounds):
            return "invalid timing"
    return ""


@dataclass
class Row:
    model: str
    config: str
    hardware: str
    attempts: int
    clips: int
    status: str
    seconds: float | None = None
    speedup: float | None = None
    wer_pct: float | None = None
    exact: int | None = None
    stable: bool | None = None
    peak_mib: float | None = None
    recommended: bool = False
    first_pass_s: float | None = None
    second_pass_s: float | None = None
    max_thermal: int | None = None
    median_load_s: float | None = None
    second_wer_pct: float | None = None
    unchanged_on_repeat: int | None = None


def settings(model, runs, refs):
    if not same_export(runs):
        raise ValueError(f"Mixed or incomplete engine and model identities for {model}")
    groups = {}
    for run in runs:
        variant, threads = run["variant"], run["threads"]
        if variant not in VARIANTS or threads not in (None, 2, 3, 4, 6, 8):
            raise ValueError("Unknown speech configuration")
        config = variant + (f"-t{threads}" if threads is not None else "")
        if config != run["config"]:
            raise ValueError("Configuration does not match variant and thread count")
        groups.setdefault(config, []).append(run)

    rows = {}
    for config, group in groups.items():
        hardware = "GPU" if group[0]["variant"] in ("vulkan", "opencl") else "CPU"
        problem = failure(group, len(refs))
        row = rows[config] = Row(model, config, hardware, len(group), len(refs), problem or "ok")
        readings = [run[key] for run in group for key in ("thermalBefore", "thermalAfter") if key in run]
        if readings and all(isinstance(value, int) and 0 <= value <= 6 for value in readings):
            row.max_thermal = max(readings)
        if problem:
            continue
        totals = [sum(statistics.median(item) for item in zip(*run["milliseconds"], strict=True)) / 1000
                  for run in group]
        row.first_pass_s = totals[0]
        if len(totals) >= 2:
            row.second_pass_s = totals[1]
            row.second_wer_pct = 100 * wer(refs, group[1]["texts"])
            row.unchanged_on_repeat = sum(a == b for a, b in zip(group[0]["texts"], group[1]["texts"], strict=True))
        loads = [run.get("loadMs", 0) for run in group]
        if all(math.isfinite(ms) and ms > 0 for ms in loads):
            row.median_load_s = statistics.median(loads) / 1000
        rounds = [r for run in group for r in run["milliseconds"]]
        row.seconds = sum(statistics.median(item) for item in zip(*rounds, strict=True)) / 1000
        texts = group[0]["texts"]
        row.wer_pct = 100 * wer(refs, texts)
        row.stable = all(run.get("stable", True) is True and run["texts"] == texts for run in group)
        peak = max(run.get("peakMemoryKb", 0) for run in group)
        if peak > 0:
            row.peak_mib = peak / 1024

    base = rows.get(BASELINES[model])
    if base and base.seconds:
        passes = max(map(len, groups.values()))
        shape = [len(r["milliseconds"]) for r in groups[base.config]]
        for row in rows.values():
            if row.seconds is None:
                continue
            original, candidate = groups[base.config], groups[row.config]
            row.exact = sum(a == b for a, b in zip(original[0]["texts"], candidate[0]["texts"]))
            if base.stable and base.attempts == passes and passes >= 2 and shape == [len(r["milliseconds"]) for r in candidate]:
                row.speedup = base.seconds / row.seconds
        comparable = [row for row in rows.values() if row.speedup is not None]
        if len(comparable) > 1:
            eligible = [row for row in comparable if row.stable and row.wer_pct <= base.wer_pct]
            min(eligible, key=lambda row: (row.seconds, row != base)).recommended = True
    return list(rows.values())


def comparison(reports, refs):
    models = {}
    phone = None
    for report in reports:
        device = report["device"]
        if report.get("schema", 1) != 1 or device["emulator"] is not False:
            raise ValueError("Expected schema 1 from a physical phone")
        identity = tuple(device[k] for k in ("name", "chip", "android"))
        if phone is not None and phone != identity:
            raise ValueError("Device or Android version differs between reports")
        phone = identity
        for model, runs in report["models"].items():
            if model not in BASELINES or not runs:
                continue
            if model in models and models[model] != runs:
                raise ValueError(f"Conflicting results for {model}. Supply one test per model.")
            models[model] = runs
    if not models:
        raise ValueError("No supported speech measurements")
    return {model: settings(model, models[model], refs) for model in BASELINES if model in models}


def write_csv(results, stream):
    writer = csv.DictWriter(stream, fieldnames=[field.name for field in fields(Row)], lineterminator="\n")
    writer.writeheader()
    for rows in results.values():
        for row in rows:
            writer.writerow({k: round(v, 4) if isinstance(v, float) else v for k, v in asdict(row).items()})


def markdown(results):
    table = [
        "| Speech model | Standard | Recommended setting | Time | Speedup | WER | Exact texts | Peak MiB | Failed settings |",
        "| --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]
    for model, rows in results.items():
        base = next((row for row in rows if row.config == BASELINES[model]), None)
        standard = f"{base.seconds:.2f} s" if base and base.seconds else "—"
        pick = next((row for row in rows if row.recommended), None)
        values = ["—"] * 6
        if pick:
            values = [pick.config, f"{pick.seconds:.2f} s", f"{pick.speedup:.2f}×", f"{pick.wer_pct:.1f}%",
                      f"{pick.exact}/{pick.clips}", f"{pick.peak_mib:.0f}" if pick.peak_mib else "—"]
        elif base and base.seconds is not None:
            values = ["Baseline only", standard, "—", f"{base.wer_pct:.1f}%", "—",
                      f"{base.peak_mib:.0f}" if base.peak_mib else "—"]
        failed = sum(row.status != "ok" for row in rows)
        table.append("| " + " | ".join([model, standard, *values, str(failed)]) + " |")
    return "\n".join(table) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("reports", nargs="+", type=Path)
    parser.add_argument("--csv", type=Path, help="write all settings as CSV")
    parser.add_argument("--markdown", type=Path, help="write the summary table to a file instead of stdout")
    args = parser.parse_args()
    outputs = [p.resolve() for p in (args.csv, args.markdown) if p]
    if len(set(outputs)) != len(outputs) or any(p.resolve() in outputs for p in args.reports):
        parser.error("Output paths must be distinct from each other and from input reports.")
    try:
        results = comparison((json.loads(p.read_text(encoding="utf-8-sig")) for p in args.reports), references())
    except (KeyError, ValueError, TypeError, AttributeError, ArithmeticError) as exc:
        parser.error(f"Invalid report or reference suite ({exc})")
    if args.csv:
        with args.csv.open("w", encoding="utf-8", newline="") as stream:
            write_csv(results, stream)
    if args.markdown:
        args.markdown.write_text(markdown(results), encoding="utf-8", newline="\n")
    else:
        sys.stdout.reconfigure(encoding="utf-8")
        print(markdown(results), end="")


if __name__ == "__main__":
    main()
