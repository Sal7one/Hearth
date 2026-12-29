#!/usr/bin/env python3
"""Check native Linux comparator builds on public WAV data. No device or network access."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess
import tempfile

from build import MODELS, WORK, digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bin_dir", type=Path, help="CMake build directory on the host")
    args = parser.parse_args()
    paths = {}
    for key, (name, size, sha) in MODELS.items():
        path = WORK / name
        if path.stat().st_size != size or digest(path) != sha:
            raise SystemExit(f"Unverified model {name}")
        paths[key] = path
    with tempfile.TemporaryDirectory() as work:
        directory = Path(work)
        (directory / "wavs").mkdir()
        clip = "fleurs-en-1994"
        shutil.copyfile(WORK.parents[1] / f"hex-match/corpus/wavs/{clip}.wav", directory / "wavs/clip.wav")
        order = directory / "order.tsv"
        order.write_text("clip\ten\n" * 2, encoding="ascii")

        def run(key, mode, paced=False, fails=False):
            exe = args.bin_dir.resolve() / ("parakeetcpp-eou" if paced else "parakeetcpp-bench")
            result = subprocess.run([exe, paths[key], "4", order, mode], cwd=work, text=True,
                                    capture_output=True, timeout=90)
            if fails:
                if result.returncode != 1 or result.stdout or not result.stderr:
                    raise SystemExit(f"Expected a clean rejection for {mode}")
                return
            if result.returncode:
                raise SystemExit(result.stderr or f"Exit {result.returncode}")
            rows = result.stdout.splitlines()
            if len(rows) != 2:
                raise SystemExit(f"Expected two responses for {mode}")
            if paced:
                records = [json.loads(s) for s in rows]
                for item in records:
                    if not (0 < item["first_text_ms"] <= item["elapsed_ms"] and
                            item["elapsed_ms"] >= item["audio_ms"] + item["tail_ms"] - 1):
                        raise SystemExit("Invalid replay timing")
                    for event in item["events"]:
                        if event["kind"] not in ("eou", "eob") or not 0 <= event["at_ms"] <= item["elapsed_ms"]:
                            raise SystemExit("Invalid turn event")
                words = [r["text"] for r in records]
            else:
                words = [s.split("\t")[5] for s in rows]
            if words[0] != words[1] or "portuguese" not in words[0].lower():
                raise SystemExit(f"Unexpected transcript or reset failure for {mode}")
            print(f"{mode} reset and transcript PASS", flush=True)

        run("110m", "tdt")
        run("110m", "ctc")
        run("eou", "stream")
        run("eou", "1200", paced=True)
        run("110m", "stream", fails=True)
        run("eou", "999", paced=True, fails=True)
        order.write_text("../clip\ten\n", encoding="ascii")
        run("110m", "tdt", fails=True)
        print("Rejected invalid mode, tail and clip ID")


if __name__ == "__main__":
    main()
