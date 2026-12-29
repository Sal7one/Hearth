"""Time SMaLL-100 or Hy-MT2 on 20 translation directions using aligned FLEURS texts.

From the Hearth root after building the corpus and installing the isolated FOSS
Debug test apps as described in README.md, run with --serial SERIAL --out DIR.
Add --skip-stage to reuse the selected weights on the phone.
Use --model hy-mt2-q4 to stage the pinned CPU GGUF instead of SMaLL-100.
Add --quick to run only sentence 1957 in all directions, or to extract that
sentence after validating a complete report for a like-for-like comparison.
Use --score DIR/matrix.json to validate and rescore offline without a device.
No microphone, speech recognition, overlay rendering or network provider.
"""
import argparse
from collections import Counter
import csv
import hashlib
from itertools import permutations
import json
import math
from pathlib import Path
import secrets
from statistics import median
import time

from android_replay import PACKAGE, ROOT, TARGET, command, replay, stage
from translation_replay import FILES, MODEL, inputs

LANGUAGES = ("en", "es", "ru", "ar", "zh")
IDS = ("1871", "1880", "1957")
FIXTURE_SHA = "013e246b0e53156fe13136558fed58471059a983bef8e87ca2099d4a301a7ddd"
CREDIT = ("Google FLEURS, Conneau et al. (2022), normalized test transcripts, "
          "https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd "
          "CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). "
          "Three aligned pilot sentences selected. Chinese inter-character spaces removed.")
SUITE = "com.sal7one.transiber.caption.OverlayTranslationMatrixTest"
HY = "hy-mt2-q4"
HASHES = {MODEL: FILES["model.bin"], HY: "dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699"}


def weights(args):
    if args.skip_stage:
        return []
    if args.model == MODEL:
        return list(inputs(args.ct2))
    with args.gguf.open("rb") as f:
        if args.gguf.stat().st_size != 1133080448 or hashlib.file_digest(f, "sha256").hexdigest() != HASHES[HY]:
            raise ValueError("Expected the pinned Hy-MT2 1.8B Q4_K_M GGUF")
    return [(args.gguf, f"translation-models/{HY}.gguf", HASHES[HY])]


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


def summarize(data, quick_subset=False):
    texts = data["references"]
    verified_bytes(texts)
    if data["model"] not in HASHES or data["model_sha256"] != HASHES[data["model"]]:
        raise ValueError("Unexpected translation model")
    quick = data.get("quick", False)
    if not isinstance(quick, bool):
        raise ValueError("Invalid subset flag")
    rows = data["rows"]
    pairs = list(permutations(LANGUAGES, 2))
    expected = {(i, src, dst) for i in (("1957",) if quick else IDS) for src, dst in pairs}
    if len(rows) != len(expected) or {(r["id"], r["source"], r["target"]) for r in rows} != expected:
        raise ValueError("Incomplete or duplicate translation probe")
    for row in rows:
        if (row["text"] != texts[row["id"]][row["source"]] or not row["translation"].strip()
                or not math.isfinite(row["ms"]) or row["ms"] <= 0):
            raise ValueError("Invalid input, output or elapsed time")
    if quick_subset:
        rows = [r for r in rows if r["id"] == "1957"]
    scores = []
    for src, dst in pairs:
        group = [r for r in rows if r["source"] == src and r["target"] == dst]
        score = chrf([(r["translation"], texts[r["id"]][dst]) for r in group])
        ms = round(median(r["ms"] for r in group), 1)
        scores.append(dict(source=src, target=dst, median_ms=ms, chrf2=score))
    return scores


def run(device, model, quick):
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
    raw = command(device, "shell", "-T", "am", "instrument", "-w", "-r", "-e", "class",
                  SUITE, "-e", "overlayMatrix", "true", "-e", "token", token,
                  "-e", "matrixModel", model, "-e", "matrixQuick", str(quick).lower(),
                  f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner", timeout=timeout)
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
    data.update(start=start, stop=stop)
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--model", choices=tuple(HASHES))
    parser.add_argument("--quick", action="store_true", help="Compare only 1957 in all 20 directions")
    parser.add_argument("--ct2", type=Path, default=ROOT / "build/quest-models" / MODEL)
    parser.add_argument("--gguf", type=Path, default=ROOT / "build/overlay-models/Hy-MT2-1.8B-Q4_K_M.gguf")
    parser.add_argument("--out", type=Path)
    parser.add_argument("--skip-stage", action="store_true")
    parser.add_argument("--score", type=Path)
    args = parser.parse_args()
    if args.score:
        data = json.loads(args.score.read_text(encoding="utf8"))
        scores = summarize(data)
        if scores != data["scores"] or args.model and data["model"] != args.model:
            raise ValueError("Saved scores or model do not match")
        if args.quick:
            scores = summarize(data, quick_subset=True)
    else:
        if not args.serial or not args.out:
            parser.error("Use --serial SERIAL --out DIR or --score FILE")
        device = [args.adb, "-s", args.serial]
        args.model = args.model or MODEL
        texts = fixture()
        files = weights(args)
        args.out.mkdir(exist_ok=False, parents=True)
        path = args.out / "matrix-input.json"
        path.write_bytes(verified_bytes(texts))
        stage(device, files + [(path, path.name, FIXTURE_SHA)])
        data = run(device, args.model, args.quick)
        count = 1 if args.quick else len(IDS)
        data.update(references=texts, attribution=CREDIT,
                    metric=f"Corpus chrF2, character 1-6 grams, lowercase, no whitespace. N={count} per pair."
                           " Higher means more text overlap, not necessarily better meaning.")
        scores = data["scores"] = summarize(data)
        (args.out / "matrix.json").write_text(json.dumps(data, ensure_ascii=False, indent=2,
                                                        allow_nan=False) + "\n", encoding="utf8", newline="\n")
    print(data["model"], "sentence 1957" if args.quick or data.get("quick") else "all three sentences")
    for score in scores:
        print("{source}->{target} {median_ms} ms median, chrF2 {chrf2}".format(**score))


if __name__ == "__main__":
    main()
