#!/usr/bin/env python3
"""Stage the Windows x64 Vulkan build tools without running LunarG's installer.

Requires 7-Zip. CI: python scripts/desktop/fetch-vulkan-sdk.py build/vulkan-sdk --github-env
For an offline build, pass --archive pointing to the same pinned LunarG installer.
"""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

VERSION = "1.4.370.0"
URL = f"https://sdk.lunarg.com/sdk/download/{VERSION}/windows/vulkansdk-windows-X64-{VERSION}.exe"
# https://vulkan.lunarg.com/sdk/files.json -> windows -> 1.4.370.0 -> SDK
SHA256 = "05b984f7279c82b5e4cee9db326ade1f759230fa07a37f5f1f486f158f3a4102"
# The pinned Qt installer embeds 7z archives. Offsets and lengths are valid
# only for the SHA-verified artifact above. Do not extract runtime or drivers.
ARCHIVES = (
    (34_778_972, 171_067_028, ("Bin/glslc.exe",)),
    (251_802_071, 2_016_613, ("Include/vulkan", "Include/vk_video", "Include/spirv", "Include/spirv-headers")),
    (253_818_724, 22_927_079, ("Lib/vulkan-1.lib", "Lib/cmake/SPIRV-Headers")),
)
REQUIRED = ("Bin/glslc.exe", "Include/vulkan/vulkan.hpp", "Include/vk_video/vulkan_video_codecs_common.h",
            "Include/spirv/unified1/spirv.h", "Lib/vulkan-1.lib", "Lib/cmake/SPIRV-Headers/SPIRV-HeadersConfig.cmake")


def extract(source, work, output):
    tool = shutil.which("7z") or Path(os.environ.get("ProgramFiles", "C:/Program Files")) / "7-Zip/7z.exe"
    if not Path(tool).is_file():
        raise SystemExit("7-Zip is required to extract the Vulkan SDK.")
    with source.open("rb") as src:
        digest = hashlib.sha256()
        for chunk in iter(lambda: src.read(1024 * 1024), b""):
            digest.update(chunk)
        if digest.hexdigest() != SHA256:
            raise SystemExit("LunarG Windows Vulkan SDK SHA-256 mismatch.")
        archive = work / "component.7z"
        for offset, length, paths in ARCHIVES:
            src.seek(offset)
            with archive.open("wb") as dest:
                while length:
                    data = src.read(min(1024 * 1024, length))
                    if not data:
                        raise SystemExit("Vulkan SDK archive is truncated.")
                    dest.write(data)
                    length -= len(data)
            subprocess.run([str(tool), "x", "-y", f"-o{output}", str(archive), *paths],
                           stdout=subprocess.DEVNULL, check=True)
    for path in REQUIRED:
        if not (output / path).is_file():
            raise SystemExit(f"Incomplete Vulkan SDK extraction: {path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("destination", type=Path, help="New directory for the build-only SDK")
    parser.add_argument("--archive", type=Path, help="Already downloaded LunarG Windows x64 SDK installer")
    parser.add_argument("--github-env", action="store_true", help="Export VULKAN_SDK to later GitHub Actions steps")
    args = parser.parse_args()
    target = args.destination.resolve()
    if target.exists():
        parser.error(f"Choose an unused SDK directory: {target}")
    if args.github_env and not os.getenv("GITHUB_ENV"):
        parser.error("--github-env requires GITHUB_ENV")
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as tmp:
        work = Path(tmp)
        source = args.archive
        if not source:
            source = work / "sdk.bin"
            subprocess.run(["curl.exe", "--fail", "--location", "--silent", "--show-error",
                            "--proto", "=https", "--retry", "2", "--max-time", "300",
                            "--output", str(source), URL], check=True)
        output = work / "sdk"
        extract(source, work, output)
        output.rename(target)
    if args.github_env:
        with Path(os.environ["GITHUB_ENV"]).open("a", encoding="utf-8") as env:
            print(f"VULKAN_SDK={target}", file=env)
    print(f"VULKAN_SDK={target}")


if __name__ == "__main__":
    main()
