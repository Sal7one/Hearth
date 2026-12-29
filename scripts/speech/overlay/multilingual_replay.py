"""Replay matched FLEURS 1746 with Nemotron and local CT2 translation on an isolated FOSS Debug phone.

Build the five pilot folders as described in scripts/speech/alternatives/corpus/README.md.
Install a disposable pair of Debug APKs following scripts/speech/overlay/README.md.
Run with --serial SERIAL --nemo NEMOTRON.gguf --ct2 CT2_DIRECTORY --modes auto fixed
--out build/overlay-languages. Use --check-only for local input verification.
Use --score FILE to validate and summarize a saved multilingual JSON offline.

Timed rows can run cold per clip (historical) or warm steady-state across matching configs.
Auto also records a single unpaced speech-only session across all five languages, separated
by 1.5 s of silence. Missing translations on supported explicit (source, target) finals are
reported as explicit failures.
"""
import argparse
import hashlib
import json
from pathlib import Path
import secrets
from statistics import median
import time

from android_replay import (
    INJECTION_MODES,
    PACKAGE,
    ROOT,
    TARGET,
    check_missing_supported_finals,
    command,
    human_meaning_review,
    is_finite_number,
    pcm_batch_timing,
    replay,
    stage,
    validate_injection_mode,
    validate_stage_events,
)
from android_smoke import MODELS
from translation_replay import CT2_MODELS, MODEL, inputs as ct2_inputs


SUITE = "com.sal7one.transiber.caption.OverlayMultilingualReplayTest"
CLIPS = {
    "en": "925173d87c5e487be983a9fd9cbd78236a69d00c415a98d5eb2c68fd41b80fbb",
    "ru": "4b873a4e86121e27af502f33a3d31215ac4bf8207688788c63f8e218b61a249e",
    "ar": "629fa4fb61fec3096467c3caaf0cb22a1ecc9a0801da2f3864de762e262f0bd7",
    "es": "67d0fa6a3600890f06cb0769bd710f7ab2f0b15ccc15494de140a1294805e378",
    "zh": "6de6d3d2a93710769755bd9c4a29f34ee950eb7a1d25bc16d86d53ea71915436",
}
PILOT_MODELS = tuple(model for model, spec in CT2_MODELS.items()
                     if all((lang, "es" if lang == "en" else "en") in spec["directions"] for lang in CLIPS))


def inputs(args):
    name, size, digest = MODELS["nemo"]
    with args.nemo.open("rb") as stream:
        if args.nemo.stat().st_size != size or hashlib.file_digest(stream, "sha256").hexdigest() != digest:
            raise ValueError("Unexpected Nemotron weights")
    yield args.nemo, f"nemotron/{name}", digest
    for lang, expected in CLIPS.items():
        name = f"fleurs-{lang}-1746.wav"
        path = args.pilot / lang / "wavs" / name
        if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
            raise ValueError(f"Unexpected pilot clip {lang}")
        yield path, f"pilot/{name}", expected
    if not args.skip_ct2:
        model_id = getattr(args, "model", MODEL)
        ct2_dir = args.ct2 or (ROOT / "build/quest-models" / model_id)
        yield from ct2_inputs(ct2_dir, model_id)


def _validate_events(events):
    if not isinstance(events, list):
        raise ValueError("events must be a list")
    last_time = 0.0
    for event in events:
        if not isinstance(event, dict):
            raise ValueError("Each event must be a JSON object")
        t = event.get("at_ms")
        if not is_finite_number(t, allow_zero=True) or t < last_time:
            raise ValueError(f"Invalid or non-monotonic event timestamp: {t!r}")
        last_time = float(t)


