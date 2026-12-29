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

INJECTION_MODES = ("injected_pcm_historical", "controller_start_production")
STAGE_TYPES = ("source_event", "eligibility", "admission", "visible_preview", "settlement")
EXPLICIT_LANGUAGE_RE = re.compile(r"^[a-z]{2,3}(?:-[A-Z][a-z]{3})?$")
NON_EXPLICIT_LANGUAGES = frozenset({"", "auto", "model", "und", "mul", "zxx"})
HUMAN_MEANING_REVIEW_NOTE = (
    "Objective preview timing, prefix retention, and character overlap (chrF2) "
    "do not establish human-judged meaning accuracy, adequacy, or safety."
)


def is_explicit_language(code):
    return (
        isinstance(code, str)
        and code not in NON_EXPLICIT_LANGUAGES
        and bool(EXPLICIT_LANGUAGE_RE.fullmatch(code))
    )


def is_finite_number(value, *, positive=False, allow_zero=True):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        return False
    if positive:
        return value > 0
    if allow_zero:
        return value >= 0
    return True


def human_meaning_review(note=HUMAN_MEANING_REVIEW_NOTE):
    return {
        "status": "pending_human_review",
        "reviewed_items": 0,
        "note": note,
    }


def validate_injection_mode(mode, *, default="injected_pcm_historical"):
    if mode is None:
        return default
    if not isinstance(mode, str) or mode not in INJECTION_MODES:
        raise ValueError(f"Unknown injection_mode: {mode!r}")
    return mode


def pcm_batch_timing(data, rows, injection_mode, *, first_reuse):
    """Separate initial loads from clips that actually reused an open controller."""
    warm_batch = data.get("warm_steady_state", False)
    if not isinstance(warm_batch, bool):
        raise ValueError("Invalid warm_steady_state flag")
    if warm_batch and (injection_mode != "controller_start_production" or len(rows) <= first_reuse):
        raise ValueError("A warm batch needs a reusable production controller")
    cold, warm = [], []
    for index, row in enumerate(rows):
        reused = warm_batch and index >= first_reuse
        if row.get("warm_steady_state", False) is not reused:
            raise ValueError("Inconsistent warm_steady_state across clips")
        opened = row.get("cold_open_ms")
        if warm_batch and (not is_finite_number(opened) or (opened == 0) != reused):
            raise ValueError("Incorrect cold_open_ms for warm batch")
        (warm if reused else cold).append(row)

    def stats(group):
        lags = [row["first_target_ms"] - row["first_source_ms"] for row in group
                if row.get("first_target_ms") is not None and row.get("first_source_ms") is not None]
        return {"clips": len(group), "paired_clips": len(lags),
                "median_paired_lag_ms": round(median(lags), 1) if lags else None}

    return {"fresh_session": stats(cold), "reused_session": stats(warm)}


