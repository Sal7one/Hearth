"""Fetch only the two speech.cpp Android benchmark exports, or check them offline."""
import argparse
import hashlib
from pathlib import Path
import subprocess
import tempfile
from typing import NamedTuple


OUTPUT = Path(__file__).resolve().parents[4] / "build/alternatives/speechcpp-models"


class Export(NamedTuple):
    repo: str
    revision: str
    filename: str
    size: int
    sha256: str


# nyosegawa/speech.cpp @ 94dd8f5fa0d622f88068a090306c3a88553d2dce, tools/catalog/catalog.json
MODELS = {
    "cohere": Export(
        "sakasegawa/cohere-transcribe-2.0-nano-GGUF",
        "4155e4a616703c5ca9c62e75b3fb73c12abaaecf",
        "cohere-transcribe-456M-v2.0-Q8_0.gguf", 493259520,
        "5c697c255404e2dfc006c96500d34db677f2c750172065f5ff1ff3ce982fc672",
    ),
    "nemotron": Export(
        "sakasegawa/nemotron-3.5-asr-streaming-0.6b-GGUF",
        "5f72d56237241c7618d141509aafc0aa7f041c73",
        "nemotron-3.5-asr-streaming-0.6B-Q8_0.gguf", 680722912,
        "31e92a211b3e7a2f13f050008472e756f15985fb2285adf6515b5d8b5c72a389",
    ),
}


def verify(path: Path, model: Export) -> None:
    if path.is_symlink() or not path.is_file() or path.stat().st_size != model.size:
        raise ValueError(f"Expected a regular {model.size}-byte file at {path}")
    with path.open("rb") as stream:
        actual = hashlib.file_digest(stream, "sha256").hexdigest()
    if actual != model.sha256:
        raise ValueError(f"Wrong SHA-256 for {path}, got {actual}")


def prepare(model: Export, offline: bool) -> None:
    path = OUTPUT / model.filename
    if offline or path.exists() or path.is_symlink():
        verify(path, model)
    else:
        OUTPUT.mkdir(parents=True, exist_ok=True)
        url = f"https://huggingface.co/{model.repo}/resolve/{model.revision}/{model.filename}"
        with tempfile.TemporaryDirectory(dir=OUTPUT) as work:
            partial = Path(work) / model.filename
            subprocess.run([
                "curl", "--disable", "--fail", "--location", "--proto", "=https",
                "--retry", "3", "--connect-timeout", "20", "--max-time", "1200",
                "--max-filesize", str(model.size), "--output", str(partial), url,
            ], check=True)
            verify(partial, model)
            partial.replace(path)
    print(f"{model.sha256}  {path}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", choices=MODELS, help="Default: both models")
    parser.add_argument("--verify-only", action="store_true", help="Never download missing files")
    args = parser.parse_args()
    try:
        for item in ([MODELS[args.model]] if args.model else MODELS.values()):
            prepare(item, args.verify_only)
    except (ValueError, OSError, subprocess.CalledProcessError) as exc:
        parser.exit(1, f"{exc}\n")