def validate_multilingual_report(data, *, expected_mode=None, expected_translator=None,
                                 fail_on_missing_supported_finals=True):
    """Validate and summarize an offline multilingual replay payload."""
    if not isinstance(data, dict):
        raise ValueError("Multilingual replay report must be a JSON object")
    mode = data.get("mode")
    if mode not in ("auto", "fixed"):
        raise ValueError(f"Invalid multilingual replay mode: {mode!r}")
    if expected_mode is not None and mode != expected_mode:
        raise ValueError(f"Mismatched multilingual mode: expected {expected_mode}, got {mode}")
    if data.get("model_sha256") != MODELS["nemo"][2]:
        raise ValueError("Unexpected Nemotron model SHA-256")
    translator = data.get("translator")
    if translator not in PILOT_MODELS:
        raise ValueError(f"Unexpected translator model: {translator!r}")
    if expected_translator is not None and translator != expected_translator:
        raise ValueError(f"Mismatched translator model: expected {expected_translator}, got {translator}")
    spec = CT2_MODELS[translator]
    if data.get("translator_sha256") != spec["model_sha256"]:
        raise ValueError("Unexpected translator SHA-256")
    injection_mode = validate_injection_mode(data.get("injection_mode"))
    top_cold_open = data.get("cold_open_ms")
    if top_cold_open is not None and not is_finite_number(top_cold_open, allow_zero=True):
        raise ValueError("Invalid top-level cold_open_ms")
    top_warm = data.get("warm_steady_state")
    if top_warm is not None and not isinstance(top_warm, bool):
        raise ValueError("Invalid top-level warm_steady_state")
    rows = data.get("rows")
    if not isinstance(rows, list) or [row.get("expected") for row in rows] != list(CLIPS):
        raise ValueError("Stale, missing, duplicate or misordered multilingual rows")

    per_language = []
    first_sources = []
    first_targets = []
    paired_lags = []
    row_cold_opens = []
    stage_queue_waits = []
    stage_inferences = []
    stage_event_count = 0

    for row in rows:
        if "model_sha256" in row and row["model_sha256"] != MODELS["nemo"][2]:
            raise ValueError("Mixed Nemotron SHA-256 across multilingual rows")
        if "translator" in row and row["translator"] != translator:
            raise ValueError("Mixed translator identity across multilingual rows")
        if "translator_sha256" in row and row["translator_sha256"] != spec["model_sha256"]:
            raise ValueError("Mixed translator SHA-256 across multilingual rows")
        if "injection_mode" in row and validate_injection_mode(row["injection_mode"]) != injection_mode:
            raise ValueError("Mixed injection_mode across multilingual rows")
        lang = row["expected"]
        expected_source = "auto" if mode == "auto" else lang
        expected_target = "es" if lang == "en" else "en"
        if (row.get("source_setting") != expected_source
                or row.get("target") != expected_target
                or row.get("id") != f"fleurs-{lang}-1746"):
            raise ValueError(f"Incorrect source, target or clip ID for {lang}")
        if not is_finite_number(row.get("audio_ms"), positive=True):
            raise ValueError(f"Invalid audio_ms on {lang}")
        if not is_finite_number(row.get("last_input_ms"), positive=True):
            raise ValueError(f"Invalid last_input_ms on {lang}")
        fs = row.get("first_source_ms")
        ft = row.get("first_target_ms")
        if fs is not None and not is_finite_number(fs, allow_zero=True):
            raise ValueError(f"Invalid first_source_ms on {lang}")
        if ft is not None and not is_finite_number(ft, allow_zero=True):
            raise ValueError(f"Invalid first_target_ms on {lang}")
        if fs is not None and ft is not None and ft < fs - 1.0:
            raise ValueError(f"Target arrived before source on {lang}: {ft} < {fs}")
        if not is_finite_number(row.get("final_source_ms"), allow_zero=True):
            raise ValueError(f"Invalid final_source_ms on {lang}")
        if not is_finite_number(row.get("final_target_ms"), allow_zero=True):
            raise ValueError(f"Invalid final_target_ms on {lang}")
        if "cold_open_ms" in row and row["cold_open_ms"] is not None:
            if not is_finite_number(row["cold_open_ms"], allow_zero=True):
                raise ValueError(f"Invalid cold_open_ms on {lang}")
            if row["cold_open_ms"] > 0:
                row_cold_opens.append(float(row["cold_open_ms"]))
        _validate_events(row.get("events"))
        stage_summary = None
        if "stage_events" in row and row["stage_events"] is not None:
            stage_summary = validate_stage_events(row["stage_events"])
            stage_event_count += stage_summary["count"]
            stage_queue_waits.extend(stage_summary["queue_wait_ms_samples"])
            stage_inferences.extend(stage_summary["inference_ms_samples"])
        history = row.get("history")
        if not isinstance(history, list) or not history:
            raise ValueError(f"Missing history on {lang}")
        ids = [line.get("id") for line in history]
        if any(i is None or isinstance(i, bool) for i in ids) or len(ids) != len(set(ids)):
            raise ValueError(f"Duplicate or invalid history line id on {lang}")
        if fail_on_missing_supported_finals:
            check_missing_supported_finals(history, expected_source, expected_target, spec["directions"])
        source_status = [line.get("language") for line in history]
        language_match = bool(ids) and all(code == lang for code in source_status)
        translated_all = bool(ids) and all(
            isinstance(line.get("translation"), str) and line["translation"].strip()
            for line in history
        )
        row["source_status"] = source_status
        row["language_match"] = language_match
        row["translated_all"] = translated_all
        if fs is not None:
            first_sources.append(float(fs))
        if ft is not None:
            first_targets.append(float(ft))
        paired_lag = round(float(ft) - float(fs), 1) if (fs is not None and ft is not None) else None
        if paired_lag is not None:
            paired_lags.append(paired_lag)
        per_language.append({
            "language": lang,
            "source_setting": expected_source,
            "target": expected_target,
            "first_source_ms": round(float(fs), 1) if fs is not None else None,
            "first_target_ms": round(float(ft), 1) if ft is not None else None,
            "paired_lag_ms": paired_lag,
            "final_source_ms": round(float(row["final_source_ms"]), 1),
            "final_target_ms": round(float(row["final_target_ms"]), 1),
            "source_status": source_status,
            "language_match": language_match,
            "translated_all": translated_all,
            "stage_events": stage_summary,
        })

    if mode == "auto" and "continuous_asr" in data:
        probe = data["continuous_asr"]
        if not isinstance(probe, dict) or [item.get("expected") for item in probe.get("clips", [])] != list(CLIPS):
            raise ValueError("Missing language transition in continuous_asr")
        last_audio = 0.0
        for event in probe.get("events", []):
            end_ms = event.get("audio_end_ms")
            if not is_finite_number(end_ms, allow_zero=True) or end_ms < last_audio:
                raise ValueError(f"Invalid or non-monotonic continuous_asr audio_end_ms: {end_ms!r}")
            last_audio = float(end_ms)

    cold_open_ms = (
        round(float(top_cold_open), 1)
        if top_cold_open is not None
        else (round(median(row_cold_opens), 1) if row_cold_opens else None)
    )
    warm_steady_state = data.get("warm_steady_state", False)
    objective_timing = {
        "injection_mode": injection_mode,
        "cold_open_ms": cold_open_ms,
        "warm_steady_state": warm_steady_state,
        "by_session": pcm_batch_timing(data, rows, injection_mode,
                                       first_reuse=2 if mode == "auto" else len(rows)),
        "median_first_source_ms": round(median(first_sources), 1) if first_sources else None,
        "median_first_target_ms": round(median(first_targets), 1) if first_targets else None,
        "median_paired_lag_ms": round(median(paired_lags), 1) if paired_lags else None,
        "per_language": per_language,
    }
    if stage_event_count:
        objective_timing["stage_events"] = {
            "count": stage_event_count,
            "median_queue_wait_ms": round(median(stage_queue_waits), 1) if stage_queue_waits else None,
            "median_inference_ms": round(median(stage_inferences), 1) if stage_inferences else None,
        }
    return {
        "kind": "multilingual",
        "mode": mode,
        "model_sha256": MODELS["nemo"][2],
        "translator": translator,
        "translator_sha256": spec["model_sha256"],
        "injection_mode": injection_mode,
        "cold_open_ms": cold_open_ms,
        "warm_steady_state": warm_steady_state,
        "objective_timing": objective_timing,
        "human_meaning_review": human_meaning_review(),
    }


