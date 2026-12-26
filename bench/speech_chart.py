"""Draw the two-pass English FLEURS chart from speech_report.py's CSV, offline."""
import argparse
import csv
import math
from dataclasses import dataclass
from html import escape
from pathlib import Path

from speech_report import BASELINES

AUDIO = 55.96
INK, PEACH, MINT, LILAC = "#101118", "#ffad76", "#79e6ce", "#beb3ff"
WHITE, MUTED, TRACK = "#f6f5fc", "#b7bacd", "#303343"
FOCUS = {"cohere-transcribe-2.0-nano", "nemotron-3.5-asr-0.6b", "phonon-2.5"}
NAMES = {
    "whisper-tiny-q5_1": "Whisper Tiny",
    "whisper-large-v3-turbo-q5_0": "Whisper Large v3 Turbo",
    "nemotron-3.5-asr-0.6b": "Nemotron 3.5 ASR",
    "transcribepsy-250m-eu-sub-q8": "TranscribePsy 250M",
    "cohere-transcribe-2.0-nano": "Cohere Transcribe 2 Nano",
    "fun-asr-mlt-nano-2512": "Fun-ASR MLT Nano",
    "voxtral-mini-4b-realtime-2602": "Voxtral Mini Realtime",
    "owsm-v4-base-102m": "OWSM v4 Base",
    "audar-asr-v1-flash": "Audar V1 Flash",
    "cohere-transcribe-arabic-07-2026": "Cohere Transcribe Arabic",
    "phonon-2": "Phonon 2",
    "phonon-2.5": "Phonon 2.5",
    "moonshine-tiny-en-v2": "Moonshine Tiny EN",
    "omnilingual-ctc-300m-v2-int8": "Omnilingual CTC 300M",
    "qwen3-asr-0.6b": "Qwen3-ASR 0.6B",
    "vosk-small-en-us-0.15": "Vosk Small EN",
}


@dataclass(frozen=True)
class Entry:
    model: str
    seconds: float
    wer: float
    repeat: float
    stable: bool


def select(records):
    """Mirror the report's recommended setting, falling back only to each model's baseline."""
    choices = {}
    for row in records:
        if row["status"] != "ok":
            continue
        model = row["model"]
        recommended = row["recommended"] == "True"
        if not recommended and row["config"] != BASELINES[model]:
            continue
        if row["attempts"] != "2" or row["clips"] != "7":
            raise ValueError(f"Expected two passes on seven clips for {model}")
        values = [float(row[key]) for key in ("seconds", "wer_pct", "second_wer_pct")]
        if values[0] <= 0 or not all(math.isfinite(x) and x >= 0 for x in values):
            raise ValueError(f"Invalid measurements for {model}")
        entry = Entry(model, *values, row["stable"] == "True" and values[1] == values[2])
        if model not in choices or recommended:
            choices[model] = entry
    if not choices:
        raise ValueError("No successful speech measurements")
    return sorted(choices.values(), key=lambda item: (item.seconds, item.model))


def ceiling(limit):
    """Round the end of each axis up, keeping its origin at zero even for slow models."""
    step = 10 ** (math.floor(math.log10(limit)) - 1)
    return int(math.ceil(limit / (step * 5)) * step * 5)


