"""Fetch verified, standalone Russian GigaAM and multilingual Canary comparison weights."""
import argparse
import hashlib
from pathlib import Path
import tempfile
import urllib.request


DEST = Path(__file__).resolve().parents[4] / "build/alternatives/gigaam/models"

# GGUF exports by handy-computer, with LFS size and SHA-256 pinned at each revision.
MODELS = {
    "ctc": ("gigaam-v3-e2e-ctc", "59717de63d50dd9dd93b3249da6ad3f2f1c4ad6b",
            272151136, "9ccce4750dc813a493d96ca15ee251712bedec15ac9a02fa3d2bd732f08ae5eb"),
    "canary": ("canary-180m-flash", "8b01fc77ac169a0a05c5c0332bbfe54acf65c26f",
               218447648, "f942ab746040b531a29ab78ca3afc8dc9564efd8e4c942b5541e53644be9c408"),
    "rnnt": ("gigaam-v3-e2e-rnnt", "3efd5b39882ceadca5570a8fb9fa1a2c801d6d6d",
             273724832, "78d63b47723b7f8d78c6113a6ef983b5a86e2a86f6c273e1f5cb6967b1c4467a"),
}


def verify(path, size, digest):
    if path.stat().st_size != size:
        raise ValueError(f"{path.name} has the wrong size")
    with path.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != digest:
            raise ValueError(f"{path.name} failed SHA-256 verification")


def fetch(key, output, offline):
    family, revision, size, digest = MODELS[key]
    path = output / f"{family}-Q8_0.gguf"
    if path.exists() or offline:
        verify(path, size, digest)
    else:
        url = f"https://huggingface.co/handy-computer/{family}-gguf/resolve/{revision}/{path.name}"
        with tempfile.TemporaryDirectory(dir=output) as temp:
            staged = Path(temp) / path.name
            with urllib.request.urlopen(url, timeout=120) as src, staged.open("xb") as dst:
                while chunk := src.read(1024 * 1024):
                    if dst.tell() + len(chunk) > size:
                        raise ValueError("Oversized GGUF download")
                    dst.write(chunk)
            verify(staged, size, digest)
            staged.replace(path)
    print(f"{digest}  {path}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("models", nargs="+", choices=MODELS)
    parser.add_argument("--verify-only", action="store_true")
    parser.add_argument("--output", type=Path, default=DEST)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    for model in args.models:
        fetch(model, args.output, args.verify_only)
