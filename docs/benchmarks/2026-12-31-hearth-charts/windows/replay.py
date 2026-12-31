"""Replay installed Windows speech engines on Hearth's seven verified English fixtures."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
from statistics import median
import subprocess
import sys
import winreg
from datetime import datetime, timezone

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
sys.path.insert(0, str(ROOT / 'scripts/speech/hex-compare'))
from score import corpus, edits, words

NATIVE = ROOT / 'desktop-runtime/native-libs/windows-x64'
APP = ROOT / 'desktopApp/build/compose/binaries/main/app/Hearth/app'
BUILD = ROOT / 'build/hearth-charts/windows'
CASES = {
    'moonshine-tiny-en-v2': ('Moonshine Tiny', 'moonshine'),
    'moonshine-base-en-v2': ('Moonshine Base', 'moonshine'),
    'vosk-model-small-en-us-0.15': ('Vosk Small', 'vosk'),
    'transcribepsy-250m-eu-sub-q8': ('TranscribePsy 250M', 'transcribepsy'),
    'omnilingual-ctc-300m-v2-int8': ('Omnilingual CTC', 'omnilingual'),
    'phonon-2': ('Phonon 2', 'phonon'),
    'qwen3-asr-0.6b': ('Qwen3-ASR 0.6B', 'qwen'),
    'whisper-tiny-q5_1': ('Whisper Tiny Q5_1', 'whisper'),
    'whisper-small-q5_1': ('Whisper Small Q5_1', 'whisper'),
    'whisper-large-v3-turbo-q5_0': ('Whisper Turbo Q5_0', 'whisper'),
}

def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()

def tree(path):
    result = hashlib.sha256(b'model-tree-sha256-v1\0')
    files = sorted((p.relative_to(path).as_posix().encode(), p)
                   for p in path.rglob('*') if p.is_file())
    for name, p in files:
        result.update(len(name).to_bytes(8, 'big'))
        result.update(name)
        result.update(p.stat().st_size.to_bytes(8, 'big'))
        result.update(bytes.fromhex(digest(p)))
    return result.hexdigest()

def verify(path, card):
    archive = card.get('archive')
    if archive:
        if 'treeSha256' in archive:
            key = tree(path)
            if key != archive['treeSha256']:
                raise ValueError("Model tree differs from catalog")
            return {'model-tree-sha256-v1': key}
        files = [(path / part['path'], part['path'], part) for part in archive['files']]
    else:
        artifact, = card['artifacts']
        files = [(path, artifact['filename'], artifact)]
    hashes = {}
    for file, name, pin in files:
        h = digest(file)
        if h != pin['sha256'] or file.stat().st_size != pin['bytes']:
            raise ValueError(f"Model mismatch for {name}")
        hashes[name] = h
    return hashes

def benchmark(card, path, refs, clips, classpath):
    mid = card['id']
    kind = CASES[mid][1]
    model_sha256 = verify(path, card)
    out = BUILD / (mid + '.tsv')
    passes = 1 if mid == 'whisper-large-v3-turbo-q5_0' else 3
    start = datetime.now(timezone.utc).isoformat(timespec='seconds')
    with (BUILD / (mid + '.log')).open('w',encoding='utf-8') as log:
        subprocess.run(['java', '-cp', classpath, f'-Dhearth.native.dir={NATIVE}', 'WindowsReplay',
                        out, kind, path.resolve(), '4', str(passes), *clips], check=True, stdout=log, stderr=subprocess.STDOUT)
    load, *rows, execution = out.read_text(encoding='utf-8').splitlines()
    return summarize(card, refs, model_sha256, start, load, rows, execution, passes)

def summarize(card, refs, model_sha256, start, load, rows, execution, passes):
    mid = card['id']
    name = CASES[mid][0]
    runs = [{} for _ in range(passes+1)]
    order = [(0, next(iter(refs)))] + [(i,c) for i in range(1,passes+1) for c in refs]
    for row, (r, ident) in zip(rows, order, strict=True):
        rnd, key, ns, text = row.split('\t',3)
        if (int(rnd),key) != (r,ident) or int(ns)<=0:
            raise ValueError("Unexpected replay order or timing")
        runs[r][key] = dict(ms=int(ns)/1e6, text=text, edits=edits(refs[key][1], words(text)))
    total = sum(median(run[key]['ms'] for run in runs[1:]) for key in refs)
    wrong = [sum(clip['edits'] for clip in r.values()) for r in runs[1:]]
    units = sum(len(ref) for _,ref in refs.values())
    audio = sum(ms for ms,_ in refs.values())
    print(f'{name} {total:.1f} ms {audio/total:.2f}x {wrong} edits in {units} words',flush=True)
    with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE,r'HARDWARE\DESCRIPTION\System\CentralProcessor\0') as key:
        cpu = winreg.QueryValueEx(key, "ProcessorNameString")[0].strip()
    return dict(model=name, model_id=mid, engine=card['engineId'], measured_utc=start, cpu=cpu, os=platform.platform(),
                threads_requested=4, execution=execution, passes=passes, clips=len(refs), audio_ms=audio,
                open_ms=int(load)/1e6, decode_ms=round(total,6), realtime=round(audio/total,8),
                edits=wrong[0], edits_by_pass=wrong, units=units, error_pct=round(100*wrong[0]/units,8),
                download_mb=sum(a['bytes'] for a in card['artifacts'])/1e6, weights_sha256=model_sha256,
                native_manifest_sha256=digest(NATIVE/'manifest.json'), warmup=runs[0], observations=runs[1:])

def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('cases', nargs='+', metavar='MODEL_ID=PATH')
    ap.add_argument('--output', type=Path, default=BUILD/'results.json')
    args = ap.parse_args()
    cards = {c['id']:c for c in json.loads((ROOT/'desktop-data/src/main/resources/desktop-models.json').read_text(encoding='utf-8'))['models']}
    fixture = ROOT/'build/hex-match/corpus/manifest.tsv'
    reference = ROOT/'docs/benchmarks/2026-12-28-hex/data/fleurs.tsv'
    if fixture.read_text(encoding='utf-8-sig') != reference.read_text(encoding='utf-8-sig'):
        raise ValueError('Expected the seven public Hearth fixtures')
    refs = corpus(fixture, True)
    clips = [fixture.parent/'wavs'/(key+'.wav') for key in refs]
    BUILD.mkdir(parents=True,exist_ok=True)
    classpath = os.pathsep.join((str(BUILD),str(APP/'*')))
    subprocess.run(['javac','--release','17','-proc:none','-encoding','UTF-8','-cp',classpath,
                    '-d',BUILD,HERE/'WindowsReplay.java'],check=True)
    results = []
    for case in args.cases:
        ident, value = case.split('=',1)
        if ident not in CASES or any(x['model_id']==ident for x in results):
            raise ValueError(f'Invalid or duplicate model ID: {ident}')
        print('Starting '+ident,flush=True)
        results.append(benchmark(cards[ident],Path(value),refs,clips,classpath))
        args.output.write_text(json.dumps(results,indent=2,ensure_ascii=False)+'\n',encoding='utf-8',newline='\n')

if __name__=='__main__':
    main()
