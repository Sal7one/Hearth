"""Measure the Windows desktop Kotlin/JNI speech engine on canonical 16 kHz English WAVs.

Run after building the Hearth Windows app image and preparing the corpus and models.
Each backend gets a fresh JVM. Round zero runs just the first clip for warm-up.
Reported inference time excludes WAV I/O, model loading, native extraction and JVM startup.
Only explicitly requested benchmark plugins are staged into a disposable local bundle.
"""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
MATCH = ROOT / 'build/hex-match'
WORK = MATCH / 'windows-hearth'
APP = ROOT / 'desktopApp/build/compose/binaries/main/app/Hearth/app'
NATIVE = ROOT / 'desktop-runtime/native-libs/windows-x64'
HEX = MATCH / 'models/hex'
PLUGIN = 'hearth_match_parakeet'
DEFAULT_ENTRY = 'hearth_speech_backend_v1'
# library, backend ABI ID, entry point, device, model
ENGINES = {
    'nemotron': ('hearth_nemotron', 'nemotron_3_5', DEFAULT_ENTRY, 'cpu',
                 ROOT / 'build/release-desktop-1.1.0/nemotron.gguf'),
    'nemotron-cuda': ('hearth_nemotron_cuda', 'nemotron_3_5', DEFAULT_ENTRY, 'cuda:0',
                      ROOT / 'build/release-desktop-1.1.0/nemotron.gguf'),
    'tinyasr': ('hearth_tinyasr', 'tinyasr', DEFAULT_ENTRY, 'cpu',
                ROOT / 'build/tinyasr/models/en-es-it-pt.tzf.gz'),
    'phonon-2.5': ('hearth_desktop_qwen3_asr', 'phonon', 'hearth_phonon_backend_v1', 'cpu',
                   MATCH / 'models/hearth/phonon-2.5'),
    'parakeet-110m': (PLUGIN, 'parakeet_110m', DEFAULT_ENTRY, 'cpu',
                      HEX / 'parakeet-tdt_ctc-110m-Q8_0.gguf'),
    'parakeet-unified': (PLUGIN, 'parakeet_unified_en', 'hearth_parakeet_unified_backend_v1',
                         'cpu', HEX / 'parakeet-unified-en-0.6b-Q8_0.gguf'),
    'cohere-nano-q8': (PLUGIN, 'cohere_v2', 'hearth_cohere_v2_backend_v1', 'cpu',
                       HEX / 'cohere-transcribe-2.0-nano-Q8_0.gguf'),
    'nemotron-hex': (PLUGIN, 'nemotron_hex', 'hearth_nemotron_hex_backend_v1', 'cpu',
                     HEX / 'nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf'),
}


def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def wavs(folder):
    result = []
    with (folder / 'manifest.tsv').open(encoding='utf-8-sig', newline='') as f:
        for row in csv.DictReader(f, delimiter='\t'):
            path = folder / 'wavs' / (row['id'] + '.wav')
            if path.parent != folder / 'wavs' or row['language'] != 'en' or digest(path) != row['sha256']:
                raise ValueError(f'Check WAV path, language and SHA-256 for {path.name}')
            result.append(path)
    if not result or len(set(result)) != len(result):
        raise ValueError('Expected distinct WAVs in the corpus')
    return result


def stage_bridge(directory, bridge):
    # Keep the release JNI digest. Do not modify or publish the app's native bundle.
    original = json.loads((NATIVE / 'manifest.json').read_text(encoding='utf-8'))
    jni = 'hearth_desktop_backend_speech.dll'
    plugin = PLUGIN + '.dll'
    shutil.copyfile(NATIVE / jni, directory / jni)
    shutil.copyfile(bridge, directory / plugin)
    files = {jni: original['files'][jni], plugin: digest(bridge)}
    (directory / 'manifest.json').write_text(
        json.dumps({'platform': 'windows-x64', 'files': files}), encoding='utf-8')
    return files[plugin]


def benchmark(name, args, clips, classpath, work):
    lib, backend, entry, device, default_model = ENGINES[name]
    model = (args.model or default_model).resolve(strict=True)
    native = NATIVE
    if lib == PLUGIN:
        native = work / name
        native.mkdir()
        plugin_sha = stage_bridge(native, args.bridge)
    else:
        plugin_sha = digest(native / (lib + '.dll'))
    parts = [model]
    if backend == 'phonon':
        parts = [model / filename for filename in
                 ('tokens.txt', 'encoder.int8.onnx', 'decoder.int8.onnx', 'joiner.int8.onnx')]
    elif backend == 'tinyasr':
        parts.append(model.with_name('silero_vad.onnx.gz'))
    weights = {part.name: digest(part) for part in parts}
    if model.parent == HEX:
        records = json.loads((HEX / 'manifest.json').read_text(encoding='utf-8'))
        expected = {m['file']: m['sha256'] for m in records['models']}
        if weights[model.name] != expected[model.name]:
            raise ValueError(f'Hex model hash mismatch for {model.name}')
    result = work / (name + '.tsv')
    subprocess.run(['java', '-cp', classpath, '-Dhearth.native.dir=' + str(native),
                    'HearthBatch', result, lib, backend, entry, device, 'en',
                    str(args.threads), str(args.rounds), str(model), *clips], check=True)
    execution, *rows = result.read_text(encoding='utf-8').splitlines()
    ordered = [(0, clips[0].stem)] + [(i, c.stem) for i in range(1, args.rounds + 1) for c in clips]
    for (round_id, clip_id), line in zip(ordered, rows, strict=True):
        run, clip, ms, load, text = line.split('\t', 4)
        if (int(run), clip) != (round_id, clip_id):
            raise ValueError('Desktop inference results are out of order')
        yield dict(platform='Windows', engine='hearth-' + name, run=int(run), id=clip,
                   ms=float(ms), load_ms=float(load), text=text, execution=execution,
                   threads_requested=args.threads, weights_sha256=weights,
                   library_sha256=plugin_sha, benchmark_plugin=lib == PLUGIN)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--engines', nargs='+', choices=ENGINES, required=True)
    p.add_argument('--threads', type=int, default=4)
    p.add_argument('--rounds', type=int, default=3)
    p.add_argument('--corpus', type=Path, default=MATCH / 'corpus')
    p.add_argument('--model', type=Path, help='Override one engine’s model path')
    p.add_argument('--bridge', type=Path, default=MATCH / 'bridge/windows' / (PLUGIN + '.dll'))
    p.add_argument('--output', type=Path, required=True)
    args = p.parse_args()
    if args.rounds < 1 or not 1 <= args.threads <= 32:
        p.error('Specify at least one round and 1 to 32 CPU threads')
    if len(set(args.engines)) != len(args.engines) or args.model and len(args.engines) != 1:
        p.error('Use unique engines and supply --model only with a single engine')
    clips = wavs(args.corpus)
    WORK.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=WORK) as temp:
        work = Path(temp)
        classpath = os.pathsep.join((str(work), str(APP / '*')))
        subprocess.run(['javac', '--release', '17', '-proc:none', '-encoding', 'UTF-8',
                        '-cp', classpath, '-d', work, HERE / 'HearthBatch.java'], check=True)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with args.output.open('x', encoding='utf-8', newline='\n') as output:
            for engine in args.engines:
                print('Starting', engine, flush=True)
                for row in benchmark(engine, args, clips, classpath, work):
                    output.write(json.dumps(row, ensure_ascii=False) + '\n')
                output.flush()
                print('Completed', engine, flush=True)


if __name__ == '__main__':
    main()
