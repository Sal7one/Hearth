"""Export only the approved English reference clips from the Samsung production checks.

The event files omit local paths, device identifiers, raw debug logs, unrelated
diagnostics and warm-ups. Re-score each with ../score.py and the corresponding
manifest. See README.md for the staged device commands.
"""
import argparse
import csv
import json
from pathlib import Path

# Process order in each block. Preserve the actual AB / BA order in the data.
PAIRS = ("hearth-prod-110", "hearth-prod-unified")
WHISPER = ("hearth-small", "hearth-small-window")
RUNS = (
    ("production-small", ("hearth-nano8",), 4000),  # Window pilot excluded.
    ("production-para", PAIRS, 4000),
    ("production-ab", WHISPER, None),
    ("production-ba", WHISPER[::-1], None),
    ("production-15000", PAIRS, 15000),
    ("production-8000", PAIRS[::-1], 8000),
    ("production-6000", PAIRS, 6000),
    ("production-final-4000", PAIRS, 4000),
    ("production-final-12000", (*PAIRS[::-1], "hearth-nano8"), 12000),
)


def export(work, out):
    groups = {"fleurs": [], "jfk": []}
    expected = {}
    for suite, folder in (("fleurs", "corpus"), ("jfk", "hex-corpus")):
        with (work / folder / "manifest.tsv").open(encoding="utf-8-sig") as stream:
            expected[suite] = {row["id"] for row in csv.DictReader(stream, delimiter="\t")}
    clips = {"fleurs-en-" + str(n) for n in (1994, 1738, 1897, 1677, 1747, 1958, 1682)}
    if expected["jfk"] != {"hjfk"} or expected["fleurs"] != clips:
        raise ValueError("Expected seven English Hearth clips and one Hex diagnostic")

    for block, engines, window in RUNS:
        folder = work / "results" / block
        for engine in engines:
            meta = json.loads((folder / f"{engine}.meta.json").read_bytes())
            log = (folder / f"{engine}.log").read_text(encoding="utf-8")
            if meta["code"] or "threads_requested=4" not in log:
                raise ValueError(f"{block} {engine} did not complete with four threads")
            if window and f"window_ms={window}" not in log:
                raise ValueError("Unexpected window")
            if engine in PAIRS and "backend=parakeet revision=60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19" not in log:
                raise ValueError("Expected production Parakeet")
            if engine in WHISPER:
                digest = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"
                gated = f"Whisper window test sha256={digest}" in log
                if gated != (engine == "hearth-small-window") or "backend=whisper " not in log:
                    raise ValueError("Unexpected Whisper configuration")
            if engine == "hearth-nano8" and "backend=cohere_v2 " not in log:
                raise ValueError("Expected Hearth's Cohere v2 backend")
            rows = [json.loads(line) for line in (folder / f"{engine}.jsonl").read_bytes().splitlines()]
            warmups = [row["id"] for row in rows if row["run"] == 0]
            if warmups != ["fleurs-en-1994"]:
                raise ValueError("Expected one warm-up per process")
            rounds = (1, 2) if engine in PAIRS or window == 12000 else (1,)
            label = engine
            if engine in PAIRS and block.startswith("production-final-"):
                label += "-final"
            if window:
                label += f"-{window}ms"
            keys = {(suite, key, run) for suite, clips in expected.items()
                    if suite == "fleurs" or engine not in WHISPER for key in clips for run in rounds}
            for row in rows:
                if row["run"] == 0:
                    continue
                identity = (row["suite"], row["id"], row["run"])
                if identity not in keys or row["engine"] != engine or not row["text"].strip():
                    raise ValueError(f"Duplicate or unexpected result: {identity}")
                keys.remove(identity)
                item = {key: row[key] for key in ("id", "ms", "cpu_ms", "load_ms", "rss_kib", "text")}
                item.update(platform="Samsung SM-S908E", block=block, engine=label,
                            run=2 if block == "production-ba" else row["run"],
                            thermal_start=meta["start"]["thermal"], thermal_end=meta["end"]["thermal"],
                            battery_start_C=meta["start"]["battery_C"], battery_end_C=meta["end"]["battery_C"])
                groups[row["suite"]].append(item)
            if keys:
                raise ValueError(f"Incomplete measurements in {block} {engine}")

    out.mkdir(parents=True, exist_ok=True)
    for suite, rows in groups.items():
        path = out / f"production-android-{suite}.jsonl"
        path.write_bytes("".join(json.dumps(row, ensure_ascii=False, separators=(",", ":")) + "\n"
                                 for row in rows).encode("utf-8"))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work", type=Path, default=Path("build/hex-match"))
    parser.add_argument("--out", type=Path, default=Path("build/hex-match/report/data"))
    args = parser.parse_args()
    export(args.work, args.out)
