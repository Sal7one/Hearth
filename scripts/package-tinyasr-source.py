#!/usr/bin/env python3
"""Package the pinned TinyASR plugin and its source dependencies without any model files."""

import argparse
import hashlib
import io
import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = ROOT / "build/tinyasr/upstream"
RECEIPT = "common-jni/src/main/assets/licenses/tinyasr/runtime-build.json"
PREFIX = "hearth-tinyasr-source/"


def git(repo, *args):
    return subprocess.check_output(["git", "-C", str(repo), *args])


def sources(repo, revision, *paths):
    data = git(repo, "archive", "--format=zip", revision, "--", *paths)
    with ZipFile(io.BytesIO(data)) as archive:
        return {p.filename: archive.read(p) for p in archive.infolist() if not p.is_dir()}


def package(commit, destination):
    commit = git(ROOT, "rev-parse", "--verify", "--end-of-options", commit + "^{commit}").decode().strip()
    files = sources(ROOT, commit, "scripts/tinyasr", "scripts/native_abis.py",
                    "common-jni/src/main/cpp/speech/backend_abi.h",
                    "common-jni/src/main/cpp/speech/tinyasr/versions.h",
                    "common-jni/src/main/assets/licenses/tinyasr", "docs/models/tinyasr.json",
                    "LICENSE", "NOTICE")
    receipt = json.loads(files[RECEIPT])
    for path, sha in receipt["sources"].items():
        if hashlib.sha256(files[path]).hexdigest() != sha:
            raise ValueError(f"Source differs from the build receipt: {path}")
    rev = receipt["revision"]
    if git(UPSTREAM, "rev-parse", "HEAD").decode().strip() != rev:
        raise ValueError("Run scripts/tinyasr/build.py for this revision before packaging")
    # git archive can prefetch excluded model blobs from a partial clone.
    selected = git(UPSTREAM, "ls-tree", "-r", "--name-only", "-z", rev, "--",
                   "Cargo.toml", "LICENSE", "README.md", "src", "include").decode().split("\0")
    upstream = {name: git(UPSTREAM, "cat-file", "blob", f"{rev}:{name}") for name in selected if name}
    files.update({"build/tinyasr/upstream/" + name: data for name, data in upstream.items()})

    with TemporaryDirectory() as temporary:
        working = Path(temporary)
        # Resolve only the release's manifests, including the exact path dependency.
        for name, data in files.items():
            filename = working / name
            filename.parent.mkdir(parents=True, exist_ok=True)
            filename.write_bytes(data)
        config = subprocess.check_output([
            "cargo", "vendor", "--locked", "--offline", "--versioned-dirs",
            "--manifest-path", "scripts/tinyasr/runtime/Cargo.toml", "vendor"
        ], cwd=working)
        if b'directory = "vendor"' not in config:
            raise ValueError("Expected a relative Cargo source directory")
        files[".cargo/config.toml"] = config.replace(b"\r\n", b"\n")
        for path in (working / "vendor").rglob("*"):
            if path.is_symlink():
                raise ValueError(f"Unexpected vendored symlink: {path.name}")
            if path.is_file():
                files[path.relative_to(working).as_posix()] = path.read_bytes()

    files["README.md"] = f"""# Hearth TinyASR plugin source

Hearth revision `{commit}` at https://github.com/Sal7one/Hearth
TinyASR revision `{rev}` at https://github.com/dkaraush/tinyasr

The plugin and upstream library use GPL-3.0-or-later. See
`common-jni/src/main/assets/licenses/tinyasr/` for notices and build pins.
The archive includes the upstream library in `build/tinyasr/upstream` and
Cargo dependencies in `vendor`. Model files are separate downloads.

With Rust 2024 support and the platform linker installed, open a terminal
at this extracted folder and run the following commands.

```sh
cargo build --offline --locked --release --manifest-path scripts/tinyasr/runtime/Cargo.toml
cargo test --offline --locked --manifest-path scripts/tinyasr/runtime/Cargo.toml
```

The standalone plugin is in `scripts/tinyasr/runtime/target/release/`.
For Android and desktop packaging flags see `scripts/tinyasr/build.py`
and the full Hearth checkout at the revision above.
""".encode()
    destination.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(destination, "x") as output:
        for name, data in sorted(files.items()):
            entry = ZipInfo(PREFIX + name)
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            output.writestr(entry, data, compress_type=ZIP_DEFLATED, compresslevel=9)
    print(f"Packaged {len(files)} files in {destination}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--commit", default="HEAD")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    package(args.commit, args.output)
