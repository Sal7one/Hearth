"""Exercise the FOSS Debug overlay with pinned local SMaLL-100 and English speech inputs."""
import argparse
import hashlib
import json
from pathlib import Path
import secrets
from statistics import median
import time

from android_replay import ROOT, TARGET, PACKAGE, command, stage, replay, DIGEST


MODEL = "ct2-small100-int8"
FILES = {
    "config.json": "72901fbd8abd89fb5cf4a388f26fc681f5c4c58a1e1a88b30b879f107270e7ee",
    "model.bin": "24e8b51720b7267cfd8faacedce50128bf11c4327f039632a494deb5e1c421f6",
    "sentencepiece.bpe.model": "d8f7c76ed2a5e0822be39f0a4f95a55eb19c78f4593ce609e2edbc2aea4d380a",
    "shared_vocabulary.json": "18916ac68f9ac8fbd5250ca603dcb3861aac8672924d93a8dadc82eb3147f941",
}
SUITE = "com.sal7one.transiber.caption.OverlayTranslationReplayTest"


def inputs(folder):
    for name, expected in FILES.items():
        path = folder / name
        with path.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                raise ValueError(f"Unexpected model file: {name}")
        yield path, f"ct2-models/{MODEL}/{name}", expected


def run(device, combined, number):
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
    print(method, number, start, flush=True)
    raw = command(device, "shell", "-T", "am", "instrument", "-w", "-r", "-e", "class",
                  f"{SUITE}#{method}", "-e", flag, "true", "-e", "token", token,
                  "-e", "pass", str(number), f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner",
                  timeout=480)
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
        if (data["model_sha256"] != DIGEST or data["translator_sha256"] != FILES["model.bin"] or
                len(set(r["id"] for r in data["rows"])) != 7 or len(data["rows"]) != 7):
            raise ValueError("Invalid paired replay")
        for key in ("first_source_ms", "first_target_ms"):
            print(key, round(median(r[key] for r in data["rows"]), 1), flush=True)
    else:
        if (data["model_sha256"] != FILES["model.bin"] or data["pass"] != number or
                [r["context"] for r in data["runs"]] != ([False, True] if number % 2 else [True, False])):
            raise ValueError("Invalid context comparison")
        for result in data["runs"]:
            print("Context", result["context"], len(result["finals"]), "settled lines",
                  round(median(i["cc_ms"] for i in result["inputs"]), 2), "ms median CC", flush=True)
    data.update(start=start, stop=stop)
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--ct2", type=Path, default=ROOT / "build/quest-models" / MODEL)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--skip-stage", action="store_true")
    parser.add_argument("--passes", type=int, choices=range(0, 7), default=2)
    parser.add_argument("--combined", action="store_true", help="Also run paced audio staged by android_replay.py")
    args = parser.parse_args()
    if not args.passes and not args.combined:
        parser.error("Select a comparison or --combined")
    device = [args.adb, "-s", args.serial]
    args.out.mkdir(exist_ok=False, parents=True)
    if not args.skip_stage:
        stage(device, list(inputs(args.ct2)))
    def save(name, data):
        (args.out / f"{name}.json").write_text(json.dumps(data, indent=2, ensure_ascii=False,
                                                        allow_nan=False) + "\n", encoding="utf8")
    for number in range(1, args.passes + 1):
        save(f"context-{number}", run(device, False, number))
    if args.combined:
        save("combined", run(device, True, 1))


if __name__ == "__main__":
    main()
