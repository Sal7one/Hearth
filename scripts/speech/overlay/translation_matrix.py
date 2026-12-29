"""Time local translation models on aligned FLEURS texts across full or partial direction sets.

From the Hearth root after building the corpus and installing the isolated FOSS
Debug test apps as described in README.md, run with --serial SERIAL --out DIR.
Add --skip-stage to reuse the selected weights on the phone.
Use --model to choose a multilingual model (ct2-small100-int8, hy-mt2-q4) or a
specialist/partial-pair model (ct2-quickmt-en-ar, ct2-quickmt-ar-en,
ct2-melser-v67-en-es, ct2-jisr-50m-*, riva-translate-4b-v2-q4).
Add --quick to run only sentence 1957 in the selected directions, or to extract
that sentence after validating a complete report for a like-for-like comparison.
Use --score DIR/matrix.json to validate and rescore offline without a device.
No microphone, speech recognition, overlay rendering or network provider.
"""
import argparse
from collections import Counter
import csv
import hashlib
from itertools import permutations
import json
from pathlib import Path
import secrets
from statistics import median
import time

from android_replay import (
    PACKAGE,
    ROOT,
    TARGET,
    command,
    human_meaning_review,
    is_explicit_language,
    is_finite_number,
    replay,
    stage,
)
from translation_replay import CT2_MODELS, MODEL, inputs

LANGUAGES = ("en", "es", "ru", "ar", "zh")
IDS = ("1871", "1880", "1957")
FIXTURE_SHA = "013e246b0e53156fe13136558fed58471059a983bef8e87ca2099d4a301a7ddd"
CREDIT = ("Google FLEURS, Conneau et al. (2022), normalized test transcripts, "
          "https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd "
          "CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). "
          "Three aligned pilot sentences selected. Chinese inter-character spaces removed.")
SUITE = "com.sal7one.transiber.caption.OverlayTranslationMatrixTest"
HY = "hy-mt2-q4"

WARMUP_TEXTS = {
    "en": "Hello, how are you?",
    "es": "Hola, ¿cómo estás?",
    "ru": "Привет, как дела?",
    "ar": "مرحبا، كيف حالك؟",
    "zh": "你好，你好吗？",
    "ja": "こんにちは、お元気ですか？",
}

GGUF_MODELS = {
    HY: {
        "kind": "gguf",
        "model_sha256": "dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699",
        "bytes": 1133080448,
        "directions": tuple(permutations(LANGUAGES, 2)),
    },
    "riva-translate-4b-v2-q4": {
        "kind": "gguf",
        "model_sha256": "90c2f48ff5549b770d9aaecb7eea603548bcca035a970a800d9c17781991804d",
        "bytes": 2759302720,
        "directions": tuple((a, b) for a, b in permutations(LANGUAGES, 2) if a == "en" or b == "en"),
    },
}

# The pinned pilot has no Japanese reference. Do not offer Japanese-only models on this CLI.
MODELS = {key: spec for key, spec in {**CT2_MODELS, **GGUF_MODELS}.items()
          if all(src in LANGUAGES and dst in LANGUAGES for src, dst in spec["directions"])}
HASHES = {model_id: spec["model_sha256"] for model_id, spec in MODELS.items()}


def parse_directions(raw):
    """Parse advertised directions from dicts, pairs, or 'src->dst'/'src:dst' strings."""
    if not isinstance(raw, (list, tuple)) or not raw:
        raise ValueError("Advertised directions must be a non-empty list")
    parsed = []
    for item in raw:
        if isinstance(item, dict):
            src, dst = item.get("source"), item.get("target")
        elif isinstance(item, (list, tuple)) and len(item) == 2:
            src, dst = item
        elif isinstance(item, str):
            sep = "->" if "->" in item else (":" if ":" in item else None)
            if not sep:
                raise ValueError(f"Invalid direction string: {item!r}")
            src, dst = (part.strip() for part in item.split(sep, 1))
        else:
            raise ValueError(f"Invalid direction entry: {item!r}")
        if not is_explicit_language(src) or not is_explicit_language(dst):
            raise ValueError(f"Invalid or non-explicit language code in direction: {src!r}->{dst!r}")
        if src == dst:
            raise ValueError(f"Self-translation direction is invalid: {src}->{dst}")
        pair = (src, dst)
        if pair in parsed:
            raise ValueError(f"Duplicate advertised direction: {src}->{dst}")
        parsed.append(pair)
    return parsed


