"""Pack per-clip measurements without duplicating transcripts or native pins."""
import argparse
import json
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1] / "hex-compare"))
from score import corpus, observations, summarize


def pack(raw):
    manifest = HERE.parents[3] / "docs/benchmarks/2026-12-28-hex/data/fleurs.tsv"
    clips = corpus(manifest, False)
    count = sum(len(ref) for _, ref in clips.values())
    audio = sum(duration for duration, _ in clips.values())
    groups = observations([raw], clips)
    if not groups:
        raise ValueError("No observations")
    engines = {}
    for label, runs in sorted(groups.items()):
        name = label[1]
        if not name.startswith(("hearth-", "openwhisper-")):
            raise ValueError(f"Unexpected recognizer {name}")
        numbers = sorted(runs)
        if numbers != list(range(1, len(numbers) + 1)) or len(numbers) % 2:
            raise ValueError("Expected two complete blocks")
        summary = summarize(label, runs, clips, audio, count, "decode", "hearth")
        rows = [r for i in numbers for r in runs[i].values()]
        data = {}
        for key in ("model_sha256", "library_sha256", "revision", "threads_requested", "execution"):
            values = {r[key] for r in rows}
            if len(values) != 1:
                raise ValueError(f"{name} changed {key}")
            data[key] = values.pop()
        data["sum_clip_medians_ms"] = round(summary["total_ms"], 3)
        data["edits_by_run"] = summary["edits_by_run"]
        data["round_ms"] = [round(v, 3) for v in summary["round_ms"]]
        data["blocks"] = [
            {k: next(iter(runs[i].values()))[k] for k in ("order", "load_ms", "warmup_ms")}
            for i in (1, 1 + len(numbers) // 2)
        ]
        data["clips"] = {}
        for clip in clips:
            text = [runs[i][clip]["text"] for i in numbers]
            data["clips"][clip] = dict(ms=[runs[i][clip]["ms"] for i in numbers],
                                       text=text[0] if len(set(text)) == 1 else text)
        engines[name] = data
    for name, data in engines.items():
        for prefix in ("hearth", "openwhisper"):
            other = engines.get(prefix + "-" + name.split("-", 1)[1])
            if not other or other["model_sha256"] != data["model_sha256"] or len(other["round_ms"]) != len(data["round_ms"]):
                raise ValueError(f"Missing matched comparison for {name}")
    return dict(reference_words=count, audio_ms=audio, engines=engines)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    result = pack(args.input)
    with args.output.open("x", encoding="utf-8", newline="\n") as target:
        print(json.dumps(result, ensure_ascii=False, indent=2), file=target)
