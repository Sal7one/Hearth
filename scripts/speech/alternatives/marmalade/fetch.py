"""Stage pinned ARM64 models for Marmalade's Android benchmark. Python 3.11+, curl."""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
WORK = HERE.parents[3] / "build/alternatives/marmalade"
MODELS = json.loads((HERE / "files.json").read_text(encoding="utf-8"))


def matches(path, spec):
    if not path.is_file() or path.stat().st_size != spec["bytes"]:
        return False
    with path.open("rb") as data:
        return hashlib.file_digest(data, "sha256").hexdigest() == spec["sha256"]


def fetch_range(url, path, start, end):
    subprocess.run(["curl", "--fail", "--silent", "--show-error", "--location", "--proto", "=https",
                    "--retry", "3", "--connect-timeout", "30", "--max-time", "600",
                    "--range", f"{start}-{end - 1}", "--output", str(path), url], check=True)
    if path.stat().st_size != end - start:
        raise RuntimeError(f"Unexpected length from {url} at {start}")
    return path


def fetch(path, spec, workers=4):
    if matches(path, spec):
        return
    if path.exists():
        raise RuntimeError(f"Unverified existing file: {path}")
    path.parent.mkdir(parents=True, exist_ok=True)
    url, size = spec["url"], spec["bytes"]
    step = 8 * 1024 * 1024
    print(f"Fetching {url} ({size:,} bytes)", flush=True)
    with tempfile.TemporaryDirectory(dir=path.parent) as tmp:
        chunks = {}
        with ThreadPoolExecutor(max_workers=workers) as pool:
            for start in range(0, size, step):
                end = min(start + step, size)
                task = pool.submit(fetch_range, url, Path(tmp) / str(start), start, end)
                chunks[task] = start
            staged = Path(tmp) / "staged"
            with staged.open("wb") as target:
                for task in as_completed(chunks):
                    chunk = task.result()
                    target.seek(chunks[task])
                    target.write(chunk.read_bytes())
                    chunk.unlink()
        if not matches(staged, spec):
            raise RuntimeError(f"SHA-256 verification failed for {url}")
        staged.replace(path)
        print(f"Verified {path.name}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("engines", nargs="+", choices=list(MODELS))
    parser.add_argument("--workers", type=int, default=4, choices=range(1, 13))
    args = parser.parse_args()
    for model in args.engines:
        for name, spec in MODELS[model].items():
            fetch(WORK / "models" / model / name, spec, args.workers)
        print(f"{model} verified.", flush=True)


if __name__ == "__main__":
    main()