def validate_fixture_coverage(references, ids, directions):
    """Verify every advertised direction has non-blank source and target fixture texts."""
    if not isinstance(references, dict):
        raise ValueError("References must be a JSON object")
    for sentence_id in ids:
        entry = references.get(sentence_id)
        if not isinstance(entry, dict):
            raise ValueError(f"Missing fixture sentence: {sentence_id}")
        for src, dst in directions:
            for lang in (src, dst):
                text = entry.get(lang)
                if not isinstance(text, str) or not text.strip():
                    raise ValueError(f"Missing fixture text for sentence {sentence_id}, language '{lang}'")


def validate_directions(model, advertised_directions=None, *, references=None, ids=IDS):
    """Validate advertised directions against the pinned model catalog and required fixtures."""
    if model not in MODELS:
        raise ValueError(f"Unexpected translation model: {model!r}")
    supported = MODELS[model]["directions"]
    if advertised_directions is None:
        pairs = list(supported)
    else:
        pairs = parse_directions(advertised_directions)
        supported_set = set(supported)
        for src, dst in pairs:
            if (src, dst) not in supported_set:
                raise ValueError(f"Unsupported advertised direction {src}->{dst} for model {model}")
    if references is not None:
        validate_fixture_coverage(references, ids, pairs)
    return pairs


def select_warmup(directions, *, warmup_texts=WARMUP_TEXTS):
    """Choose warmup direction and source-language text from the first supported explicit pair."""
    pairs = parse_directions(directions)
    src, dst = pairs[0]
    text = warmup_texts.get(src)
    if not isinstance(text, str) or not text.strip():
        raise ValueError(f"Missing warmup text for source language '{src}'")
    return {"source": src, "target": dst, "text": text}


def weights(args):
    if args.skip_stage:
        return []
    if args.model not in MODELS:
        raise ValueError(f"Unexpected translation model: {args.model!r}")
    spec = MODELS[args.model]
    if spec["kind"] == "ct2":
        ct2_dir = args.ct2 or (ROOT / "build/quest-models" / args.model)
        return list(inputs(ct2_dir, args.model))
    with args.gguf.open("rb") as f:
        if args.gguf.stat().st_size != spec["bytes"] or hashlib.file_digest(f, "sha256").hexdigest() != spec["model_sha256"]:
            raise ValueError(f"Expected the pinned {args.model} GGUF")
    return [(args.gguf, f"translation-models/{args.model}.gguf", spec["model_sha256"])]


def verified_bytes(texts):
    data = json.dumps(texts, sort_keys=True, ensure_ascii=False).encode()
    if hashlib.sha256(data).hexdigest() != FIXTURE_SHA:
        raise ValueError("Expected the pinned aligned FLEURS references")
    return data


def fixture():
    texts = {i: {} for i in IDS}
    for lang in LANGUAGES:
        path = ROOT / "build/alternatives/corpus/pilot" / lang / "manifest.tsv"
        with path.open(encoding="utf8", newline="") as f:
            for row in csv.DictReader(f, delimiter="\t"):
                i = row["id"].removeprefix(f"fleurs-{lang}-")
                if i in texts:
                    if row["language"] != lang or lang in texts[i]:
                        raise ValueError("Invalid or duplicate reference")
                    text = row["reference"]
                    texts[i][lang] = text.replace(" ", "") if lang == "zh" else text
    verified_bytes(texts)
    return texts


def chrf(pairs):
    """Corpus chrF2, character orders 1–6, lowercase, no whitespace, effective order."""
    def counts(text, n):
        text = "".join(text.lower().split())
        return Counter(text[i:i+n] for i in range(len(text) - n + 1))
    precision, recall = [], []
    for n in range(1, 7):
        matched = produced = expected = 0
        for hypothesis, reference in pairs:
            hyp, ref = counts(hypothesis, n), counts(reference, n)
            matched += sum((hyp & ref).values())
            produced += sum(hyp.values())
            expected += sum(ref.values())
        if produced and expected:
            precision.append(matched / produced)
            recall.append(matched / expected)
    if not precision or not sum(precision):
        return 0.0
    p, r = sum(precision) / len(precision), sum(recall) / len(recall)
    return round(500 * p * r / (4 * p + r), 2)


