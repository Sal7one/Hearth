"""Replay the seven English clips on an isolated Hearth FOSS Debug install.

Use --check-only to inspect files locally. A device run needs explicit --serial.
The script never installs apps, uses the microphone or changes speech settings.
"""
import argparse
import csv
import hashlib
import json
import math
import os
from pathlib import Path
import re
import secrets
import shlex
from statistics import median
import sys
import time

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "scripts/speech/i8mm"))
from android_smoke import CORPUS, MANIFEST_SHA, command, replay, score

PACKAGE = "com.sal7one.transiber.debug"
TEST = "com.sal7one.transiber.caption.OverlayParakeetReplayTest"
TARGET = "files/overlay-replay"
MODEL = "parakeet-tdt_ctc-110m-Q8_0.gguf"
DIGEST = "7dd44c74a331d788a4e5f8b16913b3feb29ced22cf5613aad0e0f6cd30516296"
MODES = ("eager", "responsive", "control", "auto", "patient", "standard")
OLD = dict(eager=(1200, 320), responsive=(2000, 400), standard=(4000, 600), patient=(12000, 600))
REFERENCES = ROOT / "docs/benchmarks/2026-12-29-android-speech/data/bench-en.tsv"


def inputs(model):
    if hashlib.sha256(CORPUS.read_bytes()).hexdigest() != MANIFEST_SHA:
        raise ValueError("Expected the seven original clips from scripts/speech/hex-compare/fixtures.py --hearth-only")
    clips = score.hex_score.corpus(CORPUS, True)
    with model.open("rb") as data:
        if model.stat().st_size != 135373280 or hashlib.file_digest(data, "sha256").hexdigest() != DIGEST:
            raise ValueError("Unexpected Parakeet 110M Q8 weights")
    files = [(CORPUS, "manifest.tsv", MANIFEST_SHA), (model, f"model/{MODEL}", DIGEST)]
    with CORPUS.open(encoding="utf8", newline="") as manifest:
        for row in csv.DictReader(manifest, delimiter="\t"):
            name = f"wavs/{row['id']}.wav"
            files.append((CORPUS.parent / name, name, row["sha256"]))
    return clips, files


def stage(device, files):
    def shell(cmd):
        return command(device, "shell", "-T", cmd)
    temp = shell("mktemp -d /data/local/tmp/hearth-overlay.XXXXXXXX")
    if not re.fullmatch(r"/data/local/tmp/hearth-overlay\.[A-Za-z0-9]{8}", temp):
        raise ValueError("Unexpected staging path")
    fixture = f"{temp}/fixture"
    try:
        for source, name, expected in files:
            command(device, "push", "-Z", str(source.resolve()), fixture)
            dest = f"{TARGET}/{name}"
            copy = (f"mkdir -p {dest.rsplit('/', 1)[0]} && cat > {dest}.part && "
                    f"test $(sha256sum {dest}.part | cut -d' ' -f1) = {expected} && mv {dest}.part {dest}")
            shell(f"cat {fixture} | run-as {PACKAGE} sh -c {shlex.quote(copy)}")
    finally:
        shell(f"rm -f {fixture} && rmdir {temp}")


