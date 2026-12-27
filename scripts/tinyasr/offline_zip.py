#!/usr/bin/env python3
"""Make an Android offline import ZIP from the two original TinyASR downloads."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]


def make_zip(pack, vad, directory, destination):
    members = {}
    for part in [pack["model"], vad]:
        name = part["filename"]
        path = directory / name
        if path.stat().st_size != part["bytes"]:
            raise ValueError(f"Unexpected size for {name}")
        data = path.read_bytes()
        if hashlib.sha256(data).hexdigest() != part["sha256"]:
            raise ValueError(f"Checksum mismatch for {name}")
        members[name] = data
    destination.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(destination, "x") as archive:
        for name, data in members.items():
            archive.writestr(name, data)
    print(destination)


if __name__ == "__main__":
    catalog = json.loads((ROOT / "docs/models/tinyasr.json").read_text(encoding="utf-8"))
    packs = {pack["slug"]: pack for pack in catalog["packs"]}
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("slug", choices=packs)
    parser.add_argument("--models", type=Path, default=ROOT / "build/tinyasr/models")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    selected = packs[args.slug]
    target = args.output or ROOT / "build/tinyasr" / (selected["id"] + ".zip")
    make_zip(selected, catalog["vad"], args.models, target)
