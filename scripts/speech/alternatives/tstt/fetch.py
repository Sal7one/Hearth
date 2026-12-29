#!/usr/bin/env python3
"""Fetch selected tstt v0.5.0 release assets with pinned model bytes and origin notices."""
import argparse
from hashlib import file_digest
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.request import urlopen

OUT = Path(__file__).resolve().parents[4] / "build/alternatives/tstt/models"
RELEASE = "https://github.com/spelabs-ai/tstt/releases/download/v0.5.0/"
ASSETS = {
    "SHA256SUMS": (744, "233d06fe51eb096161488c37effb41ec256fca0b6fa4d07ae2285eabc543fe4c"),
    "MODELS-LICENSE.txt": (1919, "10180409bfac4b8de797dd2d3268edf475b60a7655547ff96d73b58d68386c2d"),
    "tiny.q8.tstt": (13_939_686, "780722eb868f312ee1725bcd627de8b97627b54db12c932839c42935a83ad3fb"),
    "accurate.q8.tstt": (116_518_407, "2a817b96d9c9e134d413fbab0d6815bc95dd320a9bafb75f8d03434f04bfbc70"),
    "cohere_nano.q8.tstt": (445_565_308, "f0a4de440b240bf4703122749826814f3f21194d1568dac0f14887fcc48762fe"),
}


def verify(path: Path) -> None:
    size, expected = ASSETS[path.name]
    with path.open("rb") as stream:
        if path.stat().st_size != size or file_digest(stream, "sha256").hexdigest() != expected:
            raise ValueError(f"Unexpected length or SHA-256 for {path}")


def obtain(directory: Path, name: str) -> None:
    target = directory / name
    if target.exists():
        verify(target)
    else:
        with TemporaryDirectory(dir=directory) as staging:
            part = Path(staging) / name
            remaining = ASSETS[name][0]
            with urlopen(RELEASE + name, timeout=120) as response, part.open("wb") as out:
                while chunk := response.read(min(remaining + 1, 1 << 20)):
                    remaining -= len(chunk)
                    if remaining < 0:
                        raise ValueError(f"Oversized download for {name}")
                    out.write(chunk)
            verify(part)
            part.replace(target)
    print("Verified", target)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("models", nargs="+", choices=["tiny", "accurate", "cohere_nano"])
    parser.add_argument("--out", type=Path, default=OUT)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    for name in ["SHA256SUMS", "MODELS-LICENSE.txt", *(f"{model}.q8.tstt" for model in args.models)]:
        obtain(args.out, name)


if __name__ == "__main__":
    main()
