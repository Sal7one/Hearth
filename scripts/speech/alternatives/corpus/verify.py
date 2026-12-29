#!/usr/bin/env python3
"""Verify benchmark subsets without importing NumPy or using the network."""
import argparse
import csv
import hashlib
import importlib.util
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
CORPUS = ROOT / "build/alternatives/corpus"
SPEC = importlib.util.spec_from_file_location("hex_score", HERE.parents[1] / "hex-compare/score.py")
score = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(score)

# Each manifest pins ordered sentence IDs, durations, references and hashes of the final WAV bytes.
SHA256 = {
    "pilot": {
        "en": "1bb0b42e2742ec628101d46a7a76b5f6bfbdd6af89ec2e93c44e3bcf36770767",
        "es": "ba3e64da3d2c2a11d967b126dfa80f828811fd28a7a5d43783bddc147a7cf497",
        "ar": "eecd3ed4436f818853972aa26a1dea24ca5ad68c5a23ebcaf2f74a002cc57451",
        "ru": "90230299af2650243ce9e1018fcd88a293e49cba8e976cd9977186ba4c9d0680",
        "zh": "00c8792f2993cf801ecda5381b0d8a4e02046325a9e72b2ee4abafa1c261cb33",
    },
    "heldout": {
        "en": "cc5b1b49d517ec67f7a5a941a1662ded6bf53df8ccda6051cc99e71aaf538335",
        "es": "1a724ce813f202b200d0964d63fc8df308012a90cf4a8fa6ed7123208f81857a",
        "ar": "e3989200f00044d0022a9035955920dff961d4e25bb889b99f90dffa8a6c6a1e",
        "ru": "a89ff7862718a0332bceb5050b75b8b5333cdca37026e608a79210aac479ba96",
        "zh": "3f441a8a638d6974910f7b6100fea38ad6ecaf338dca90a0b095c86004e09adc",
    },
}


def verify(folder, digest):
    manifest = folder / "manifest.tsv"
    if hashlib.sha256(manifest.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Unexpected reference set in {manifest}")
    clips = score.corpus(manifest, verify=True)
    with manifest.open(encoding="utf-8", newline="") as stream:
        rows = list(csv.DictReader(stream, delimiter="\t"))
    order = [f"{row['id']}\t{row['language']}" for row in rows]
    if (folder / "order.tsv").read_text(encoding="utf-8").splitlines() != order:
        raise ValueError(f"Replay order mismatch in {folder}")
    for row in rows:
        path = folder / "wavs" / (row["id"] + ".wav")
        if path.stat().st_size != 44 + 32 * float(row["duration_ms"]):
            raise ValueError(f"Noncanonical WAV length in {path}")
        if path.with_suffix(".txt").read_text(encoding="utf-8") != row["reference"] + "\n":
            raise ValueError(f"Reference mismatch for {path}")
    print(folder.parent.name, folder.name, len(clips), "PASS")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--languages", nargs="+", choices=SHA256["pilot"], default=list(SHA256["pilot"]))
    args = parser.parse_args()
    for language in args.languages:
        for part, pins in SHA256.items():
            verify(CORPUS / part / language, pins[language])