def run(device, mode, *, model=MODEL, injection_mode="injected_pcm_historical", warm_steady_state=False):
    if model not in PILOT_MODELS:
        raise ValueError(f"Unknown CT2 model: {model!r}")
    injection_mode = validate_injection_mode(injection_mode)
    def shell(cmd):
        return command(device, "shell", "-T", cmd)
    for _ in range(30):
        start = replay.thermal(shell)
        if start["thermal"] < 2 and start["battery_C"] < 40:
            break
        time.sleep(10)
    else:
        raise RuntimeError("Phone did not cool down")
    print("Five languages", mode, model, injection_mode, start, flush=True)
    token = secrets.token_hex(8)
    raw = command(device, "shell", "-T", "am", "instrument", "-w", "-r", "-e", "class", SUITE,
                  "-e", "overlayLanguages", mode, "-e", "token", token,
                  "-e", "translatorModel", model, "-e", "injectionMode", injection_mode,
                  "-e", "warmSteadyState", str(bool(warm_steady_state)).lower(),
                  f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner", timeout=480)
    if ("OK (1 test)" not in raw or "INSTRUMENTATION_STATUS_CODE: 0" not in raw or
            "INSTRUMENTATION_STATUS_CODE: -" in raw):
        print(raw[-2600:])
        raise RuntimeError("Multilingual replay failed or was skipped")
    stop = replay.thermal(shell)
    if stop["thermal"] >= 3:
        raise RuntimeError("Severe thermal status")
    data = json.loads(shell(f"run-as {PACKAGE} cat {TARGET}/multilingual.json"))
    if data.pop("token") != token:
        raise ValueError("Stale or incomplete replay")
    summary = validate_multilingual_report(data, expected_mode=mode, expected_translator=model)
    if summary["injection_mode"] != injection_mode or summary["warm_steady_state"] != warm_steady_state:
        raise ValueError("Requested replay settings did not take effect")
    for row in data["rows"]:
        print(row["expected"], "history languages", row["source_status"], "first CC / translation ms",
              row["first_source_ms"], row["first_target_ms"], "all translated", row["translated_all"], flush=True)
    if mode == "auto" and "continuous_asr" in data:
        print("Continuous native finals", [e["language"] for e in data["continuous_asr"]["events"] if e["final"]])
    data.update(start=start, stop=stop, evaluation=summary)
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--nemo", type=Path, default=ROOT / "build/release-desktop-1.1.0/nemotron.gguf")
    parser.add_argument("--model", choices=PILOT_MODELS, default=MODEL)
    parser.add_argument("--ct2", type=Path)
    parser.add_argument("--pilot", type=Path, default=ROOT / "build/alternatives/corpus/pilot")
    parser.add_argument("--out", type=Path)
    parser.add_argument("--skip-ct2", action="store_true", help="Reuse translator staged by translation_replay.py")
    parser.add_argument("--skip-stage", action="store_true", help="Reuse all previously staged fixtures")
    parser.add_argument("--check-only", action="store_true")
    parser.add_argument("--modes", nargs="+", choices=("auto", "fixed"), default=["auto"])
    parser.add_argument("--injection-mode", choices=INJECTION_MODES, default="injected_pcm_historical")
    parser.add_argument("--warm-steady-state", action="store_true",
                        help="Keep sessions warm across clips sharing source/target settings")
    parser.add_argument("--score", type=Path, help="Validate and summarize a saved multilingual JSON offline")
    args = parser.parse_args()
    if args.score:
        data = json.loads(args.score.read_text(encoding="utf8"))
        summary = validate_multilingual_report(data)
        print(json.dumps(summary, indent=2, ensure_ascii=False, allow_nan=False))
        return
    if args.warm_steady_state and (args.modes != ["auto"] or args.injection_mode != "controller_start_production"):
        parser.error("--warm-steady-state requires --modes auto --injection-mode controller_start_production")
    if args.check_only:
        print("Verified", len(list(inputs(args))), "inputs")
        return
    if not args.serial or not args.out or len(args.modes) != len(set(args.modes)):
        parser.error("Choose --serial, a new --out folder and distinct modes")
    device = [args.adb, "-s", args.serial]
    args.out.mkdir(exist_ok=False, parents=True)
    if not args.skip_stage:
        stage(device, list(inputs(args)))
    for mode in args.modes:
        data = run(device, mode, model=args.model, injection_mode=args.injection_mode,
                   warm_steady_state=args.warm_steady_state)
        (args.out / f"{mode}.json").write_text(json.dumps(data, indent=2, ensure_ascii=False,
                                                        allow_nan=False) + "\n", encoding="utf8")


if __name__ == "__main__":
    main()
