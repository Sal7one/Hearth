"""Replay matched Windows speech models through two pinned local file recognizers."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
WORK = ROOT / "build/alternatives/openwhisper"
HEX = ROOT / "scripts/speech/hex-compare"
sys.path.insert(0, str(HEX / "windows"))
sys.path.insert(0, str(HEX))
import run
import score

REV = "87d2dfb33bf2a405c84ec5f96388e32772580d65"
SOURCE = f"https://raw.githubusercontent.com/Knuckles92/OpenWhisper/{REV}/services/local_asr/"
PINS = {
    "models.json": "93677fc9c7dbd435fcbe5b2d7be7cb0b99fb9afb0b5e86d0faa51174e9e7f767",
    "transcribe_windows_runtime.json": "3180f0ca44b3d80c821f38627cf1872961634d3f4361e092bd1e4856c6b2ea01",
    "transcribe_engine.py": "dae6186c539a8e9d970e73eb6e2d52199ad4d11e32e019921486cc45cd1aa254",
    "catalog.py": "5f13519d1cb3cc116b1142def6a2be152ccf3cd78901dbdab0f9c2c2bb9051bd",
    "languages.py": "dfbd255c4366401603c9ee4b13ac894738f52d62c3a8b1b3e1ee305b54de9362",
    "recovery.py": "8517c85517c379a555fe92e6809dbb7d70e12348a2fb91083c83a510579edcea",
}
MODELS = {
    "parakeet-110m": "parakeet-110m-en",
    "cohere-nano-q8": "cohere-transcribe-2.0-nano",
    "parakeet-unified": "parakeet-unified-en",
}


def cache(name, url, digest, offline):
    path = WORK / name
    if not path.exists() and not offline:
        with urllib.request.urlopen(url, timeout=120) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f"Download mismatch for {name}")
        path.write_bytes(data)
    if run.digest(path) != digest:
        raise ValueError(f"Cached file mismatch for {name}")
    return path


def prepare(folder, offline):
    sources = folder / "services/local_asr"
    sources.mkdir(parents=True)
    for name, digest in PINS.items():
        shutil.copyfile(cache(name, SOURCE + name, digest, offline), sources / name)
    runtime = json.loads((sources / "transcribe_windows_runtime.json").read_bytes())
    for item in runtime["archives"]:
        archive = cache(item["name"], item["url"], item["sha256"], offline)
        if archive.stat().st_size != item["size_bytes"]:
            raise ValueError(f"Wrong size for {archive.name}")
        if item["extract"] == "zip":
            with zipfile.ZipFile(archive) as z:
                z.extractall(folder)
        else:
            with tarfile.open(archive) as tar:
                tar.extractall(folder, filter="data")
            (folder / item["root"]).rename(folder / "transcribe-native")
    return json.loads((sources / "models.json").read_bytes())


def openwhisper(folder, model, device, threads, clips, passes):
    cmd = [folder / "python.exe", "-B", HERE / "worker.py", model, device, str(threads), str(passes), *clips]
    result = subprocess.run(cmd, cwd=folder, text=True, capture_output=True, encoding="utf-8")
    if result.returncode:
        raise RuntimeError(f"OpenWhisper exited {result.returncode}: {result.stderr}")
    rows = json.loads(result.stdout)
    if [r["id"] for r in rows] != [clips[0].stem] + [c.stem for c in clips] * passes:
        raise ValueError("Unexpected OpenWhisper output order")
    if any(r["device"] != device for r in rows):
        raise ValueError("OpenWhisper used an unexpected device")
    return rows


def hearth(folder, key, model, device, threads, clips, native, passes):
    lib = "hearth_parakeet" + ("_vulkan" if device == "vulkan" else "")
    backend = "cohere_v2" if key == "cohere-nano-q8" else "parakeet"
    run.ENGINES[key] = (lib, backend, f"hearth_{backend}_file_backend_v1", device, model)
    args = argparse.Namespace(model=model, threads=threads, rounds=passes)
    cp = os.pathsep.join(map(str, (folder, ROOT / "desktop-runtime/build/classes/kotlin/main", run.APP / "*")))
    rows = list(run.benchmark(key, args, clips, cp, folder))
    if any(f"primary compute: {device} /" not in row["execution"] or
           row["library_sha256"] != native["files"][lib + ".dll"] for row in rows):
        raise ValueError("Unexpected Hearth native library or device")
    return rows


def compare(args, folder, output):
    catalog = prepare(folder, args.offline)
    native = json.loads((run.NATIVE / "manifest.json").read_bytes())
    libraries = ["hearth_desktop_backend_speech.dll", "hearth_parakeet.dll"]
    if "vulkan" in args.devices:
        libraries.append("hearth_parakeet_vulkan.dll")
    for dll in libraries:
        if run.digest(run.NATIVE / dll) != native["files"][dll]:
            raise ValueError(f"Manifest mismatch for {dll}")
    subprocess.run(["javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                    "-cp", str(run.APP / "*"), "-d", folder, run.HERE / "HearthBatch.java"], check=True)
    manifest = run.MATCH / "corpus/manifest.tsv"
    expected = ROOT / "docs/benchmarks/2026-12-28-hex/data/fleurs.tsv"
    if manifest.read_text(encoding="utf-8-sig") != expected.read_text(encoding="utf-8-sig"):
        raise ValueError("Unexpected corpus manifest")
    score.corpus(manifest, True)
    clips = run.wavs(manifest.parent)
    desktop = json.loads((ROOT / "desktop-data/src/main/resources/desktop-models.json").read_bytes())
    weights = {a["filename"]: a["sha256"] for m in desktop["models"] for a in m["artifacts"]}
    for key in args.models:
        model = run.ENGINES[key][-1]
        sha = run.digest(model)
        pinned = next(x for x in catalog[MODELS[key]]["files"] if x["name"] == model.name)
        if sha != pinned["sha256"] or sha != weights[model.name]:
            raise ValueError(f"Weight mismatch for {model.name}")
        for device in args.devices:
            for turn in (1, 2):
                order = ("hearth", "openwhisper") if turn % 2 else ("openwhisper", "hearth")
                for first, runner in enumerate(order):
                    print(key, device, turn, runner, flush=True)
                    sequence = clips if turn % 2 else clips[::-1]
                    if runner == "hearth":
                        rows = hearth(folder, key, model, device, 4, sequence, native, args.passes + 1)
                    else:
                        rows = openwhisper(folder, model, device, 4, sequence, args.passes + 1)
                    # Both adapters prime one clip and then every clip length before timing.
                    warmup = 1 + len(clips)
                    warmup_ms = sum(r["ms"] for r in rows[:warmup])
                    for i, row in enumerate(rows[warmup:]):
                        record = dict(platform="Windows", engine=f"{runner}-{key}-{device}",
                                      run=(turn - 1) * args.passes + 1 + i // len(clips),
                                      order=first + 1, id=row["id"], ms=row["ms"],
                                      warmup_ms=warmup_ms, load_ms=row["load_ms"],
                                      threads_requested=4, text=row["text"], model_sha256=sha,
                                      execution=row["execution"], library_sha256=row["library_sha256"],
                                      revision=REV if runner == "openwhisper" else native["upstreams"]["parakeetRevision"])
                        print(json.dumps(record, ensure_ascii=False), file=output)
                    output.flush()
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--models", nargs="+", choices=MODELS, default=list(MODELS))
    parser.add_argument("--devices", nargs="+", choices=("cpu", "vulkan"), default=["cpu", "vulkan"])
    parser.add_argument("--passes", type=int, choices=range(1, 11), default=3,
                        help="Scored passes in each of two counterbalanced blocks")
    args = parser.parse_args()
    if len(set(args.models)) != len(args.models) or len(set(args.devices)) != len(args.devices):
        parser.error("Repeat runs with --passes, not duplicate models or devices")
    if args.out.exists() or args.out.with_suffix(".summary.json").exists():
        parser.error("Choose a fresh output path")
    os.environ.pop("GGML_VK_VISIBLE_DEVICES", None)
    WORK.mkdir(parents=True, exist_ok=True)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=WORK) as directory:
        with args.out.open("x", encoding="utf-8", newline="\n") as output:
            manifest = compare(args, Path(directory).resolve(), output)
    subprocess.run([sys.executable, "-B", HEX / "score.py", manifest, args.out, "--verify-wavs",
                    "--json", args.out.with_suffix(".summary.json")], check=True)


if __name__ == "__main__":
    main()
