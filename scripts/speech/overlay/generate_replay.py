"""Build an offline bilingual replay of Hearth's measured Android overlay events.

Run fixtures.py --hearth-only in scripts/speech/hex-compare once to prepare
the local, normalized FLEURS recordings. Pass a combined.json file from
translation_replay.py --combined to show a different run of this suite.
"""
import argparse
from array import array
import base64
import csv
import hashlib
import io
import json
from math import ceil, isfinite
from pathlib import Path
import sys
import wave

from android_replay import DIGEST, MANIFEST_SHA, REFERENCES, ROOT
from translation_replay import FILES, MODEL

DEFAULT = ROOT / "docs/benchmarks/2026-12-29-android-overlay/data/parakeet-live.json"
WAVS = ROOT / "build/hex-match/corpus/wavs"
# Titles describe the reference audio. The viewer leaves the actual model output intact.
TITLES = {
    "fleurs-en-1994": "Learning Portuguese",
    "fleurs-en-1897": "The Atlantic coast",
    "fleurs-en-1682": "A parchment in storage",
    "fleurs-en-1677": "Dragonflies and mayflies",
    "fleurs-en-1958": "A city in contrast",
    "fleurs-en-1738": "A prehistoric predator",
    "fleurs-en-1747": "A tribute to Luna",
}


def recording(path, reference, end_ms):
    if not path.is_file():
        raise FileNotFoundError("Run python scripts/speech/hex-compare/fixtures.py --hearth-only first")
    raw = path.read_bytes()
    if hashlib.sha256(raw).hexdigest() != reference["sha256"]:
        raise ValueError(f"Audio digest mismatch for {path.name}")
    with wave.open(io.BytesIO(raw)) as wav:
        if wav.getparams()[:3] != (1, 2, 16000) or wav.getnframes() != int(reference["duration_ms"]) * 16:
            raise ValueError(f"Unexpected audio format or length for {path.name}")
        pcm = wav.readframes(wav.getnframes())
    # One media clock, even when recognition and translation finish after the last sample.
    pcm += bytes(max(0, ceil(end_ms * 16) * 2 - len(pcm)))
    output = io.BytesIO()
    with wave.open(output, "wb") as wav:
        wav.setparams((1, 2, 16000, 0, "NONE", ""))
        wav.writeframes(pcm)
    samples = array("h", pcm)
    if sys.byteorder != "little":
        samples.byteswap()
    width = ceil(len(samples) / 240)
    peaks = [max(map(abs, samples[i:i + width])) for i in range(0, len(samples), width)]
    return base64.b64encode(output.getvalue()).decode("ascii"), peaks


def checked_events(row):
    events = []
    last = 0
    for event in row["events"]:
        t = event["at_ms"]
        if not isfinite(t) or not last <= t <= 45000 or not isinstance(event["settled_source"], bool):
            raise ValueError("Invalid event timing or status")
        preview = event.get("preview_translation")
        if (not all(isinstance(event[k], str) for k in ("source", "translation")) or
                preview is not None and not isinstance(preview, str)):
            raise ValueError("Invalid caption text")
        # A final source may still carry a provisional target while the translator catches up.
        settled = event["settled_source"]
        committed = event["translation"].strip() != ""
        target = event["translation"] if committed else preview or ""
        draft = bool(target.strip()) and (not settled or not committed)
        events.append([t, event["source"], target, settled, draft])
        last = t
    for i, key in ((1, "first_source_ms"), (2, "first_target_ms")):
        first = next((e[0] for e in events if e[i].strip()), None)
        if first is None or first != row[key]:
            raise ValueError(f"Missing or inconsistent {key}")
    return events


def prepare(run):
    if (run["model_sha256"], run["translator"], run["translator_sha256"]) != (DIGEST, MODEL, FILES["model.bin"]):
        raise ValueError("Expected Parakeet 110M and SMaLL-100 INT8")
    if hashlib.sha256(REFERENCES.read_bytes().replace(b"\r\n", b"\n")).hexdigest() != MANIFEST_SHA:
        raise ValueError("The reference manifest has changed")
    with REFERENCES.open(encoding="utf8", newline="") as file:
        refs = {r["id"]: r for r in csv.DictReader(file, delimiter="\t")}
    rows = {r["id"]: r for r in run["rows"]}
    if len(rows) != len(run["rows"]) or rows.keys() != refs.keys() or rows.keys() != TITLES.keys():
        raise ValueError("Expected each of the seven recordings once")
    clips = []
    for key, title in TITLES.items():
        ref, row = refs[key], rows[key]
        if row["audio_ms"] != int(ref["duration_ms"]):
            raise ValueError(f"Duration mismatch for {key}")
        events = checked_events(row)
        duration = max(row["audio_ms"], events[-1][0])
        audio, peaks = recording(WAVS / f"{key}.wav", ref, duration)
        clips.append(dict(title=title, id=key, reference=ref["reference"], audio=audio, peaks=peaks,
                          duration=duration, events=events, source=row["source"], target=row["translation"],
                          first=[row["first_source_ms"], row["first_target_ms"]]))
    return dict(device=run["device"], clips=clips)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("combined", type=Path, nargs="?", default=DEFAULT)
    parser.add_argument("--out", type=Path, default=ROOT / "build/overlay/hearth-replay.html")
    args = parser.parse_args()
    if args.out.suffix.lower() != ".html":
        parser.error("--out must be an HTML file")
    data = prepare(json.loads(args.combined.read_bytes()))
    template = Path(__file__).with_name("replay_template.html").read_text(encoding="utf8")
    payload = json.dumps(data, separators=(",", ":"), allow_nan=False).replace("<", r"\u003c")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(template.replace("/*REPLAY_DATA*/", payload), encoding="utf8")
    print(f"{args.out} ({len(data['clips'])} clips, {sum(len(c['events']) for c in data['clips'])} events)")


if __name__ == "__main__":
    main()
