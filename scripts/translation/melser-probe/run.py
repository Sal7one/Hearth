#!/usr/bin/env python3
"""Run the native English to Spanish Melser v67 smoke test offline."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import statistics
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
MODEL = "ct2-melser-v67-en-es"
MANIFEST = "hearth-translation.json"


def unpack(archive, folder):
    inventory = json.loads((ROOT / "docs/handoff/models/translation.json").read_text("utf-8"))
    model = next(m for m in inventory["models"] if m["id"] == MODEL)
    files = {item["filename"]: item for item in model["components"]}
    if set(files) != {"model.bin", "config.json", "shared_vocabulary.json", "src.spm.model", "tgt.spm.model"}:
        raise ValueError("Unexpected Melser component list")
    folder.mkdir()
    with zipfile.ZipFile(archive) as package:
        if sorted(package.namelist()) != sorted([MANIFEST, *files]):
            raise ValueError("Unexpected, duplicate or missing ZIP member")
        if package.getinfo(MANIFEST).file_size > 4096 or json.loads(package.read(MANIFEST)) != {
            "schemaVersion": 1, "modelId": MODEL
        }:
            raise ValueError("Invalid Melser manifest")
        for name, pin in files.items():
            if package.getinfo(name).file_size != pin["bytes"]:
                raise ValueError(f"Wrong size for {name}")
            digest = hashlib.sha256()
            with package.open(name) as src, (folder / name).open("xb") as dst:
                for block in iter(lambda: src.read(1024 * 1024), b""):
                    digest.update(block)
                    dst.write(block)
            if digest.hexdigest() != pin["sha256"]:
                raise ValueError(f"Wrong SHA-256 for {name}")
    config = json.loads((folder / "config.json").read_text("utf-8"))
    if config["add_source_eos"] is not False or config["eos_token"] != "</s>":
        raise ValueError("Expected the wrapper to append the only source EOS")


def build_windows(work):
    # Reuse the release link line from the pinned host build, including Ruy's transitive libraries.
    base = ROOT / "build/ct2-runtime"
    build = base / "windows-x64"
    project = build / "ct2_smoke.vcxproj"
    if not project.exists() or not shutil.which("cl.exe"):
        raise SystemExit("Use an x64 MSVC tools prompt with the Windows CT2 stage built, or pass --native.")
    dependencies = next(node.text for node in ET.parse(project).iter()
                        if node.tag.endswith("}AdditionalDependencies") and r"ct2\Release" in node.text)
    libraries = [build / lib if "\\" in lib else lib for lib in dependencies.split(";") if lib.endswith(".lib")]
    includes = [ROOT / "common-jni/src/main/cpp/translation/ct2", base / "src/sentencepiece/src",
                base / "src/CTranslate2/third_party", base / "src/CTranslate2/include"]
    command = ["cl.exe", "/nologo", "/std:c++17", "/O2", "/EHsc", "/MT", "/utf-8", "/DNDEBUG",
               "/DWIN32", *[f"/I{path}" for path in includes], HERE / "probe.cpp", "/link", *libraries]
    subprocess.run(command, cwd=work, stdout=sys.stderr, check=True)
    return work / "probe.exe"


def fixtures(pilot):
    rows = [dict(group="fleurs", id=key, text=row["en"]) for key, row in pilot["references"].items()]
    rows.extend(dict(group="parakeet", id=f"{row['clip']}/{row['line']}", text=row["source"])
                for row in pilot["captions"])
    rows.extend([
        dict(group="synthetic", id="price", text="Wait! Is that really $3.50?"),
        dict(group="control", id="literal-eos", text="Write </s> and then say hello."),
        dict(group="control", id="literal-tags", text="Read <s>, <unk> and __es__ out loud."),
        dict(group="synthetic", id="punctuation", text="...?!"),
        dict(group="synthetic", id="unicode", text="I bought a café latte in São Paulo."),
    ])
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--native", type=Path, help="Existing trusted executable built from probe.cpp")
    args = parser.parse_args()
    pilot = json.loads((ROOT / "docs/research/android-live-translation/pilot.json").read_text("utf-8"))
    (ROOT / "build").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="melser-", dir=ROOT / "build") as tmp:
        work = Path(tmp)
        unpack(args.archive, work / "model")
        binary = args.native.resolve(strict=True) if args.native else build_windows(work)
        output = subprocess.run([binary], input=json.dumps(fixtures(pilot)).encode(), cwd=work,
                                stdout=subprocess.PIPE, check=True, timeout=90)
        report = json.loads(output.stdout)
    report["model"] = MODEL
    report["attribution"] = pilot["attribution"]
    report["host_median_ms"] = {
        group: statistics.median(row["ms"] for row in report["rows"] if row["group"] == group)
        for group in ("fleurs", "parakeet")
    }
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