def chart(rows, device="Android"):
    tx, tw, wx, ww = 356, 417, 924, 174
    top, gap = 255, 56
    bottom = top + gap * len(rows)
    unstable = any(not row.stable for row in rows)
    height = bottom + (132 if unstable else 98)
    time_max = ceiling(max(AUDIO, rows[-1].seconds))
    wer_max = ceiling(max(10, *(max(row.wer, row.repeat) for row in rows)))
    marker = tx + tw * AUDIO / time_max
    title = f"Speech recognition on {device}"
    parts = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="1260" height="{height}" viewBox="0 0 1260 {height}" '
        'role="img" aria-labelledby="title description" font-family="Segoe UI,Arial,sans-serif">',
        f'<title id="title">{escape(title)}</title>',
        '<desc id="description">Time and word error rate for seven English clips, fastest first. '
        'The dashed line marks the duration of the audio. Both axes start at zero.</desc>',
        f'<rect width="1260" height="{height}" rx="28" fill="{INK}"/>',
    ]

    def text(x, y, value, size=20, color=WHITE, weight=400, align="start"):
        parts.append(f'<text x="{x:g}" y="{y}" text-anchor="{align}" fill="{color}" font-size="{size}" '
                     f'font-weight="{weight}">{escape(str(value))}</text>')

    def rect(x, y, width, h, color, radius=0):
        parts.append(f'<rect x="{x}" y="{y}" width="{width:.3f}" height="{h}" rx="{radius}" fill="{color}"/>')

    for i, h in enumerate([13, 25, 34, 19, 11]):
        rect(44 + 9 * i, 48 - h / 2, 6, h, PEACH, 3)
    rect(71, 29, 6, 6, MINT, 3)
    text(102, 55, "HEARTH BENCH", 19, PEACH, 700)
    count = "1 MODEL" if len(rows) == 1 else f"{len(rows)} MODELS"
    text(1216, 55, f"{count}   /   2 PASSES", 18, MUTED, 600, "end")
    text(42, 113, title, 42, WHITE, 700)
    text(44, 150, f"7 English FLEURS clips   ·   {AUDIO} s of audio   ·   Lower is better for both measures", 21, MUTED)
    rect(44, 176, 1172, 1, TRACK)
    text(44, 213, "MODEL", 17, MUTED, 700)
    text(tx, 213, "PROCESSING TIME", 17, MINT, 700)
    text(wx, 213, "WORD ERROR RATE", 17, LILAC, 700)
    for x, width, limit in [(tx, tw, f"{time_max} s"), (wx, ww, f"{wer_max}%")]:
        text(x, 242, "0", 16, MUTED)
        text(x + width, 242, limit, 16, MUTED, 400, "end")
    label = min(tx + tw - 139, max(tx + 103, marker))
    text(label, 242, f"Real time · {AUDIO} s", 16, PEACH, 600, "middle")
    parts.append(f'<path d="M{label:g} 248 L{marker:.2f} {top + 5}" stroke="{PEACH}" fill="none"/>')

    for index, row in enumerate(rows):
        y = top + gap * index + gap // 2
        focus = row.model in FOCUS
        if focus:
            rect(27, y - 25, 1206, 50, "#28232a", 10)
            rect(27, y - 15, 4, 30, PEACH, 2)
        text(44, y + 7, NAMES[row.model] + ("" if row.stable else " *"), 21,
             PEACH if focus else WHITE, 700 if focus else 500)
        rect(tx, y - 7, tw, 14, TRACK, 4)
        rect(tx, y - 7, tw * row.seconds / time_max, 14, MINT, 4)
        text(885, y + 7, f"{row.seconds:.2f} s", 21, WHITE, 600, "end")
        errors = [(y, row.wer, LILAC)] if row.wer == row.repeat else [
            (y - 11, row.wer, LILAC), (y + 11, row.repeat, PEACH)]
        for cy, rate, tint in errors:
            rect(wx, cy - 5, ww, 10, TRACK, 3)
            rect(wx, cy - 5, ww * rate / wer_max, 10, tint, 3)
            text(1216, cy + 7, f"{rate:.1f}%", 20, tint, 600, "end")

    parts.append(f'<path d="M{marker:.2f} {top + 5} V{bottom}" stroke="{PEACH}" stroke-width="2" '
                 'stroke-dasharray="5 5"/>')
    rect(44, bottom + 9, 1172, 1, TRACK)
    text(44, bottom + 45, "Highlighted models", 18, PEACH, 600)
    text(229, bottom + 45, "·   Guide picks for different language and streaming needs.", 18, MUTED)
    text(44, bottom + 73, "Each row uses the recommended setting or the standard build. Timing excludes loading and warm-up.", 18, MUTED)
    if unstable:
        text(44, bottom + 101, "* Text changed on repeat. Where error rates differ, the first pass appears above the second.", 18, PEACH)
    return "\n".join([*parts, "</svg>", ""])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("svg", type=Path)
    parser.add_argument("--device", default="Android", help="phone name to include in the title")
    args = parser.parse_args()
    if args.csv.resolve() == args.svg.resolve() or args.svg.suffix.lower() != ".svg":
        parser.error("Choose a separate .svg file for the chart")
    try:
        with args.csv.open(encoding="utf-8-sig", newline="") as source:
            rows = select(csv.DictReader(source))
        args.svg.write_text(chart(rows, args.device), encoding="utf-8", newline="\n")
    except (OSError, ValueError, KeyError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
