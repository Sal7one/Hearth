#!/usr/bin/env python3
"""Exercise the actual packaged launcher/JRE/native resources without opening a window."""
from pathlib import Path
import argparse
import platform
import plistlib
import subprocess
import hashlib
import json
import zipfile

ROOT=Path(__file__).resolve().parents[2]
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--app-dir', type=Path, default=ROOT/'desktopApp/build/compose/binaries/main/app',
                    help='Directory containing the packaged .app or Windows application folder')
parser.add_argument('--require-parakeet', action='store_true', help='Check CPU speech plugin, bridge and license texts')
parser.add_argument('--require-parakeet-vulkan', action='store_true', help='Also check optional Windows GPU plugin, no GPU needed')
args=parser.parse_args()
base=args.app_dir
if platform.system()=='Darwin':
    launchers=list(base.glob('*.app/Contents/MacOS/Hearth'))
else:
    launchers=list(base.glob('*/Hearth.exe'))
if len(launchers)!=1: raise SystemExit(f'Expected one packaged launcher: {launchers}')
if platform.system()=='Darwin':
    contents=launchers[0].parents[1]
    info=plistlib.loads((contents/'Info.plist').read_bytes())
    icon=info.get('CFBundleIconFile', '')
    if not icon or Path(icon).name!=icon: raise SystemExit('Missing or invalid packaged app icon')
    if not icon.endswith('.icns'): icon += '.icns'
    if (contents/'Resources'/icon).read_bytes() != (ROOT/'desktopApp/packaging/icons/hearth.icns').read_bytes():
        raise SystemExit('Packaged app does not use the Hearth icon')
report=ROOT/'build/desktop-packaged-self-check.properties'
report.unlink(missing_ok=True)
result=subprocess.run([str(launchers[0]),'--self-check',str(report)],timeout=120)
if result.returncode: raise SystemExit(f'Packaged launcher failed: {result.returncode}')
if not report.is_file() or 'result=PASS' not in report.read_text(encoding='iso-8859-1'):
    raise SystemExit('Packaged launcher did not confirm successful runtime validation')
if args.require_parakeet or args.require_parakeet_vulkan:
    windows = platform.system() == 'Windows'
    target = 'windows-x64' if windows else 'macos-arm64'
    runtime, = base.rglob('desktop-runtime*.jar')
    checks = report.read_text(encoding='iso-8859-1')
    for engine in (['parakeet-local', 'cohere-v2-local'] if windows else ['parakeet-local']):
        if f'{engine}=available' not in checks:
            raise SystemExit(f'The packaged launcher did not load {engine}')
    plugins = ['hearth_desktop_backend_speech', 'hearth_parakeet']
    if args.require_parakeet_vulkan:
        plugins.append('hearth_parakeet_vulkan')
    with zipfile.ZipFile(runtime) as jar:
        prefix = f'native/{target}/'
        manifest = json.loads(jar.read(prefix + 'manifest.json'))
        for stem in plugins:
            name = stem + '.dll' if windows else 'lib' + stem + '.dylib'
            digest = hashlib.sha256(jar.read(prefix + name + '.payload')).hexdigest()
            if manifest['files'].get(name) != digest:
                raise SystemExit(f'Packaged {name} does not match its native manifest')
        for name in ('transcribe.cpp', 'ggml', 'miniz', 'silero-vad'):
            notice = f'licenses/parakeet/{name}-LICENSE.txt'
            if jar.read(notice) != (ROOT / 'common-jni/src/main/assets' / notice).read_bytes():
                raise SystemExit(f'Packaged speech notice mismatch: {name}')
print('Actual packaged launcher, native adapters, audio/crypto services and authenticated HTTP API: PASS')
