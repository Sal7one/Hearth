"""Replay matched FLEURS 1746 with Nemotron and SMaLL-100 on an isolated FOSS Debug phone.

Build the five pilot folders as described in scripts/speech/alternatives/corpus/README.md.
Install a disposable pair of Debug APKs following scripts/speech/overlay/README.md.
Run with --serial SERIAL --nemo NEMOTRON.gguf --ct2 CT2_DIRECTORY --modes auto fixed
--out build/overlay-languages. Use --check-only for local input verification.

Timed rows each use a new session and a warm speech model. Auto also records a single
unpaced speech-only session across all five languages, separated by 1.5 s of silence.
Language mismatches or absent translations are observations. Fixed runs supply the
expected language explicitly and therefore do not demonstrate language detection.
"""
import argparse
import hashlib
import json
from pathlib import Path
import secrets
import time

from android_replay import ROOT, TARGET, PACKAGE, command, stage, replay
from android_smoke import MODELS
from translation_replay import inputs as ct2_inputs, FILES, MODEL


SUITE = "com.sal7one.transiber.caption.OverlayMultilingualReplayTest"
CLIPS = {
    "en": "925173d87c5e487be983a9fd9cbd78236a69d00c415a98d5eb2c68fd41b80fbb",
    "ru": "4b873a4e86121e27af502f33a3d31215ac4bf8207688788c63f8e218b61a249e",
    "ar": "629fa4fb61fec3096467c3caaf0cb22a1ecc9a0801da2f3864de762e262f0bd7",
    "es": "67d0fa6a3600890f06cb0769bd710f7ab2f0b15ccc15494de140a1294805e378",
    "zh": "6de6d3d2a93710769755bd9c4a29f34ee950eb7a1d25bc16d86d53ea71915436",
}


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
        yield from ct2_inputs(args.ct2)


def run(device, mode):
    def shell(cmd):
        return command(device, "shell", "-T", cmd)
    for _ in range(30):
        start = replay.thermal(shell)
        if start["thermal"] < 2 and start["battery_C"] < 40:
            break
        time.sleep(10)
    else:
        raise RuntimeError("Phone did not cool down")
    print("Five languages", mode, start, flush=True)
    token = secrets.token_hex(8)
    raw = command(device, "shell", "-T", "am", "instrument", "-w", "-r", "-e", "class", SUITE,
                  "-e", "overlayLanguages", mode, "-e", "token", token,
                  f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner", timeout=480)
    if ("OK (1 test)" not in raw or "INSTRUMENTATION_STATUS_CODE: 0" not in raw or
            "INSTRUMENTATION_STATUS_CODE: -" in raw):
        print(raw[-2600:])
        raise RuntimeError("Multilingual replay failed or was skipped")
    stop = replay.thermal(shell)
    if stop["thermal"] >= 3:
        raise RuntimeError("Severe thermal status")
    data = json.loads(shell(f"run-as {PACKAGE} cat {TARGET}/multilingual.json"))
    if (data.pop("token") != token or data["mode"] != mode or data["model_sha256"] != MODELS["nemo"][2]
            or data["translator_sha256"] != FILES["model.bin"] or data["translator"] != MODEL
            or [row["expected"] for row in data["rows"]] != list(CLIPS)):
        raise ValueError("Stale or incomplete replay")
    for row in data["rows"]:
        lang = row["expected"]
        if (row["source_setting"] != ("auto" if mode == "auto" else lang)
                or row["target"] != ("es" if lang == "en" else "en") or row["id"] != f"fleurs-{lang}-1746"):
            raise ValueError("Incorrect source or target")
        ids = [line["id"] for line in row["history"]]
        if len(ids) != len(set(ids)):
            raise ValueError("Duplicate history line")
        row["source_status"] = [line.get("language") for line in row["history"]]
        row["language_match"] = bool(ids) and all(code == lang for code in row["source_status"])
        row["translated_all"] = bool(ids) and all(line.get("translation") for line in row["history"])
        print(lang, "history languages", row["source_status"], "first CC / translation ms",
              row["first_source_ms"], row["first_target_ms"], "all translated", row["translated_all"], flush=True)
    if mode == "auto":
        probe = data["continuous_asr"]
        if [item["expected"] for item in probe["clips"]] != list(CLIPS):
            raise ValueError("Missing language transition")
        print("Continuous native finals", [e["language"] for e in probe["events"] if e["final"]])
    data.update(start=start, stop=stop)
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--nemo", type=Path, default=ROOT / "build/release-desktop-1.1.0/nemotron.gguf")
    parser.add_argument("--ct2", type=Path, default=ROOT / "build/quest-models" / MODEL)
    parser.add_argument("--pilot", type=Path, default=ROOT / "build/alternatives/corpus/pilot")
    parser.add_argument("--out", type=Path)
    parser.add_argument("--skip-ct2", action="store_true", help="Reuse translator staged by translation_replay.py")
    parser.add_argument("--skip-stage", action="store_true", help="Reuse all previously staged fixtures")
    parser.add_argument("--check-only", action="store_true")
    parser.add_argument("--modes", nargs="+", choices=("auto", "fixed"), default=["auto"])
    args = parser.parse_args()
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
        data = run(device, mode)
        (args.out / f"{mode}.json").write_text(json.dumps(data, indent=2, ensure_ascii=False,
                                                        allow_nan=False) + "\n", encoding="utf8")


if __name__ == "__main__":
    main()
