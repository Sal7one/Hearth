"""Reassemble the pinned Apache-2.0 Cohere Nano conversion published by tstt."""

from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import shutil
from tempfile import TemporaryDirectory
from urllib.request import urlopen


BASE = "https://tstt.spelabs.ai/models/"
MODEL = "cohere_nano.q4.tstt"
SIZE = 257_251_836
SHA256 = "6aa6585dd473c971d7029cbce13bf3293f885aee09c13f0fe8aa21b6093809ca"
MANIFEST_SHA256 = "3f5eeb447d312cec6ec14d85c0c44d34a845b911247c2dcb4480df21e456d39b"
OUT = Path(__file__).resolve().parents[4] / "build/alternatives/tstt-cohere"


def fetch(name: str, limit: int, digest: str) -> bytes:
    with urlopen(BASE + name, timeout=90) as response:
        data = response.read(limit + 1)
    if len(data) > limit or hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f"Unexpected contents for {name}")
    return data


def verify(path: Path):
    with path.open("rb") as file:
        if path.stat().st_size != SIZE or hashlib.file_digest(file, "sha256").hexdigest() != SHA256:
            raise ValueError(f"Wrong size or SHA-256 for {path}")


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    target = OUT / MODEL
    if target.exists():
        verify(target)
        print(f"Verified {target}")
        return
    manifest = json.loads(fetch(MODEL + ".json", 8192, MANIFEST_SHA256))
    parts = manifest["chunks"]
    if manifest["sha256"] != SHA256 or sum(p["bytes"] for p in parts) != SIZE:
        raise ValueError("Manifest does not describe the pinned model")
    with TemporaryDirectory(dir=OUT) as work:
        def download(index: int) -> Path:
            name = f"{MODEL}.part{index}"
            part = parts[index]
            if part["url"] != name:
                raise ValueError(f"Unexpected chunk name at index {index}")
            path = Path(work) / name
            path.write_bytes(fetch(name, part["bytes"], part["sha256"]))
            return path

        candidate = Path(work) / MODEL
        with ThreadPoolExecutor(max_workers=2) as workers, candidate.open("wb") as output:
            for path in workers.map(download, range(len(parts))):
                with path.open("rb") as chunk:
                    shutil.copyfileobj(chunk, output)
                path.unlink()
        verify(candidate)
        candidate.replace(target)
    print(f"Verified {target}")


if __name__ == "__main__":
    main()
