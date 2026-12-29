"""Exercise the FOSS Debug overlay with pinned local CT2 translators and English speech inputs."""
import argparse
import csv
import hashlib
from itertools import permutations
import json
from pathlib import Path
import secrets
from statistics import median
import time

from android_replay import (
    DIGEST,
    INJECTION_MODES,
    PACKAGE,
    REFERENCES,
    ROOT,
    TARGET,
    check_missing_supported_finals,
    command,
    human_meaning_review,
    is_explicit_language,
    is_finite_number,
    pcm_batch_timing,
    replay,
    stage,
    validate_injection_mode,
    validate_stage_events,
)


MODEL = "ct2-small100-int8"
MATRIX_LANGUAGES = ("en", "es", "ru", "ar", "zh")
FILES = {
    "config.json": "72901fbd8abd89fb5cf4a388f26fc681f5c4c58a1e1a88b30b879f107270e7ee",
    "model.bin": "24e8b51720b7267cfd8faacedce50128bf11c4327f039632a494deb5e1c421f6",
    "sentencepiece.bpe.model": "d8f7c76ed2a5e0822be39f0a4f95a55eb19c78f4593ce609e2edbc2aea4d380a",
    "shared_vocabulary.json": "18916ac68f9ac8fbd5250ca603dcb3861aac8672924d93a8dadc82eb3147f941",
}
SUITE = "com.sal7one.transiber.caption.OverlayTranslationReplayTest"

