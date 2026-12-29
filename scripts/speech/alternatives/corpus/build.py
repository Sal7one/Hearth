#!/usr/bin/env python3
"""Build disjoint, aligned five-language speech comparisons from pinned FLEURS test data."""
import argparse
import csv
import hashlib
import io
import json
import struct
import tarfile
import urllib.request
import wave
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[4]
ASSETS = ROOT / "app/src/main/assets/benchmark"
OUT = ROOT / "build/alternatives/corpus"
REVISION = "70bb2e84b976b7e960aa89f1c648e09c59f894dd"
BASE = f"https://huggingface.co/datasets/google/fleurs/resolve/{REVISION}/data"
# Locale, byte length and SHA-256 from the publisher's LFS objects, audio/test.tar.gz.
ARCHIVES = {
    "es": ("es_419", 582112372, "981802f6c828fd214fcf8bfc1036d80c9184b6eeb5650b3f7882f8affec046c9"),
    "ru": ("ru_ru", 433142634, "8a0d6a0d23c3421f50c575bcf65d875cd19dadae2f7cabb415024f81b65178b1"),
    "en": ("en_us", 289851356, "d9c2e37b41aacd41bc283554a0a82b5476b36887049774ecb2819dcaaa55a356"),
    "ar": ("ar_eg", 243532527, "787dc348725c0924ff58c8e379d4ef41a7e488dc2ab2990a0eba4a063856edb1"),
    "zh": ("cmn_hans_cn", 525346466, "09d19ad18f5d7e91076880807e866cd16abd924c7052b55f71cdae91714fc166"),
}
SPANISH_METADATA = "d107a93a4f54a18ac25cd470bb4cdadce14fb075b0c1d1542258e274d209ec09"


def cached(path, url, digest, download, size=None):
    candidate = path
    if not path.exists():
        if not download:
            raise FileNotFoundError(f"Missing {path}. Use --download to fetch the public test set.")
        candidate = path.with_name(path.name + ".part")
        with urllib.request.urlopen(url, timeout=180) as response, candidate.open("wb") as out:
            while block := response.read(1024 * 1024):
                out.write(block)
                if out.tell() > (size or 4 * 1024 * 1024):
                    raise ValueError(f"Oversized {url}")
    with candidate.open("rb") as stream:
        if (size and candidate.stat().st_size != size) or hashlib.file_digest(stream, "sha256").hexdigest() != digest:
            raise ValueError(f"Unexpected length or checksum for {candidate}")
    if candidate != path:
        candidate.replace(path)
    return path


def metadata(path):
    rows = {}
    with path.open(encoding="utf-8", newline="") as stream:
        for sid, name, _, ref, _, samples, _ in csv.reader(stream, delimiter="\t", quoting=csv.QUOTE_NONE):
            frames = int(samples)
            if 16000 <= frames <= 18 * 16000 and sid.isdecimal() and ref.strip():
                # One recording per sentence. Break ties the same way as Hearth's bundled suite.
                row = frames, name, ref
                if sid not in rows or row < rows[sid]:
                    rows[sid] = row
    return rows


def choose(rows, excluded):
    shared = set.intersection(*(set(table) for table in rows.values())) - excluded
    ranked = sorted(shared, key=lambda sid: hashlib.sha256(("hearth-alternatives-v1:" + sid).encode()).digest())
    pilot = [sid for sid in ranked if max(t[sid][0] for t in rows.values()) <= 10 * 16000][:8]
    heldout = [sid for sid in ranked if sid not in pilot][:100]
    if len(pilot) != 8 or len(heldout) != 100:
        raise ValueError("Insufficient aligned recordings")
    return {"pilot": pilot, "heldout": heldout}


