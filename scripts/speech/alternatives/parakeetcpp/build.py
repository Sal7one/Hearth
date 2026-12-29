#!/usr/bin/env python3
"""Build the isolated ARM64 Android parakeet.cpp comparator. Never deploys to a device."""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
WORK = HERE.parents[3] / "build/alternatives/parakeetcpp"
SOURCE = "01abde80dd018570f7590bf59fcb46a495e8c0c2"
GGML = "e705c5fed490514458bdd2eaddc43bd098fcce9b"
WEIGHTS = "07a08a3a405d20c5434b9a1442f6e6cf571f57ad"
MODELS = {
    "110m": ("tdt_ctc-110m-q8_0.gguf", 177796224,
             "614feee3a990cf0e672b0314f4da0c80ae8da9094507f5ccb7c42e43b5fc5a12"),
    "eou": ("realtime_eou_120m-v1-q8_0.gguf", 176001472,
            "62616b914d6f5a683a5dea672df055b57de5c49dddf871b8b44b9c814dc3d896"),
}


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def model(key):
    name, size, sha = MODELS[key]
    dest = WORK / name
    if not dest.exists():
        url = f"https://huggingface.co/mudler/parakeet-cpp-gguf/resolve/{WEIGHTS}/{name}"
        with tempfile.TemporaryDirectory(dir=WORK) as tmp:
            part = Path(tmp) / name
            subprocess.run(["curl", "--proto", "=https", "-fsSL", "--retry", "2", "--max-filesize",
                            str(size), url, "-o", part], check=True)
            if part.stat().st_size != size or digest(part) != sha:
                raise SystemExit(f"Model verification failed for {name}")
            part.replace(dest)
    if dest.is_symlink() or not dest.is_file() or dest.stat().st_size != size or digest(dest) != sha:
        raise SystemExit(f"Invalid existing model {dest}")
    print(sha, dest)


def git(path, *args, env=None):
    return subprocess.check_output(["git", "-C", path, *args], env=env, text=True).strip()


def sources():
    src = WORK / "src"
    if not src.exists():
        git(WORK, "init", "--quiet", src)
        git(src, "remote", "add", "origin", "https://github.com/mudler/parakeet.cpp.git")
        git(src, "fetch", "--no-tags", "--depth", "1", "origin", SOURCE)
        git(src, "checkout", "--detach", SOURCE)
    if git(src, "rev-parse", "HEAD") != SOURCE or git(src, "status", "--porcelain", "--ignore-submodules=dirty"):
        raise SystemExit(f"Expected a clean parakeet.cpp checkout at {SOURCE} in {src}")
    ggml = src / "third_party/ggml"
    if not (ggml / ".git").exists():
        git(src, "submodule", "update", "--init", "--depth", "1", "third_party/ggml")
    if git(ggml, "rev-parse", "HEAD") != GGML:
        raise SystemExit(f"Expected ggml at {GGML}")
    # Upstream's shell script is bypassed when building as a subdirectory.
    # Apply its patches once and verify the resulting tree, including repeat builds.
    patches = sorted((src / "third_party/ggml-patches").glob("*.patch"))
    if not git(ggml, "status", "--porcelain"):
        git(ggml, "apply", *patches)
    with tempfile.TemporaryDirectory(dir=WORK) as temp:
        env = dict(os.environ, GIT_INDEX_FILE=str(Path(temp) / "expected"))
        git(ggml, "read-tree", "HEAD", env=env)
        # The Git index always holds LF, even on a Windows CRLF checkout.
        for patch in patches:
            normalized = Path(temp) / patch.name
            normalized.write_bytes(patch.read_bytes().replace(b"\r\n", b"\n"))
            git(ggml, "apply", "--cached", normalized, env=env)
        if git(ggml, "diff", "--name-only", env=env) or git(ggml, "ls-files", "--others", "--exclude-standard"):
            raise SystemExit("Unexpected changes in the patched ggml tree")
    return src


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--models", nargs="+", choices=MODELS, default=[])
    args = parser.parse_args()
    if not args.ndk:
        parser.error("Pass --ndk or set ANDROID_NDK_HOME")
    ndk = args.ndk.resolve()
    host = platform.system().lower()
    suffix = ".exe" if host == "windows" else ""
    tools = ndk / f"toolchains/llvm/prebuilt/{host}-x86_64/bin"
    toolchain = ndk / "build/cmake/android.toolchain.cmake"
    bin_dir = ndk.parents[1] / "cmake/3.22.1/bin"
    cmake = bin_dir / f"cmake{suffix}"
    ninja = bin_dir / f"ninja{suffix}"
    strip = tools / f"llvm-strip{suffix}"
    for item in (cmake, ninja, toolchain, strip):
        if not item.is_file():
            parser.error(f"Missing SDK tool {item}")
    WORK.mkdir(parents=True, exist_ok=True)
    src = sources()
    out = WORK / "out"
    subprocess.run([cmake, "-S", HERE, "-B", out, "-G", "Ninja",
                    f"-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}",
                    f"-DPARAKEET_SOURCE={src.as_posix()}",
                    f"-DCMAKE_TOOLCHAIN_FILE={toolchain.as_posix()}",
                    "-DANDROID_PLATFORM=android-28", "-DANDROID_ABI=arm64-v8a", "-DANDROID_STL=c++_static",
                    "-DCMAKE_BUILD_TYPE=Release", "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"], check=True)
    targets = ["parakeetcpp-bench", "parakeetcpp-eou"]
    subprocess.run([cmake, "--build", out, "--target", *targets, "-j3"], check=True)
    for name in targets:
        subprocess.run([strip, "-o", WORK / name, out / name], check=True)
        print(digest(WORK / name), WORK / name)
    licenses = [src / "LICENSE", src / "third_party/ggml/LICENSE"]
    (WORK / "NOTICES.txt").write_text("\n\n".join(p.read_text(encoding="utf-8") for p in licenses),
                                      encoding="utf-8")
    for key in args.models:
        model(key)


if __name__ == "__main__":
    main()
