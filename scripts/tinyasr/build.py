#!/usr/bin/env python3
"""Build Hearth's TinyASR ABI. No weights are downloaded or embedded by this script."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = ROOT / 'build/tinyasr'
UPSTREAM = WORK / 'upstream'
SPEECH = ROOT / 'common-jni/src/main/cpp/speech'
LIBS = ROOT / 'common-jni/src/main/jniLibs'
LICENSES = ROOT / 'common-jni/src/main/assets/licenses/tinyasr'
REV = re.search(r'HEARTH_TINYASR_REVISION "([a-f0-9]{40})"', (SPEECH / 'tinyasr/versions.h').read_text())[1]
REPO = 'https://github.com/dkaraush/tinyasr.git'
LIB = 'libhearth_tinyasr.so'
TARGETS = {
    'arm64-v8a': ('aarch64-linux-android', 'aarch64-linux-android'),
    'armeabi-v7a': ('armv7-linux-androideabi', 'armv7a-linux-androideabi'),
    'x86_64': ('x86_64-linux-android', 'x86_64-linux-android'),
    'x86': ('i686-linux-android', 'i686-linux-android'),
}
sys.path.insert(0, str(ROOT / 'scripts'))
from native_abis import source_set_digest, verify_elf


def output(*cmd):
    return subprocess.check_output(cmd, text=True).strip()


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def prepare():
    WORK.mkdir(parents=True, exist_ok=True)
    if not UPSTREAM.exists():
        # Shallow blob filtering keeps the optional 1.3 GB of weights outside the source tree.
        subprocess.run(['git', 'init', '-q', UPSTREAM], check=True)
        subprocess.run(['git', '-C', UPSTREAM, 'remote', 'add', 'origin', REPO], check=True)
        subprocess.run(['git', '-C', UPSTREAM, 'sparse-checkout', 'init', '--cone'], check=True)
        subprocess.run(['git', '-C', UPSTREAM, 'sparse-checkout', 'set', 'src', 'include'], check=True)
    if subprocess.run(['git', '-C', UPSTREAM, 'rev-parse', '--verify', '--quiet', 'HEAD'],
                      stdout=subprocess.DEVNULL).returncode:
        subprocess.run(['git', '-C', UPSTREAM, 'fetch', '--depth=1', '--filter=blob:none', 'origin', REV], check=True)
        subprocess.run(['git', '-C', UPSTREAM, 'checkout', '--detach', REV], check=True)
    if (output('git', '-C', UPSTREAM, 'rev-parse', 'HEAD') != REV or
            output('git', '-C', UPSTREAM, 'status', '--porcelain', '--untracked-files=all')):
        raise SystemExit(f'Expected clean TinyASR checkout at {REV} in {UPSTREAM}')


def compile_lib(target, filename, args, flags=(), linker=None):
    env = os.environ.copy()
    paths = [(WORK, 'hearth-build'), (ROOT, 'hearth'), (Path.home(), 'home')]
    # Rust file!() and panic payloads should not contain machine-specific paths.
    options = [f'--remap-path-prefix={src}={alias}' for src, alias in paths]
    env['CARGO_ENCODED_RUSTFLAGS'] = '\x1f'.join([*options, *flags])
    if linker:
        env['CARGO_TARGET_' + target.upper().replace('-', '_') + '_LINKER'] = str(linker)
    cmd = ['cargo', 'build', '--manifest-path', HERE / 'runtime/Cargo.toml', '--release',
           '--target-dir', WORK / 'target', '--locked', '--target', target]
    if args.offline:
        cmd.append('--offline')
    subprocess.run(cmd, check=True, env=env, cwd=ROOT)
    return WORK / 'target' / target / 'release' / filename


def desktop(args):
    if not args.output:
        raise SystemExit('--desktop requires --output PATH')
    if sys.platform == 'darwin':
        arch = {'arm64': 'aarch64', 'x86_64': 'x86_64'}[platform.machine().lower()]
        target, name = arch + '-apple-darwin', 'libhearth_tinyasr.dylib'
        flags = ['-Clink-arg=-Wl,-install_name,@rpath/' + args.output.name]
    elif sys.platform == 'win32':
        target, name = 'x86_64-pc-windows-msvc', 'hearth_tinyasr.dll'
        flags = ['-Clink-arg=/Brepro', '-Ctarget-feature=+crt-static']
    else:
        raise SystemExit('Desktop TinyASR supports Windows x64 and macOS arm64/x64')
    library = compile_lib(target, name, args, flags)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(library, args.output)
    print(name, digest(args.output))


def android(args):
    ndk = os.getenv('ANDROID_NDK_HOME') or os.getenv('ANDROID_NDK_ROOT')
    if not ndk:
        sdk = os.getenv('ANDROID_HOME') or os.getenv('ANDROID_SDK_ROOT')
        if not sdk:
            raise SystemExit('Set ANDROID_HOME or ANDROID_NDK_HOME')
        ndk = Path(sdk) / 'ndk/27.0.12077973'
    ndk = Path(ndk)
    host = {'Darwin': 'darwin', 'Linux': 'linux', 'Windows': 'windows'}[platform.system()]
    tools = ndk / 'toolchains/llvm/prebuilt' / (host + '-x86_64') / 'bin'
    ext = '.exe' if os.name == 'nt' else ''
    readelf = tools / ('llvm-readelf' + ext)
    sources = [Path(__file__).resolve(), HERE / 'runtime/Cargo.lock', HERE / 'runtime/Cargo.toml',
               *sorted((HERE / 'runtime/src').rglob('*.rs')), SPEECH / 'tinyasr/versions.h', SPEECH / 'backend_abi.h']
    hashes = {p.relative_to(ROOT).as_posix(): digest(p) for p in sources}
    record = dict(runtime='tinyasr', revision=REV, url=REPO, rustc=output('rustc', '--version'),
                  ndk=re.search(r'Pkg.Revision\s*=\s*(\S+)', (ndk / 'source.properties').read_text())[1],
                  sources=hashes, sourceSetSha256=source_set_digest(hashes), artifacts=[])
    for abi, (target, clang) in TARGETS.items():
        flags = [f'-Clink-arg=--target={clang}28', '-Clink-arg=-Wl,-z,max-page-size=16384',
                 '-Clink-arg=-Wl,-soname,' + LIB, '-Clink-arg=-Wl,-z,defs']
        if abi == 'armeabi-v7a':
            # TinyASR's ARMv7 assembly uses the Android NDK's NEON baseline.
            flags.append('-Ctarget-feature=+neon')
        built = compile_lib(target, LIB, args, flags, tools / ('clang' + ext))
        lib = WORK / 'android' / abi / LIB
        lib.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run([tools / ('llvm-strip' + ext), '--strip-unneeded', built, '-o', lib], check=True)
        verify_elf(abi, lib.read_bytes())
        segments = [int(line.split()[-1], 16) for line in output(readelf, '-lW', lib).splitlines()
                    if line.strip().startswith('LOAD ')]
        exports = {line.split()[-1] for line in output(readelf, '--dyn-syms', '-W', lib).splitlines()
                   if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
        needed = set(re.findall(r'\(NEEDED\).*?\[(.*?)\]', output(readelf, '-d', lib)))
        if (not segments or min(segments) < 16384 or exports != {'hearth_speech_backend_v1'}
                or not needed <= {'libc.so', 'libdl.so', 'libm.so', 'liblog.so'}):
            raise SystemExit(f'{abi}: unexpected segments {segments}, exports {exports} or dependencies {needed}')
        print(abi, lib.stat().st_size, digest(lib), flush=True)
        record['artifacts'].append(dict(abi=abi, file=LIB, bytes=lib.stat().st_size, sha256=digest(lib)))
    if args.stage:
        for abi in TARGETS:
            shutil.copyfile(WORK / 'android' / abi / LIB, LIBS / abi / LIB)
        LICENSES.mkdir(exist_ok=True, parents=True)
        (LICENSES / 'runtime-build.json').write_text(json.dumps(record, indent=2) + '\n', newline='\n')
        entries = [f'{digest(p)}  {p.relative_to(LIBS).as_posix()}'
                   for p in sorted(LIBS.glob('*/*.so'))]
        (LIBS / 'SHA256SUMS').write_text('\n'.join(entries) + '\n', newline='\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument('--android', action='store_true')
    group.add_argument('--desktop', action='store_true')
    parser.add_argument('--stage', action='store_true', help='Update all Android prebuilt pins after all ABIs pass')
    parser.add_argument('--offline', action='store_true', help='Use existing checkout and Cargo cache')
    parser.add_argument('--output', type=Path, help='Destination of the desktop plugin')
    args = parser.parse_args()
    if args.offline and not (UPSTREAM / 'src/lib.rs').exists():
        parser.error('First run requires the pinned upstream checkout')
    if args.desktop and args.stage:
        parser.error('--stage is for Android only')
    prepare()
    (desktop if args.desktop else android)(args)