def pcm_wave(data, frames):
    # The pinned archives contain mono 16 kHz float WAVs with fmt, fact and data chunks.
    if (len(data) != 58 + frames * 4 or data[:4] != b"RIFF" or data[8:16] != b"WAVEfmt "
            or struct.unpack_from("<IHHIIHH", data, 16) != (18, 3, 1, 16000, 64000, 4, 32)
            or data[50:54] != b"data" or struct.unpack_from("<I", data, 54)[0] != frames * 4):
        raise ValueError("Unexpected FLEURS WAV header or duration")
    samples = np.frombuffer(data, dtype="<f4", offset=58)
    if not np.isfinite(samples).all():
        raise ValueError("Non-finite input audio")
    pcm = np.rint(samples * 32768.0).clip(-32768, 32767).astype(np.int32)
    peak = int(np.abs(pcm).max()) / 32768.0
    if 0.0001 <= peak <= 0.5:
        pcm = pcm * 0.9 / peak
    sink = io.BytesIO()
    with wave.open(sink, "wb") as out:
        out.setparams((1, 2, 16000, 0, "NONE", "not compressed"))
        out.writeframes(pcm.astype("<i2").tobytes())
    return sink.getvalue()


def build(code, table, sets, archive, out):
    remaining = {table[sid][1]: sid for ids in sets.values() for sid in ids}
    audio = {}
    with tarfile.open(archive, mode="r|gz") as tar:
        for item in tar:
            name = item.name.removeprefix("test/")
            if name not in remaining:
                continue
            sid = remaining.pop(name)
            if not item.isfile() or item.size > 2 * 1024 * 1024:
                raise ValueError(f"Invalid recording {item.name}")
            audio[sid] = pcm_wave(tar.extractfile(item).read(), table[sid][0])
            if not remaining:
                break
    if remaining:
        raise ValueError(f"Missing recordings in {archive}: {remaining}")
    for split, ids in sets.items():
        folder = out / split / code
        wavs = folder / "wavs"
        wavs.mkdir(parents=True, exist_ok=True)
        order = []
        total = 0
        manifest = folder / "manifest.tsv"
        with manifest.open("w", encoding="utf-8", newline="") as stream:
            writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
            writer.writerow(["id", "language", "duration_ms", "reference", "sha256"])
            for sid in ids:
                key = f"fleurs-{code}-{sid}"
                frames, _, ref = table[sid]
                total += frames
                (wavs / f"{key}.wav").write_bytes(audio[sid])
                (wavs / f"{key}.txt").write_bytes((ref + "\n").encode("utf-8"))
                order.append(f"{key}\t{code}\n")
                writer.writerow([key, code, frames / 16, ref, hashlib.sha256(audio[sid]).hexdigest()])
        (folder / "order.tsv").write_bytes("".join(order).encode())
        (folder / "LICENSE.txt").write_bytes((ASSETS / "LICENSE.txt").read_bytes() +
            b"Subset selected for Hearth alternatives. PCM rounded to nearest, then low peaks in [0.0001, 0.5] raised to 0.9.\n")
        print(split, code, len(ids), f"{total/16000:.2f}s", hashlib.sha256(manifest.read_bytes()).hexdigest(), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--download", action="store_true", help="Fetch missing pinned FLEURS test files")
    parser.add_argument("--languages", nargs="+", choices=ARCHIVES, default=list(ARCHIVES))
    args = parser.parse_args()
    suite = json.loads((ASSETS / "benchmark-suite.json").read_bytes())
    if suite["revision"] != REVISION or suite["license"] != "CC-BY-4.0":
        raise ValueError("Review FLEURS source and license before updating the corpus")
    hashes = {**suite["metadataSha256"], "es": SPANISH_METADATA}
    OUT.mkdir(parents=True, exist_ok=True)
    rows = {}
    for code, (tag, _, _) in ARCHIVES.items():
        table = cached(OUT / (tag + ".tsv"), f"{BASE}/{tag}/test.tsv", hashes[code], args.download)
        rows[code] = metadata(table)
    excluded = {case["publisherSentenceId"] for case in suite["cases"] if case.get("audio")}
    excluded.add("1764")  # Earlier Spanish diagnostic.
    sets = choose(rows, excluded)
    for code in args.languages:
        tag, size, digest = ARCHIVES[code]
        archive = cached(OUT / (tag + ".tar.gz"), f"{BASE}/{tag}/audio/test.tar.gz", digest, args.download, size)
        build(code, rows[code], sets, archive, OUT)


if __name__ == "__main__":
    main()