# Pinned CTranslate2 catalog entries mirrored from Ct2Catalog.kt and verified research pins.
CT2_MODELS = {
    "ct2-small100-int8": {
        "kind": "ct2",
        "model_sha256": FILES["model.bin"],
        "directions": tuple(permutations(MATRIX_LANGUAGES, 2)),
        "files": {
            "config.json": (233, FILES["config.json"]),
            "model.bin": (338727246, FILES["model.bin"]),
            "sentencepiece.bpe.model": (2423393, FILES["sentencepiece.bpe.model"]),
            "shared_vocabulary.json": (2924622, FILES["shared_vocabulary.json"]),
        },
    },
    "ct2-quickmt-en-ar": {
        "kind": "ct2",
        "model_sha256": "2b053bf9e989a3685f902eafac1d8128f8fcf833b90fdd142254f08bd73ca5af",
        "directions": (("en", "ar"),),
        "files": {
            "model.bin": (360843109, "2b053bf9e989a3685f902eafac1d8128f8fcf833b90fdd142254f08bd73ca5af"),
            "config.json": (223, "66edc5d58ceb812a41b4b784497001f815c35400884f40984b19de29e1bc3d69"),
            "source_vocabulary.json": (339573, "59b2accfaba2b0a8171deed0cce56afdf41d5d724da68c63057b2035c512cbbe"),
            "target_vocabulary.json": (731023, "5437c4de92543211144f9319f234bf2bcacda2ea454c3b26453da97d4d76e833"),
            "src.spm.model": (589684, "acf054421b5ed52bd6aee14564fb8595b9a6b492df669e971d43fba9edb33c16"),
            "tgt.spm.model": (642429, "c7b8bf117088a901628696f60ddd15e047057ccbdcf9b0996ca19e2779a234c7"),
        },
    },
    "ct2-quickmt-ar-en": {
        "kind": "ct2",
        "model_sha256": "2c4e6f5d86de0d9d6c23c54768d7ab6bd20fb7a36099c987368d6a9f45c32da1",
        "directions": (("ar", "en"),),
        "files": {
            "model.bin": (407101843, "2c4e6f5d86de0d9d6c23c54768d7ab6bd20fb7a36099c987368d6a9f45c32da1"),
            "config.json": (223, "66edc5d58ceb812a41b4b784497001f815c35400884f40984b19de29e1bc3d69"),
            "source_vocabulary.json": (1205230, "1d31fe3264650f0e839b072f0d55059934fdd01b016b2616cf5afc66bd4ba8a4"),
            "target_vocabulary.json": (546670, "b099813467f7c6dbf00414324904782d55dac0f4c4635e440c4d36cb0f383825"),
            "src.spm.model": (901383, "1a510ccfeb5cf06584327b9c2482ed0a4111d06348a56e28d165165b6dabe520"),
            "tgt.spm.model": (806180, "8c793ee4a6d01a8b3fcd24d246a1580febf053747e44eefe99606974957cfdaa"),
        },
    },
    "ct2-quickmt-ja-en-v2": {
        "kind": "ct2",
        "model_sha256": "c62cf3751ff5e6e91fcb8da0d6f0c434e3ef86963dab340eb1df9a9092310696",
        "directions": (("ja", "en"),),
        "files": {
            "model.bin": (208401549, "c62cf3751ff5e6e91fcb8da0d6f0c434e3ef86963dab340eb1df9a9092310696"),
            "config.json": (223, "66edc5d58ceb812a41b4b784497001f815c35400884f40984b19de29e1bc3d69"),
            "source_vocabulary.json": (749282, "991033d8ce6387bea59e2eb5baa1619a0fd7f0fdba00829d6b36de41664cfecd"),
            "target_vocabulary.json": (538306, "ddf086241bf6d962dabbc1eb8cfb07dfdacc4dfb68864ff82d6ebe842959abf8"),
            "src.spm.model": (816774, "438e5f7fd498d76b057ca8b6759470b82eb3855b81a67718face917407b31ff5"),
            "tgt.spm.model": (797948, "d2e58f48c0d030d6b4e6b183ebca7068704ef9cce640f090abfea4ac9ea11da0"),
        },
    },
    "ct2-jisr-50m-en-ar": {
        "kind": "ct2",
        "model_sha256": "5b0124527a4a9763d819d8087c08ed289df0ce02d926737313aac5492056353c",
        "directions": (("en", "ar"),),
        "files": {
            "config.json": (226, "99fa08f9ae4fe585ace28258a3420d4d19d59e2b99d3e8dd2bc7dff70aa408cf"),
            "model.bin": (194430755, "5b0124527a4a9763d819d8087c08ed289df0ce02d926737313aac5492056353c"),
            "shared_vocabulary.json": (1318566, "12b45628eae6d2949aa85e430d6a2c7f033400f894f9ec2e521466aa82006e5a"),
            "tokenizer.json": (2670172, "6f45717637add9564d0bd905209208d1aafa55a2e4ec3b8a817309e0384cb307"),
            "LICENSE": (11358, "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"),
            "NOTICE": (562, "bce7092fadb678426aaba270129f02b3a3633df9962ee3f438c781e6eccf6372"),
        },
    },
    "ct2-jisr-50m-en-ar-int8": {
        "kind": "ct2",
        "model_sha256": "6b8b5286c7edc7eb711a17c0b9c644314e41740d1e4e7d93f799980771791375",
        "directions": (("en", "ar"),),
        "files": {
            "config.json": (226, "99fa08f9ae4fe585ace28258a3420d4d19d59e2b99d3e8dd2bc7dff70aa408cf"),
            "model.bin": (50619043, "6b8b5286c7edc7eb711a17c0b9c644314e41740d1e4e7d93f799980771791375"),
            "shared_vocabulary.json": (1318566, "12b45628eae6d2949aa85e430d6a2c7f033400f894f9ec2e521466aa82006e5a"),
            "tokenizer.json": (2670172, "6f45717637add9564d0bd905209208d1aafa55a2e4ec3b8a817309e0384cb307"),
            "LICENSE": (11358, "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"),
            "NOTICE": (559, "d83d54c3ffa0eba669e616af1a0ab8fa775059a6d916206b51b00b7372f88d38"),
        },
    },
    "ct2-jisr-50m-ar-en": {
        "kind": "ct2",
        "model_sha256": "ca3cb2edaff87fddf715db8fcdea9258b47a926624f662aab01e31decd753805",
        "directions": (("ar", "en"),),
        "files": {
            "config.json": (226, "99fa08f9ae4fe585ace28258a3420d4d19d59e2b99d3e8dd2bc7dff70aa408cf"),
            "model.bin": (194407459, "ca3cb2edaff87fddf715db8fcdea9258b47a926624f662aab01e31decd753805"),
            "shared_vocabulary.json": (1318394, "38b7aaf9fd81d8e6b2cae4603966e768813377b628ba86ae9b1dab28c3929e53"),
            "tokenizer.json": (2667790, "7ab7a5ec74e7c2a1671c051fe91aaa3d92e3657a75f6867cd584d3b4307dcc9b"),
            "LICENSE": (11358, "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"),
            "NOTICE": (562, "42b536894f16165d948f83792e502e14ff01aa59a237544b912b16b678ffb282"),
        },
    },
    "ct2-jisr-50m-ar-en-int8": {
        "kind": "ct2",
        "model_sha256": "fe73eb55916e327c47b9d346f6b2d1f734d3d34533e3a97c55dd74ba4b0e1b19",
        "directions": (("ar", "en"),),
        "files": {
            "config.json": (226, "99fa08f9ae4fe585ace28258a3420d4d19d59e2b99d3e8dd2bc7dff70aa408cf"),
            "model.bin": (50613167, "fe73eb55916e327c47b9d346f6b2d1f734d3d34533e3a97c55dd74ba4b0e1b19"),
            "shared_vocabulary.json": (1318394, "38b7aaf9fd81d8e6b2cae4603966e768813377b628ba86ae9b1dab28c3929e53"),
            "tokenizer.json": (2667790, "7ab7a5ec74e7c2a1671c051fe91aaa3d92e3657a75f6867cd584d3b4307dcc9b"),
            "LICENSE": (11358, "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"),
            "NOTICE": (559, "02665d596142b410fc5f4a2b239ab453619125286e18784fbd7ec630ae94db52"),
        },
    },
    "ct2-melser-v67-en-es": {
        "kind": "ct2",
        "model_sha256": "27f9a348676b550a14c742c917e306f7bbfc9d637cc388f177de2e7d837b1e5d",
        "directions": (("en", "es"),),
        "files": {
            "config.json": (223, "8f6496adfc930cbfecbe8281112197705c488fab47d34b4829b06d7f478909af"),
            "model.bin": (71044937, "27f9a348676b550a14c742c917e306f7bbfc9d637cc388f177de2e7d837b1e5d"),
            "shared_vocabulary.json": (1276136, "040e48c9d00734f48506e052695837720bd1f6aa01c70636cde83038362baf19"),
            "src.spm.model": (801636, "4dd547c24816a335e7b0b2e63376a8f1b3cbfc671eda5ab808dd44fdadaa8791"),
            "tgt.spm.model": (825924, "e236ee6d866b635c0142114f8647f39831f9d92534aa2aad75c942f6a78ad0e3"),
        },
        "aliases": {
            "src.spm.model": ("source.spm",),
            "tgt.spm.model": ("target.spm",),
        },
    },
}


