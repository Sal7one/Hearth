#!/usr/bin/env python3
"""Strip generated runtime copies, verify their ABI/dependencies/page alignment, record hashes."""
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

lib_dir, tool_dir = map(Path, sys.argv[1:3])
abi = sys.argv[3] if len(sys.argv) > 3 else "arm64-v8a"
machine, elf_class = {"arm64-v8a": ("AArch64", "ELF64"), "armeabi-v7a": ("ARM", "ELF32"),
                      "x86": ("Intel 80386", "ELF32"), "x86_64": ("Advanced Micro Devices X86-64", "ELF64")}[abi]
allowed = {"libc++_shared.so", "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so"}
records = []
for filename in ("libhearth_qwen.so", "libhearth_nemotron.so", "libhearth_transcribepsy.so", "libhearth_transcribepsy_vulkan.so", "libhearth_transcribepsy_opencl.so"):
    file = lib_dir / filename
    if not file.is_file():
        continue
    subprocess.run([str(tool_dir / "llvm-strip"), "--strip-unneeded", str(file)], check=True)
    def read(*args):
        return subprocess.check_output([str(tool_dir / "llvm-readelf"), *args, str(file)], text=True)
    headers = read("-lW")
    alignments = [int(line.split()[-1], 16) for line in headers.splitlines() if line.strip().startswith("LOAD ")]
    if not alignments or min(alignments) < 16384:
        raise RuntimeError(f"{filename}: not 16KB aligned")
    header = read("-h")
    if machine not in header or elf_class not in header:
        raise RuntimeError(f"{filename}: expected {abi} ({machine}, {elf_class})")
    dynamic = read("-d")
    needed = re.findall(r"\(NEEDED\).*?\[(.*?)\]", dynamic)
    if set(needed) - (allowed | ({"libvulkan.so"} if filename.endswith("_vulkan.so") else set())):
        raise RuntimeError(f"{filename}: unexpected dynamic dependencies: {needed}")
    soname = re.findall(r"\(SONAME\).*?\[(.*?)\]", dynamic)
    if soname != [filename]:
        raise RuntimeError(f"{filename}: bad SONAME: {soname}")
    symbols = subprocess.check_output([str(tool_dir / "llvm-nm"), "-D", "--defined-only", str(file)], text=True)
    exported = [line.split()[-1] for line in symbols.splitlines() if line.split()]
    # Qwen keeps its sherpa-onnx symbol set. The other plugins share exports.map,
    # which also assigns the optional async decode sideband as global.
    expected = ({"hearth_speech_backend_v1", "hearth_moonshine_backend_v1", "hearth_omnilingual_backend_v1", "hearth_phonon_backend_v1"}
                if "qwen" in filename else {"hearth_speech_backend_v1", "hearth_speech_backlog_stats_v1"})
    if set(exported) != expected:
        raise RuntimeError(f"{filename}: unexpected exports: {exported[:20]}")
    records.append({"abi": abi, "file": filename, "bytes": file.stat().st_size, "sha256": hashlib.sha256(file.read_bytes()).hexdigest(), "minPageAlignment": min(alignments), "dependencies": needed})
if not records:
    raise RuntimeError("No Android speech runtimes were built")
output = lib_dir.parent / "runtime-artifacts.json"
output.write_text(json.dumps(records, indent=2) + "\n")
print(output.read_text())