def _validate_report(data, *, verify_fixture_sha=True):
    if not isinstance(data, dict):
        raise ValueError("Matrix report must be a JSON object")
    model = data.get("model")
    if model not in MODELS or data.get("model_sha256") != MODELS[model]["model_sha256"]:
        raise ValueError("Unexpected translation model")
    quick = data.get("quick", False)
    if not isinstance(quick, bool):
        raise ValueError("Invalid subset flag")
    texts = data.get("references")
    if verify_fixture_sha:
        verified_bytes(texts)
    elif not isinstance(texts, dict) or not texts:
        raise ValueError("Missing references")
    expected_ids = ("1957",) if quick else IDS
    pairs = validate_directions(model, data.get("directions"), references=texts, ids=expected_ids)
    for timing_key in ("open_ms", "cold_open_ms", "warmup_ms"):
        if timing_key in data and data[timing_key] is not None:
            if not is_finite_number(data[timing_key], positive=True):
                raise ValueError(f"Invalid {timing_key}")
    warmup = data.get("warmup")
    if warmup is not None:
        if not isinstance(warmup, dict):
            raise ValueError("Invalid warmup metadata")
        if "model" in warmup and warmup["model"] != model:
            raise ValueError("Mixed model identity in warmup")
        if "model_sha256" in warmup and warmup["model_sha256"] != data["model_sha256"]:
            raise ValueError("Mixed model SHA-256 in warmup")
        w_pair = parse_directions([warmup])[0]
        if w_pair != pairs[0] or warmup.get("text") != WARMUP_TEXTS[w_pair[0]]:
            raise ValueError("Expected the pinned warmup for the first tested direction")
        if "ms" in warmup and warmup["ms"] is not None and not is_finite_number(warmup["ms"], positive=True):
            raise ValueError("Invalid warmup ms")
    rows = data.get("rows")
    if not isinstance(rows, list):
        raise ValueError("Rows must be a list")
    expected = {(i, src, dst) for i in expected_ids for src, dst in pairs}
    seen = set()
    for row in rows:
        if not isinstance(row, dict):
            raise ValueError("Each matrix row must be a JSON object")
        if "model" in row and row["model"] != model:
            raise ValueError("Mixed model identity across matrix rows")
        if "model_sha256" in row and row["model_sha256"] != data["model_sha256"]:
            raise ValueError("Mixed model SHA-256 across matrix rows")
        key = (row.get("id"), row.get("source"), row.get("target"))
        if key in seen:
            raise ValueError(f"Duplicate translation probe row: {key}")
        seen.add(key)
    if len(rows) != len(expected) or seen != expected:
        raise ValueError("Incomplete or duplicate translation probe")
    for row in rows:
        if (not isinstance(row.get("text"), str)
                or row["text"] != texts[row["id"]][row["source"]]
                or not isinstance(row.get("translation"), str)
                or not row["translation"].strip()
                or not is_finite_number(row.get("ms"), positive=True)):
            raise ValueError("Invalid input, output or elapsed time")
    return model, quick, texts, pairs, rows


def summarize(data, quick_subset=False, *, verify_fixture_sha=True):
    _, _, texts, pairs, rows = _validate_report(data, verify_fixture_sha=verify_fixture_sha)
    if quick_subset:
        rows = [r for r in rows if r["id"] == "1957"]
    scores = []
    for src, dst in pairs:
        group = [r for r in rows if r["source"] == src and r["target"] == dst]
        score = chrf([(r["translation"], texts[r["id"]][dst]) for r in group])
        ms = round(median(r["ms"] for r in group), 1)
        scores.append(dict(source=src, target=dst, median_ms=ms, chrf2=score))
    return scores


def evaluate(data, quick_subset=False, *, verify_fixture_sha=True):
    """Validate and return a structured report separating objective timing from human meaning review."""
    model, quick, _, pairs, rows = _validate_report(data, verify_fixture_sha=verify_fixture_sha)
    scores = summarize(data, quick_subset=quick_subset, verify_fixture_sha=verify_fixture_sha)
    active_rows = [r for r in rows if r["id"] == "1957"] if quick_subset else rows
    cold_open_ms = data.get("cold_open_ms", data.get("open_ms"))
    warmup_ms = data.get("warmup_ms")
    if warmup_ms is None and isinstance(data.get("warmup"), dict):
        warmup_ms = data["warmup"].get("ms")
    return {
        "schema_version": 2,
        "model": model,
        "model_sha256": data["model_sha256"],
        "quick": bool(quick_subset or quick),
        "directions": [{"source": src, "target": dst} for src, dst in pairs],
        "warmup": data.get("warmup"),
        "objective_timing": {
            "cold_open_ms": round(cold_open_ms, 1) if cold_open_ms is not None else None,
            "warmup_ms": round(warmup_ms, 1) if warmup_ms is not None else None,
            "warm_steady_state": {
                "direction_count": len(scores),
                "row_count": len(active_rows),
                "overall_median_ms": round(median(r["ms"] for r in active_rows), 1),
                "per_direction": [
                    {"source": s["source"], "target": s["target"], "median_ms": s["median_ms"]}
                    for s in scores
                ],
            },
        },
        "text_overlap": {
            "metric": "chrF2",
            "note": "Character 1-6 gram overlap only; higher chrF2 does not establish human-judged meaning accuracy.",
            "per_direction": scores,
        },
        "human_meaning_review": human_meaning_review(
            "Automated chrF2 overlap and latency timings do not establish human-judged meaning accuracy, adequacy, or safety."
        ),
        "scores": scores,
    }