def inputs(folder, model_id=MODEL):
    if model_id not in CT2_MODELS:
        raise ValueError(f"Unknown CT2 model: {model_id!r}")
    spec = CT2_MODELS[model_id]
    aliases = spec.get("aliases", {})
    for name, (expected_bytes, expected_sha) in spec["files"].items():
        candidates = (name,) + aliases.get(name, ())
        path = next((folder / candidate for candidate in candidates if (folder / candidate).is_file()), folder / name)
        with path.open("rb") as stream:
            if path.stat().st_size != expected_bytes or hashlib.file_digest(stream, "sha256").hexdigest() != expected_sha:
                raise ValueError(f"Unexpected model file for {model_id}: {name}")
        yield path, f"ct2-models/{model_id}/{name}", expected_sha


def _validate_monotonic_events(events, *, time_key="at_ms"):
    if not isinstance(events, list):
        raise ValueError("events must be a list")
    last_time = 0.0
    for event in events:
        if not isinstance(event, dict):
            raise ValueError("Each event must be a JSON object")
        t = event.get(time_key)
        if not is_finite_number(t, allow_zero=True) or t < last_time:
            raise ValueError(f"Invalid or non-monotonic event timestamp: {t!r}")
        last_time = float(t)


def validate_context_report(data, *, expected_pass=None, expected_model=None):
    """Validate and summarize an offline compareSentenceContext replay payload."""
    if not isinstance(data, dict):
        raise ValueError("Context report must be a JSON object")
    model = data.get("model")
    if model not in CT2_MODELS:
        raise ValueError(f"Unexpected translator model: {model!r}")
    if expected_model is not None and model != expected_model:
        raise ValueError(f"Mismatched translator model: expected {expected_model}, got {model}")
    spec = CT2_MODELS[model]
    if data.get("model_sha256") != spec["model_sha256"]:
        raise ValueError("Unexpected translator SHA-256")
    pass_no = data.get("pass")
    if isinstance(pass_no, bool) or not isinstance(pass_no, int) or not (1 <= pass_no <= 6):
        raise ValueError("Invalid pass number")
    if expected_pass is not None and pass_no != expected_pass:
        raise ValueError("Mismatched pass number")
    source = data.get("source")
    target = data.get("target")
    if not is_explicit_language(source) or not is_explicit_language(target) or source == target:
        raise ValueError(f"Invalid context replay direction: {source!r} -> {target!r}")
    if (source, target) not in spec["directions"]:
        raise ValueError(f"Unsupported direction {source}->{target} for {model}")
    if not is_finite_number(data.get("cadence_ms"), positive=True):
        raise ValueError("Invalid cadence_ms")
    # This probe injects final English text and never calls controller.start().
    injection_mode = data.get("injection_mode", "simulated_finals")
    if injection_mode != "simulated_finals":
        raise ValueError("Context comparison requires simulated_finals")
    runs = data.get("runs")
    if not isinstance(runs, list) or not runs:
        raise ValueError("Missing runs in context comparison")
    expected_order = [False, True] if pass_no % 2 else [True, False]
    if [r.get("context") for r in runs] != expected_order:
        raise ValueError("Invalid context comparison order")

    run_summaries = []
    for run_data in runs:
        if "model" in run_data and run_data["model"] != model:
            raise ValueError("Mixed model identity in context run")
        if "model_sha256" in run_data and run_data["model_sha256"] != spec["model_sha256"]:
            raise ValueError("Mixed model SHA-256 in context run")
        open_and_warmup = run_data.get("open_and_warmup_ms")
        if not is_finite_number(open_and_warmup, positive=True):
            raise ValueError("Invalid open_and_warmup_ms")
        cold_open_ms = run_data.get("cold_open_ms")
        if cold_open_ms is not None and not is_finite_number(cold_open_ms, allow_zero=True):
            raise ValueError("Invalid cold_open_ms")
        warmup_ms = run_data.get("warmup_ms")
        if warmup_ms is not None and not is_finite_number(warmup_ms, allow_zero=True):
            raise ValueError("Invalid warmup_ms")
        warm_steady_state = run_data.get("warm_steady_state", True)
        if not isinstance(warm_steady_state, bool):
            raise ValueError("Invalid warm_steady_state flag")
        inputs_list = run_data.get("inputs")
        translations_list = run_data.get("translations")
        finals_list = run_data.get("finals")
        if not isinstance(inputs_list, list) or not inputs_list:
            raise ValueError("Missing inputs in context run")
        if not isinstance(translations_list, list):
            raise ValueError("Missing translations in context run")
        if not isinstance(finals_list, list) or not finals_list:
            raise ValueError("Missing finals in context run")
        _validate_monotonic_events(inputs_list, time_key="at_ms")
        for item in inputs_list:
            if not is_finite_number(item.get("cc_ms"), allow_zero=True):
                raise ValueError("Invalid cc_ms in context inputs")
        _validate_monotonic_events(translations_list, time_key="at_ms")
        for item in translations_list:
            if not is_finite_number(item.get("after_input_ms"), allow_zero=True):
                raise ValueError("Invalid after_input_ms in context translations")
            if not isinstance(item.get("translation"), str) or not item["translation"].strip():
                raise ValueError("Empty translation in context translations")
        check_missing_supported_finals(finals_list, source, target, spec["directions"])
        stage_summary = None
        if "stage_events" in run_data and run_data["stage_events"] is not None:
            stage_summary = validate_stage_events(run_data["stage_events"])
        run_summaries.append({
            "context": run_data["context"],
            "cold_open_ms": round(cold_open_ms, 1) if cold_open_ms is not None else None,
            "warmup_ms": round(warmup_ms, 1) if warmup_ms is not None else None,
            "open_and_warmup_ms": round(open_and_warmup, 1),
            "warm_steady_state": warm_steady_state,
            "settled_lines": len(finals_list),
            "median_cc_ms": round(median(i["cc_ms"] for i in inputs_list), 2),
            "median_after_input_ms": round(median(t["after_input_ms"] for t in translations_list), 1)
            if translations_list else None,
            "stage_events": stage_summary,
        })
    return {
        "kind": "context",
        "model": model,
        "model_sha256": spec["model_sha256"],
        "source": source,
        "target": target,
        "pass": pass_no,
        "injection_mode": injection_mode,
        "objective_timing": {
            "injection_mode": injection_mode,
            "runs": run_summaries,
        },
        "human_meaning_review": human_meaning_review(),
    }