def validate_stage_events(stage_events, *, max_at_ms=None):
    """Validate granular replay stage events and aggregate queue/inference timings."""
    if not isinstance(stage_events, list):
        raise ValueError("stage_events must be a list")
    last_at = 0.0
    counts = {name: 0 for name in STAGE_TYPES}
    eligible_count = 0
    admitted_count = 0
    rejected_count = 0
    queue_waits = []
    inferences = []
    for event in stage_events:
        if not isinstance(event, dict):
            raise ValueError("Each stage event must be a JSON object")
        stage_name = event.get("stage")
        if stage_name not in STAGE_TYPES:
            raise ValueError(f"Unknown stage event: {stage_name!r}")
        counts[stage_name] += 1
        time_key = "settled_at_ms" if stage_name == "settlement" and "settled_at_ms" in event else "at_ms"
        at_ms = event.get(time_key)
        if not is_finite_number(at_ms, allow_zero=True) or at_ms < last_at:
            raise ValueError(f"Invalid or non-monotonic {stage_name} timestamp: {at_ms!r}")
        if max_at_ms is not None and at_ms > max_at_ms + 1.0:
            raise ValueError(f"Stage event {stage_name} timestamp {at_ms} exceeds elapsed_ms {max_at_ms}")
        last_at = float(at_ms)
        if "queue_wait_ms" in event and event["queue_wait_ms"] is not None:
            if not is_finite_number(event["queue_wait_ms"], allow_zero=True):
                raise ValueError(f"Invalid queue_wait_ms on {stage_name}: {event['queue_wait_ms']!r}")
            queue_waits.append(float(event["queue_wait_ms"]))
        if "inference_ms" in event and event["inference_ms"] is not None:
            if not is_finite_number(event["inference_ms"], allow_zero=True):
                raise ValueError(f"Invalid inference_ms on {stage_name}: {event['inference_ms']!r}")
            inferences.append(float(event["inference_ms"]))
        if stage_name == "source_event":
            text = event.get("text")
            if not isinstance(text, str) or not text.strip():
                raise ValueError("source_event requires non-blank text")
            if not is_finite_number(event.get("audio_ms"), allow_zero=True):
                raise ValueError("source_event requires finite non-negative audio_ms")
            if "final" in event:
                if not isinstance(event["final"], bool):
                    raise ValueError("source_event final flag must be bool")
            elif event.get("kind") not in ("draft", "final"):
                raise ValueError("source_event requires bool 'final' or kind in ('draft', 'final')")
        elif stage_name == "eligibility":
            if not isinstance(event.get("eligible"), bool):
                raise ValueError("eligibility stage requires bool 'eligible'")
            reason = event.get("reason")
            if not isinstance(reason, str) or not reason.strip():
                raise ValueError("eligibility stage requires non-blank 'reason'")
            if event["eligible"]:
                eligible_count += 1
        elif stage_name == "admission":
            if not isinstance(event.get("admitted"), bool):
                raise ValueError("admission stage requires bool 'admitted'")
            reason = event.get("reason")
            if not isinstance(reason, str) or not reason.strip():
                raise ValueError("admission stage requires non-blank 'reason'")
            if event["admitted"]:
                admitted_count += 1
            else:
                rejected_count += 1
        elif stage_name == "visible_preview":
            preview_text = event.get("preview_text")
            if not isinstance(preview_text, str) or not preview_text.strip():
                raise ValueError("visible_preview requires non-blank 'preview_text'")
        elif stage_name == "settlement":
            final_source = event.get("final_source")
            final_translation = event.get("final_translation")
            if not isinstance(final_source, str) or not final_source.strip():
                raise ValueError("settlement requires non-blank 'final_source'")
            if not isinstance(final_translation, str):
                raise ValueError("settlement requires string 'final_translation'")
            if "settled_at_ms" not in event or not is_finite_number(event["settled_at_ms"], allow_zero=True):
                raise ValueError("settlement requires finite non-negative 'settled_at_ms'")
    return {
        "count": len(stage_events),
        "stages": counts,
        "eligible_count": eligible_count,
        "admitted_count": admitted_count,
        "rejected_count": rejected_count,
        "queue_wait_ms_samples": queue_waits,
        "inference_ms_samples": inferences,
        "median_queue_wait_ms": round(median(queue_waits), 1) if queue_waits else None,
        "median_inference_ms": round(median(inferences), 1) if inferences else None,
    }


def missing_supported_finals(history, source_setting, target, supported_directions):
    """Return final utterances with an explicit supported (source, target) pair that lack translation."""
    if not isinstance(history, list):
        raise ValueError("history must be a list")
    seen_ids = set()
    missing = []
    directions = set(supported_directions)
    for line in history:
        if not isinstance(line, dict):
            raise ValueError("Each history line must be a JSON object")
        line_id = line.get("id")
        if line_id is None or isinstance(line_id, bool):
            raise ValueError("History line requires a valid id")
        if line_id in seen_ids:
            raise ValueError(f"Duplicate history line id: {line_id}")
        seen_ids.add(line_id)
        effective_source = source_setting if is_explicit_language(source_setting) else line.get("language")
        if (
            is_explicit_language(effective_source)
            and is_explicit_language(target)
            and effective_source != target
            and (effective_source, target) in directions
        ):
            translation = line.get("translation")
            if not isinstance(translation, str) or not translation.strip():
                missing.append({
                    "id": line_id,
                    "source": effective_source,
                    "target": target,
                })
    return missing


