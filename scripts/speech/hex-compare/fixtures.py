"""Rebuild the three fixed speech suites without downloading or synthesizing audio."""
import argparse
from array import array
from hashlib import sha256
import json
from pathlib import Path
import re
import sys
import wave

ROOT = Path(__file__).resolve().parents[3]
WORK = ROOT / 'build/hex-match'
ASSETS = ROOT / 'app/src/main/assets/benchmark'
HEX = WORK / 'hex'


def digest(data):
    return sha256(data).hexdigest()


def prepare(folder, cases, normalize=False):
    rows = ["id\tlanguage\tduration_ms\treference\tsha256"]
    clips = []
    (folder / 'wavs').mkdir(parents=True, exist_ok=True)
    for key, path, ref, expected, pcmhash in cases:
        if not re.fullmatch('[a-z0-9-]+', key) or any(c in ref for c in '\t\r\n'):
            raise ValueError(key)
        if digest(path.read_bytes()) != expected:
            raise ValueError(f"Wrong fixture digest for {path}")
        with wave.open(str(path), 'rb') as f:
            if f.getparams()[:3] != (1, 2, 16000) or f.getcomptype() != 'NONE':
                raise ValueError(f"Unexpected audio format in {path}")
            pcm = f.readframes(f.getnframes())
        if pcmhash and digest(pcm) != pcmhash:
            raise ValueError(f"Unexpected PCM digest for {path}")
        # Match Hearth Bench's fixed input adjustment before either app sees a sample.
        if normalize:
            samples = array('h', pcm)
            if sys.byteorder != 'little':
                samples.byteswap()
            peak = max(map(abs, samples)) / 32768.0
            if 0.0001 <= peak <= 0.5:
                samples = array('h', (int(s * 0.9 / peak) for s in samples))
                if sys.byteorder != 'little':
                    samples.byteswap()
                pcm = samples.tobytes()
        wav = folder / 'wavs' / (key + '.wav')
        with wave.open(str(wav), 'wb') as f:
            f.setparams((1, 2, 16000, 0, 'NONE', 'not compressed'))
            f.writeframes(pcm)
        data = wav.read_bytes()
        if data[44:] != pcm:
            raise ValueError(f"PCM mismatch for {key}")
        rows.append(f"{key}\ten\t{len(pcm)/32:g}\t{ref}\t{digest(data)}")
        clips.append(key + '\ten')
    for name, strings in [('manifest', rows), ('clips', clips)]:
        (folder / f'{name}.tsv').write_bytes(('\n'.join(strings) + '\n').encode())
    print(folder.name, len(clips), digest((folder / 'manifest.tsv').read_bytes()))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--hearth-only', action='store_true', help='Use only the bundled FLEURS recordings')
    args = parser.parse_args()
    suite = json.loads((ASSETS/'benchmark-suite.json').read_bytes())
    english = [(c['id'], ASSETS / c['audio'], c['reference'], c['sha256'], c['pcmSha256'])
               for c in suite['cases'] if c.get('audio') and c['source'] == 'en']
    if len(english) != 7:
        raise ValueError('Expected the seven Hearth English recordings')
    prepare(WORK/'corpus', english, normalize=True)
    if args.hearth_only:
        return
    folder = WORK/'hex-corpus'
    # Remove the WAV metadata block. Keep every audio sample.
    prepare(folder, [('hjfk', HEX/'android/app/src/diagnostics/assets/speed-test.wav',
                      'And so, my fellow Americans, ask not what your country can do for you, '
                      'ask what you can do for your country.',
                      '59dfb9a4acb36fe2a2affc14bacbee2920ff435cb13cc314a08c13f66ba7860e',
                      'a29462b8ebd467318000e683b9117ade46230d3255ed2024e7db894abd9b38c9')])
    src = HEX/'tests/fixtures/vocabulary'
    raw = (src/'manifest.json').read_bytes().replace(b'\r\n', b'\n')
    if digest(raw) != '86e1cae2e4284f3a0ef52e82bea374cf787268276d02b70539c438934aa3894b':
        raise ValueError('Unexpected Hex vocabulary manifest revision')
    cases = [(f'hv{i:03}', src / c['audio'], c['expected'], c['sha256'], None)
             for i, c in enumerate(json.loads(raw)['clips'], 1)]
    prepare(folder / 'vocabulary', cases)


if __name__ == '__main__':
    main()