def run(device, model, quick, directions=None):
    pairs = validate_directions(model, directions)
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
    # Allow model loading and teardown outside the instrumentation deadlines.
    timeout = 540 if quick else 1340
    cmd = ["shell", "-T", "am", "instrument", "-w", "-r", "-e", "class",
           SUITE, "-e", "overlayMatrix", "true", "-e", "token", token,
           "-e", "matrixModel", model, "-e", "matrixQuick", str(quick).lower()]
    if directions is not None:
        # adb shell joins arguments into a remote shell command. '>' redirects output.
        cmd.extend(["-e", "matrixDirections", ",".join(f"{src}:{dst}" for src, dst in pairs)])
    cmd.append(f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner")
    raw = command(device, *cmd, timeout=timeout)
    if ("OK (1 test)" not in raw or "INSTRUMENTATION_STATUS_CODE: 0" not in raw
            or "INSTRUMENTATION_STATUS_CODE: -" in raw):
        print(raw[-2200:])
        raise RuntimeError("Translation matrix failed or skipped")
    stop = replay.thermal(shell)
    if stop["thermal"] >= 3:
        raise RuntimeError("Severe thermal status")
    data = json.loads(shell(f"run-as {PACKAGE} cat {TARGET}/matrix-output.json"))
    if data.pop("token") != token or data["model"] != model or data.get("quick", False) != quick:
        raise ValueError("Stale translation matrix or mismatched instrumentation")
    if parse_directions(data.get("directions")) != pairs or data.get("warmup") is None:
        raise ValueError("Device did not run the requested directions and warmup")
    data.update(start=start, stop=stop)
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--model", choices=tuple(MODELS))
    parser.add_argument("--directions", nargs="+", help="Explicit direction subset, e.g. en:es en:ar")
    parser.add_argument("--quick", action="store_true", help="Compare only sentence 1957 in the selected directions")
    parser.add_argument("--ct2", type=Path)
    parser.add_argument("--gguf", type=Path, default=ROOT / "build/overlay-models/Hy-MT2-1.8B-Q4_K_M.gguf")
    parser.add_argument("--out", type=Path)
    parser.add_argument("--skip-stage", action="store_true")
    parser.add_argument("--score", type=Path)
    args = parser.parse_args()
    if args.score:
        data = json.loads(args.score.read_text(encoding="utf8"))
        scores = summarize(data)
        if ("scores" in data and scores != data["scores"]) or (args.model and data["model"] != args.model):
            raise ValueError("Saved scores or model do not match")
        if args.directions and parse_directions(args.directions) != parse_directions(scores):
            raise ValueError("Saved directions do not match requested directions")
        if args.quick:
            scores = summarize(data, quick_subset=True)
    else:
        if not args.serial or not args.out:
            parser.error("Use --serial SERIAL --out DIR or --score FILE")
        device = [args.adb, "-s", args.serial]
        args.model = args.model or MODEL
        texts = fixture()
        validate_directions(args.model, args.directions, references=texts, ids=("1957",) if args.quick else IDS)
        files = weights(args)
        args.out.mkdir(exist_ok=False, parents=True)
        path = args.out / "matrix-input.json"
        path.write_bytes(verified_bytes(texts))
        stage(device, files + [(path, path.name, FIXTURE_SHA)])
        data = run(device, args.model, args.quick, directions=args.directions)
        count = 1 if args.quick else len(IDS)
        data.update(references=texts, attribution=CREDIT,
                    metric=f"Corpus chrF2, character 1-6 grams, lowercase, no whitespace. N={count} per pair."
                           " Higher means more text overlap, not necessarily better meaning.")
        scores = data["scores"] = summarize(data)
        data["evaluation"] = evaluate(data)
        (args.out / "matrix.json").write_text(json.dumps(data, ensure_ascii=False, indent=2,
                                                        allow_nan=False) + "\n", encoding="utf8", newline="\n")
    print(data["model"], "sentence 1957" if args.quick or data.get("quick") else "all three sentences")
    for score in scores:
        print("{source}->{target} {median_ms} ms median, chrF2 {chrf2}".format(**score))


if __name__ == "__main__":
    main()