def check_missing_supported_finals(history, source_setting, target, supported_directions):
    missing = missing_supported_finals(history, source_setting, target, supported_directions)
    if missing:
        detail = ", ".join(f"id={item['id']} ({item['source']}->{item['target']})" for item in missing)
        raise ValueError(f"Missing translation for supported final utterance(s): {detail}")
    return []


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
    injection_modes = {validate_injection_mode(r.get("injection_mode")) for r in rows}
    if len(injection_modes) != 1:
        raise ValueError("Mixed injection_mode across clips")
    injection_mode = injection_modes.pop()
    model_names = {r["model"] for r in rows if "model" in r}
    if len(model_names) > 1:
        raise ValueError("Mixed model identity across clips")
    cold_opens = []
    warm_flags = []
    stage_queue_waits = []
    stage_inferences = []
    stage_event_count = 0
    for row in rows:
        if (row["engine"], row["run"], row["paced"], row["model_sha256"], row["drafts"]) != (
                mode, number, paced, DIGEST, mode == "auto"):
            raise ValueError("Mismatched replay settings")
        if ("live drafts" in row["execution"]) != row["drafts"]:
            raise ValueError("Unexpected native preview path")
        if not is_finite_number(row["inference_ms"], allow_zero=True):
            raise ValueError("Invalid inference_ms")
        if not is_finite_number(row["load_ms"], allow_zero=True):
            raise ValueError("Invalid load_ms")
        if not is_finite_number(row["elapsed_ms"], positive=True):
            raise ValueError("Invalid elapsed_ms")
        if "cold_open_ms" in row and row["cold_open_ms"] is not None:
            if not is_finite_number(row["cold_open_ms"], allow_zero=True):
                raise ValueError("Invalid cold_open_ms")
            if row["cold_open_ms"] > 0:
                cold_opens.append(float(row["cold_open_ms"]))
        if "warm_steady_state" in row:
            if not isinstance(row["warm_steady_state"], bool):
                raise ValueError("Invalid warm_steady_state flag")
            warm_flags.append(row["warm_steady_state"])
        if "stage_events" in row and row["stage_events"] is not None:
            stage_summary = validate_stage_events(row["stage_events"], max_at_ms=row["elapsed_ms"])
            stage_event_count += stage_summary["count"]
            stage_queue_waits.extend(stage_summary["queue_wait_ms_samples"])
            stage_inferences.extend(stage_summary["inference_ms_samples"])
        if "history" in row and row["history"] is not None:
            missing_supported_finals(row["history"], "en", "en", ())
        duration, reference = clips[row["id"]]
        events = row["events"]
        finals = [e for e in events if e["final"]]
        if not finals or row["text"].split() != " ".join(e["text"] for e in finals).split():
            raise ValueError("Missing final or draft leaked into transcript")
        last_time = 0
        committed = set()
        for event in events:
            t = event["at_ms"]
            if (not is_finite_number(t, allow_zero=True) or not last_time <= t <= row["elapsed_ms"] or
                    not is_finite_number(event["audio_ms"], positive=True) or event["audio_ms"] > duration or
                    not isinstance(event["text"], str) or not event["text"].strip() or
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
    median_open = round(median(r["load_ms"] for r in rows), 1)
    cold_open_ms = round(median(cold_opens), 1) if cold_opens else median_open
    warm_steady_state = any(warm_flags)
    total_inference = round(sum(r["inference_ms"] for r in rows), 1)
    objective_timing = {
        "injection_mode": injection_mode,
        "cold_open_ms": cold_open_ms,
        "warm_steady_state": warm_steady_state,
        "median_open_ms": median_open,
        "inference_ms": total_inference,
        "draft_first_clips": drafts,
    }
    result = dict(platform=platform, engine=mode, run=number, paced=paced, window_ms=window,
                  silence_ms=silence, clips=len(clips), draft_first_clips=drafts, errors=errors, words=words,
                  wer_percent=round(100 * errors / words, 2),
                  inference_ms=total_inference,
                  median_open_ms=median_open,
                  injection_mode=injection_mode,
                  cold_open_ms=cold_open_ms,
                  warm_steady_state=warm_steady_state)
    if paced:
        paced_metrics = dict(
            median_first_text_ms=round(median(first), 1),
            median_first_final_ms=round(median(first_final), 1),
            median_last_final_minus_clip_end_ms=round(median(last_lag), 1),
        )
        result.update(paced_metrics)
        objective_timing.update(paced_metrics)
    if drafts:
        draft_metrics = dict(initial_draft_words=draft_words, initial_prefix_words_kept=kept)
        result.update(draft_metrics)
        objective_timing.update(draft_metrics)
    if stage_event_count:
        objective_timing["stage_events"] = {
            "count": stage_event_count,
            "median_queue_wait_ms": round(median(stage_queue_waits), 1) if stage_queue_waits else None,
            "median_inference_ms": round(median(stage_inferences), 1) if stage_inferences else None,
        }
    result["objective_timing"] = objective_timing
    result["human_meaning_review"] = human_meaning_review()
    return result


def rescore(path):
    if hashlib.sha256(REFERENCES.read_bytes().replace(b"\r\n", b"\n")).hexdigest() != MANIFEST_SHA:
        raise ValueError("Reference manifest changed")
    clips = score.hex_score.corpus(REFERENCES, False)
    groups = {}
    with path.open(encoding="utf8") as file:
        for line in file:
            if not line.strip():
                continue
            row = json.loads(line)
            groups.setdefault((row["engine"], row["run"]), []).append(row)
    if not groups:
        raise ValueError("Empty observations")
    if len({(r["platform"], r["paced"], validate_injection_mode(r.get("injection_mode")))
            for rows in groups.values() for r in rows}) != 1:
        raise ValueError("Separate devices, injection modes and paced vs fast runs")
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
