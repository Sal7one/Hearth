"""Collect the matched comparison. Keep service time separate from model inference."""
import argparse
import json
from pathlib import Path
import csv
import hashlib
import runpy
from collections import defaultdict
from score import corpus, observations, summarize

SUITES = {
    'fleurs': ('corpus', 'hearth', ''),
    'jfk': ('hex-corpus', 'hex-android', '_hjfk'),
    'vocabulary': ('hex-corpus/vocabulary', 'hex-vocabulary', '_vocab'),
}


def read(path):
    with path.open(encoding='utf-8-sig') as f:
        for line in f:
            if line.strip():
                yield json.loads(line)


def proper_names(work, target):
    # The scorer comes from the pinned Hex fixture checkout. Check it before use.
    path = work / 'hex/scripts/vocabulary-eval.py'
    if hashlib.sha256(path.read_bytes().replace(b'\r\n', b'\n')).hexdigest() != (
            '6d0e3bfe5ada968c4789ba8fdbe30fe02ee5f5c8bd5b78599aca839bdf22fb58'):
        raise ValueError('Unexpected version of the Hex vocabulary scorer')
    score = runpy.run_path(str(path))['score']
    manifest = json.loads((work / 'hex/tests/fixtures/vocabulary/manifest.json').read_bytes())
    for i, clip in enumerate(manifest['clips'], 1):
        clip['id'] = f'hv{i:03}'
    duration = {c['id']: round(c['duration_s'] * 1000) for c in manifest['clips']}
    groups = defaultdict(list)
    for file in sorted(target.glob('vocabulary-*.jsonl')):
        for row in read(file):
            if row['run']:
                groups[row['platform'], row['engine']].append(dict(
                    type='clip', id=row['id'], run=row['run'], transcript=row['text'],
                    inference_ms=row['ms'], audio_ms=duration[row['id']]))
    items = [dict(platform=p, engine=e, **score(manifest, rows))
             for (p, e), rows in sorted(groups.items())]
    (target / 'proper-names.json').write_bytes((json.dumps(items, indent=2) + '\n').encode())


def phones(results, keys):
    # Two 3-round blocks in ABBA process order. Drop each process warmup.
    for folder in ['exactA', 'exactB', 'stock', 'vocabulary', 'whisper', 'unified']:
        for path in sorted((results / folder).glob('*.jsonl')):
            meta = json.loads(path.with_suffix('.meta.json').read_bytes())
            if meta['code']:
                raise ValueError('Failed benchmark ' + path.name)
            for row in read(path):
                if row['id'] not in keys or not row['run']:
                    continue
                if folder == 'exactB':
                    row['run'] += 3
                row.update(block=folder, thermal_start=meta['start']['thermal'],
                           thermal_end=meta['end']['thermal'], battery_start_C=meta['start']['battery_C'],
                           battery_end_C=meta['end']['battery_C'])
                yield row


def collect(work, output):
    results = work / 'results'
    target = output / 'data'
    target.mkdir(parents=True, exist_ok=True)
    project = Path(__file__).resolve().parents[3]
    (target/'Hex-LICENSE.txt').write_bytes((work/'hex/LICENSE').read_bytes())
    (target/'FLEURS-LICENSE.txt').write_bytes(
        (project/'app/src/main/assets/benchmark/LICENSE.txt').read_bytes())
    for suite, (folder, norm, suffix) in SUITES.items():
        manifest = work / folder / 'manifest.tsv'
        clips = corpus(manifest, verify=True, normalization=norm)
        audio = sum(pair[0] for pair in clips.values())
        count = sum(len(wordlist) for _, wordlist in clips.values())
        (target / (suite + '.tsv')).write_bytes(manifest.read_bytes())
        hashes = results / 'wav-hashes.txt'
        if hashes.exists():
            device = {line.split('  wavs/')[1][:-4]: line[:64] for line in hashes.read_text().splitlines()}
            with manifest.open(encoding='utf-8-sig') as f:
                for row in csv.DictReader(f, delimiter='\t'):
                    if device.get(row['id']) != row['sha256']:
                        raise ValueError('On-device WAV differs: ' + row['id'])
        tables = {'android': list(phones(results, clips))}
        for prefix, group in [('win_hearth', 'windows'), ('win_native', 'windows'),
                              ('win_hex_local', 'hex-service'), ('win_hex', 'hex-offline'),
                              ('win_hex_hjfk_release', 'hex-finish')]:
            if group == 'hex-finish' and suite != 'jfk':
                continue
            src = results / (prefix + (suffix if group != 'hex-finish' else '') + '.jsonl')
            if src.exists():
                tables.setdefault(group, []).extend(list(read(src)))
        for group, rows in tables.items():
            if not rows:
                continue
            path = target / f'{suite}-{group}.jsonl'
            path.write_bytes(''.join(json.dumps(row, ensure_ascii=False, separators=(',', ':')) + '\n'
                                     for row in rows).encode())
            groups = observations([path], clips)
            metric = 'release' if group == 'hex-finish' else 'decode'
            summary = [summarize(key, groups[key], clips, audio, count, metric, norm) for key in sorted(groups)]
            data = dict(group=group, suite=suite, normalization=norm, clips=len(clips),
                        reference_words=count, audio_ms=audio, results=summary)
            path.with_suffix('.json').write_bytes((json.dumps(data, ensure_ascii=False, indent=2)+'\n').encode())
            print(path.name, len(rows), 'rows', len(groups), 'engines')
    proper_names(work, target)


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--work', type=Path, default=Path('build/hex-match'))
    p.add_argument('--output', type=Path, default=Path('build/hex-match/report'))
    opts = p.parse_args()
    collect(opts.work, opts.output)