def validate_combined_report(data, *, expected_translator=None, require_all_seven=True):
    """Validate and summarize a paired speech + translation overlay replay payload."""
    if not isinstance(data, dict):
        raise ValueError("Combined replay report must be a JSON object")
    if data.get("model_sha256") != DIGEST:
        raise ValueError("Unexpected Parakeet speech model SHA-256")
    translator = data.get("translator")
    if translator not in CT2_MODELS:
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
    source_setting = data.get("source", "en")
    target = data.get("target", "es")
    if source_setting != "en" or (source_setting, target) not in spec["directions"]:
        raise ValueError("Unsupported paired replay direction")
    rows = data.get("rows")
    if not isinstance(rows, list) or not rows:
        raise ValueError("Missing rows in paired replay")
    ids = [r.get("id") for r in rows]
    if any(not isinstance(i, str) or not i.strip() for i in ids) or len(ids) != len(set(ids)):
        raise ValueError("Missing or duplicate clip IDs in paired replay")
    if require_all_seven:
        with REFERENCES.open(encoding="utf8", newline="") as manifest:
            expected_ids = [row["id"] for row in csv.DictReader(manifest, delimiter="\t")]
        if ids != expected_ids:
            raise ValueError("Expected the seven pinned clips in manifest order")

    first_sources = []
    first_targets = []
    paired_lags = []
    final_sources = []
    final_targets = []
    row_cold_opens = []
    stage_queue_waits = []
    stage_inferences = []
    stage_event_count = 0

    for row in rows:
        if "model_sha256" in row and row["model_sha256"] != DIGEST:
            raise ValueError("Mixed speech model SHA-256 across paired replay rows")
        if "translator" in row and row["translator"] != translator:
            raise ValueError("Mixed translator identity across paired replay rows")
        if "translator_sha256" in row and row["translator_sha256"] != spec["model_sha256"]:
            raise ValueError("Mixed translator SHA-256 across paired replay rows")
        if "injection_mode" in row and validate_injection_mode(row["injection_mode"]) != injection_mode:
            raise ValueError("Mixed injection_mode across paired replay rows")
        if not is_finite_number(row.get("audio_ms"), positive=True):
            raise ValueError(f"Invalid audio_ms on {row['id']}")
        if not is_finite_number(row.get("last_input_ms"), positive=True):
            raise ValueError(f"Invalid last_input_ms on {row['id']}")
        if not is_finite_number(row.get("final_source_ms"), positive=True):
            raise ValueError(f"Invalid final_source_ms on {row['id']}")
        if not is_finite_number(row.get("final_target_ms"), positive=True):
            raise ValueError(f"Invalid final_target_ms on {row['id']}")
        fs = row.get("first_source_ms")
        ft = row.get("first_target_ms")
        if not is_finite_number(fs, allow_zero=True) or not is_finite_number(ft, allow_zero=True):
            raise ValueError(f"Invalid first_source_ms or first_target_ms on {row['id']}")
        if ft < fs - 1.0:
            raise ValueError(f"Target arrived before source on {row['id']}: {ft} < {fs}")
        if "cold_open_ms" in row and row["cold_open_ms"] is not None:
            if not is_finite_number(row["cold_open_ms"], allow_zero=True):
                raise ValueError(f"Invalid cold_open_ms on {row['id']}")
            if row["cold_open_ms"] > 0:
                row_cold_opens.append(float(row["cold_open_ms"]))
        _validate_monotonic_events(row.get("events"), time_key="at_ms")
        if "stage_events" in row and row["stage_events"] is not None:
            stage_summary = validate_stage_events(row["stage_events"])
            stage_event_count += stage_summary["count"]
            stage_queue_waits.extend(stage_summary["queue_wait_ms_samples"])
            stage_inferences.extend(stage_summary["inference_ms_samples"])
        row_source = row.get("source_setting", source_setting)
        row_target = row.get("target", target)
        if (row_source, row_target) != (source_setting, target):
            raise ValueError("Mixed translation directions across paired replay rows")
        if "history" in row and row["history"] is not None:
            if not row["history"]:
                raise ValueError(f"Empty history on paired replay row {row['id']}")
            check_missing_supported_finals(row["history"], row_source, row_target, spec["directions"])
        elif (
            is_explicit_language(row_source)
            and is_explicit_language(row_target)
            and row_source != row_target
            and (row_source, row_target) in spec["directions"]
        ):
            if not isinstance(row.get("translation"), str) or not row["translation"].strip():
                raise ValueError(f"Missing translation for supported final utterance on {row['id']}")
        first_sources.append(float(fs))
        first_targets.append(float(ft))
        paired_lags.append(float(ft) - float(fs))
        final_sources.append(float(row["final_source_ms"]))
        final_targets.append(float(row["final_target_ms"]))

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
        "clips": len(rows),
        "by_session": pcm_batch_timing(data, rows, injection_mode, first_reuse=1),
        "median_first_source_ms": round(median(first_sources), 1),
        "median_first_target_ms": round(median(first_targets), 1),
        "median_paired_lag_ms": round(median(paired_lags), 1),
        "median_final_source_ms": round(median(final_sources), 1),
        "median_final_target_ms": round(median(final_targets), 1),
    }
    if stage_event_count:
        objective_timing["stage_events"] = {
            "count": stage_event_count,
            "median_queue_wait_ms": round(median(stage_queue_waits), 1) if stage_queue_waits else None,
            "median_inference_ms": round(median(stage_inferences), 1) if stage_inferences else None,
        }
    return {
        "kind": "combined",
        "model_sha256": DIGEST,
        "translator": translator,
        "translator_sha256": spec["model_sha256"],
        "injection_mode": injection_mode,
        "cold_open_ms": cold_open_ms,
        "warm_steady_state": warm_steady_state,
        "objective_timing": objective_timing,
        "human_meaning_review": human_meaning_review(),
    }