def replay_mode(device, mode, number, paced):
    def shell(cmd):
        return command(device, "shell", "-T", cmd)
    for _ in range(30):
        start = replay.thermal(shell)
        if start["thermal"] < 2 and start["battery_C"] < 40:
            break
        time.sleep(10)
    else:
        raise RuntimeError("Phone did not cool down")
    print(mode, number, start, flush=True)
    token = secrets.token_hex(8)
    raw = command(device, "shell", "-T", "am", "instrument", "-w", "-r", "-e", "class", TEST,
                  "-e", "overlayTiming", mode, "-e", "paced", str(paced).lower(),
                  "-e", "token", token, "-e", "pass", str(number),
                  f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner", timeout=480)
    if ("OK (1 test)" not in raw or "INSTRUMENTATION_STATUS_CODE: 0" not in raw or
            "INSTRUMENTATION_STATUS_CODE: -" in raw):
        print(raw[-2000:])
        raise RuntimeError(f"{mode} instrumentation failed or skipped")
    stop = replay.thermal(shell)
    if stop["thermal"] >= 3:
        raise RuntimeError("Severe thermal status")
    result = json.loads(shell(f"run-as {PACKAGE} cat {TARGET}/result.json"))
    if result["token"] != token:
        raise ValueError("Stale test output")
    for row in result["rows"]:
        row.update(start=start, stop=stop)
    return result["rows"]


def summarize(clips, rows, mode, number, paced):
    if sorted(r["id"] for r in rows) != sorted(clips):
        raise ValueError("Incomplete or repeated clips")
    errors = words = drafts = draft_words = kept = 0
    first, first_final, last_lag = [], [], []
    settings = {(r["platform"], r["window_ms"], r["silence_ms"]) for r in rows}
    if len(settings) != 1:
        raise ValueError("Inconsistent settings")
    platform, window, silence = settings.pop()
    if mode in OLD and (window, silence) != OLD[mode]:
        raise ValueError("Unexpected preset timing")
    for row in rows:
        if (row["engine"], row["run"], row["paced"], row["model_sha256"], row["drafts"]) != (
                mode, number, paced, DIGEST, mode == "auto"):
            raise ValueError("Mismatched replay settings")
        if ("live drafts" in row["execution"]) != row["drafts"]:
            raise ValueError("Unexpected native preview path")
        duration, reference = clips[row["id"]]
        events = row["events"]
        finals = [e for e in events if e["final"]]
        if not finals or row["text"].split() != " ".join(e["text"] for e in finals).split():
            raise ValueError("Missing final or draft leaked into transcript")
        last_time = 0
        committed = set()
        for event in events:
            t = event["at_ms"]
            if (not math.isfinite(t) or not last_time <= t <= row["elapsed_ms"] or
                    not 0 < event["audio_ms"] <= duration or not event["text"].strip() or
                    (paced and t + 1 < event["audio_ms"]) or event["utterance"] in committed):
                raise ValueError("Invalid time, duplicate final or stale draft")
            if event["final"]:
                committed.add(event["utterance"])
            elif not row["drafts"]:
                raise ValueError("Unexpected preview")
            last_time = t
        # A first draft can be revised or retracted. Prefix retention is a
        # stability metric, independent of the reference-based final WER.
        initial = events[0]
        if not initial["final"]:
            drafts += 1
            prefix = score.hex_score.words(initial["text"])
            final = next((e for e in finals if e["utterance"] == initial["utterance"]), None)
            draft_words += len(prefix)
            for before, after in zip(prefix, score.hex_score.words(final["text"]) if final else ()):
                if before != after:
                    break
                kept += 1
        first.append(events[0]["at_ms"])
        first_final.append(finals[0]["at_ms"])
        last_lag.append(finals[-1]["at_ms"] - duration)
        errors += score.hex_score.edits(reference, score.hex_score.words(row["text"]))
        words += len(reference)
    if mode == "auto" and not drafts:
        raise ValueError("No early preview on any clip")
    result = dict(platform=platform, engine=mode, run=number, paced=paced, window_ms=window,
                  silence_ms=silence, clips=len(clips), draft_first_clips=drafts, errors=errors, words=words,
                  wer_percent=round(100 * errors / words, 2),
                  inference_ms=round(sum(r["inference_ms"] for r in rows), 1),
                  median_open_ms=round(median(r["load_ms"] for r in rows), 1))
    if paced:
        result.update(median_first_text_ms=round(median(first), 1), median_first_final_ms=round(median(first_final), 1),
                      median_last_final_minus_clip_end_ms=round(median(last_lag), 1))
    if drafts:
        result.update(initial_draft_words=draft_words, initial_prefix_words_kept=kept)
    return result


def rescore(path):
    if hashlib.sha256(REFERENCES.read_bytes().replace(b"\r\n", b"\n")).hexdigest() != MANIFEST_SHA:
        raise ValueError("Reference manifest changed")
    clips = score.hex_score.corpus(REFERENCES, False)
    groups = {}
    with path.open(encoding="utf8") as file:
        for line in file:
            row = json.loads(line)
            groups.setdefault((row["engine"], row["run"]), []).append(row)
    if not groups:
        raise ValueError("Empty observations")
    if len({(r["platform"], r["paced"]) for rows in groups.values() for r in rows}) != 1:
        raise ValueError("Separate devices and paced vs fast runs")
    for (mode, number), rows in groups.items():
        if mode not in MODES:
            raise ValueError("Unknown mode")
        result = summarize(clips, rows, mode, number, rows[0]["paced"])
        if mode == "auto" and ("control", number) in groups:
            control = {r["id"]: r for r in groups["control", number]}
            if any((r["window_ms"], r["silence_ms"]) != (result["window_ms"], result["silence_ms"])
                   for r in control.values()):
                raise ValueError("Different control and preview windows")
            result["changed_finals"] = [r["id"] for r in rows if r["text"] != control[r["id"]]["text"]]
        yield result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    parser.add_argument("--adb", default=str(Path(sdk) / "platform-tools/adb") if sdk else "adb")
    parser.add_argument("--serial")
    parser.add_argument("--model", type=Path, default=ROOT / "build/hex-match/models/hex" / MODEL)
    parser.add_argument("--out", type=Path, default=ROOT / "build/overlay-live")
    parser.add_argument("--modes", nargs="+", choices=MODES, default=MODES[:-1])
    parser.add_argument("--rounds", type=int, choices=range(1, 6), default=1)
    parser.add_argument("--fast", action="store_true", help="Unpaced functional check, no live latency metrics")
    parser.add_argument("--check-only", action="store_true")
    parser.add_argument("--skip-stage", action="store_true")
    parser.add_argument("--score", type=Path, help="Rescore one events.jsonl offline, without a phone or weights")
    args = parser.parse_args()
    if args.score:
        print(json.dumps(list(rescore(args.score)), indent=2, allow_nan=False))
        return
    if len(set(args.modes)) != len(args.modes):
        parser.error("Repeated timing mode")
    clips, files = inputs(args.model)
    print("Verified", len(files), "offline inputs", flush=True)
    if args.check_only:
        return
    if not args.serial:
        parser.error("--serial is required")
    args.out.mkdir(parents=True, exist_ok=False)
    device = [args.adb, "-s", args.serial]
    if not args.skip_stage:
        stage(device, files)
    results = []
    for number in range(1, args.rounds + 1):
        for mode in args.modes if number % 2 else reversed(args.modes):
            rows = replay_mode(device, mode, number, not args.fast)
            with (args.out / "events.jsonl").open("a", encoding="utf8") as out:
                for row in rows:
                    out.write(json.dumps(row, ensure_ascii=False, allow_nan=False) + "\n")
            result = summarize(clips, rows, mode, number, not args.fast)
            results.append(result)
            print(result, flush=True)
            (args.out / "summary.json").write_text(json.dumps(results, indent=2, allow_nan=False) + "\n", encoding="utf8")


if __name__ == "__main__":
    main()