def run(device, combined, number, *, model=MODEL, injection_mode="injected_pcm_historical", warm_steady_state=False):
    if model not in CT2_MODELS:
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
    token = secrets.token_hex(8)
    method, flag, name = (("combinedOverlay", "overlayCombined", "combined") if combined else
                          ("compareSentenceContext", "overlayTranslation", "translation"))
    print(method, number, model, injection_mode, start, flush=True)
    raw = command(device, "shell", "-T", "am", "instrument", "-w", "-r", "-e", "class",
                  f"{SUITE}#{method}", "-e", flag, "true", "-e", "token", token,
                  "-e", "pass", str(number), "-e", "translatorModel", model,
                  "-e", "injectionMode", injection_mode,
                  "-e", "warmSteadyState", str(bool(warm_steady_state)).lower(),
                  f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner", timeout=480)
    if ("OK (1 test)" not in raw or "INSTRUMENTATION_STATUS_CODE: 0" not in raw or
            "INSTRUMENTATION_STATUS_CODE: -" in raw):
        print(raw[-2600:])
        raise RuntimeError(f"{name} failed or was skipped")
    stop = replay.thermal(shell)
    if stop["thermal"] >= 3:
        raise RuntimeError("Severe thermal status")
    data = json.loads(shell(f"run-as {PACKAGE} cat {TARGET}/{name}.json"))
    if data.pop("token") != token:
        raise ValueError("Stale instrumentation output")
    if combined:
        summary = validate_combined_report(data, expected_translator=model)
        if summary["injection_mode"] != injection_mode or summary["warm_steady_state"] != warm_steady_state:
            raise ValueError("Requested replay settings did not take effect")
        timing = summary["objective_timing"]
        print("first_source_ms", timing["median_first_source_ms"], flush=True)
        print("first_target_ms", timing["median_first_target_ms"], flush=True)
        print("paired_lag_ms", timing["median_paired_lag_ms"], flush=True)
    else:
        summary = validate_context_report(data, expected_pass=number, expected_model=model)
        for result in summary["objective_timing"]["runs"]:
            print("Context", result["context"], result["settled_lines"], "settled lines",
                  result["median_cc_ms"], "ms median CC", flush=True)
    data.update(start=start, stop=stop, evaluation=summary)
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--model", choices=tuple(k for k, spec in CT2_MODELS.items()
                                                if any(src == "en" for src, _ in spec["directions"])), default=MODEL)
    parser.add_argument("--ct2", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--skip-stage", action="store_true")
    parser.add_argument("--passes", type=int, choices=range(0, 7), default=2)
    parser.add_argument("--combined", action="store_true", help="Also run paced audio staged by android_replay.py")
    parser.add_argument("--injection-mode", choices=INJECTION_MODES, default="injected_pcm_historical")
    parser.add_argument("--warm-steady-state", action="store_true",
                        help="Keep speech and translator sessions open across clips after cold open")
    parser.add_argument("--score", type=Path, help="Validate and summarize a saved context or combined JSON offline")
    args = parser.parse_args()
    if args.score:
        data = json.loads(args.score.read_text(encoding="utf8"))
        summary = validate_context_report(data) if "runs" in data else validate_combined_report(data)
        print(json.dumps(summary, indent=2, ensure_ascii=False, allow_nan=False))
        return
    if not args.serial or not args.out:
        parser.error("Use --serial SERIAL --out DIR or --score FILE")
    if not args.passes and not args.combined:
        parser.error("Select a comparison or --combined")
    if args.injection_mode == "controller_start_production" and not args.combined:
        parser.error("--injection-mode controller_start_production requires --combined")
    if args.warm_steady_state and args.injection_mode != "controller_start_production":
        parser.error("--warm-steady-state requires --combined --injection-mode controller_start_production")
    ct2_dir = args.ct2 or (ROOT / "build/quest-models" / args.model)
    device = [args.adb, "-s", args.serial]
    args.out.mkdir(exist_ok=False, parents=True)
    if not args.skip_stage:
        stage(device, list(inputs(ct2_dir, args.model)))
    def save(name, data):
        (args.out / f"{name}.json").write_text(json.dumps(data, indent=2, ensure_ascii=False,
                                                        allow_nan=False) + "\n", encoding="utf8")
    for number in range(1, args.passes + 1):
        save(f"context-{number}", run(device, False, number, model=args.model))
    if args.combined:
        save("combined", run(device, True, 1, model=args.model,
                             injection_mode=args.injection_mode,
                             warm_steady_state=args.warm_steady_state))


if __name__ == "__main__":
    main()
