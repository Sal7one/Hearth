#!/usr/bin/env python3
"""Offline TinyASR ABI smoke check for every pinned pack, plus four real FLEURS clips.

python scripts/tinyasr/smoke.py --library build/tinyasr/hearth_tinyasr.dll
Use a local build of the native plugin. No headset, API access or Python packages required.
"""

import argparse
import ctypes as c
from difflib import SequenceMatcher
import hashlib
import json
from pathlib import Path
import struct
import wave

ROOT = Path(__file__).resolve().parents[2]
BENCH = ROOT / 'app/src/main/assets/benchmark'
CLIPS = {('en-es-it-pt', 'en'): 'en', ('en-ru-uk', 'ru'): 'ru',
         ('ar', 'ar'): 'ar', ('zh', 'zh-hans'): 'zh'}

# common-jni/src/main/cpp/speech/backend_abi.h
String, Handle, Int = c.c_char_p, c.c_void_p, c.c_int32


class Config(c.Structure):
    _fields_ = [('size', c.c_uint32),
                *((key, String) for key in ('model', 'frontend', 'encoder', 'decoder', 'tokenizer', 'language')),
                ('threads', Int), ('right_context', Int), ('max_utterance_ms', Int), ('silence_ms', Int),
                ('threshold', c.c_float), ('acceleration', String), ('cache', String)]


class Caption(c.Structure):
    _fields_ = [('size', c.c_uint32), ('text', String), ('language', String),
                ('final', Int), ('samples', c.c_int64)]


class Backend(c.Structure):
    _fields_ = [
        ('version', c.c_uint32), ('size', c.c_uint32), ('id', String), ('revision', String),
        ('create', c.CFUNCTYPE(Int, c.POINTER(Config), c.POINTER(Handle))),
        ('destroy', c.CFUNCTYPE(None, Handle)),
        ('push', c.CFUNCTYPE(Int, Handle, c.POINTER(c.c_float), c.c_size_t)),
        ('next', c.CFUNCTYPE(Int, Handle, c.POINTER(Caption), c.POINTER(Int))),
        ('finish', c.CFUNCTYPE(Int, Handle)), ('reset', c.CFUNCTYPE(Int, Handle)),
        ('error', c.CFUNCTYPE(String)), ('execution_info', c.CFUNCTYPE(String, Handle)),
    ]


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def verified(path, expected):
    with path.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    require(digest == expected['sha256'] and path.stat().st_size == expected.get('bytes', path.stat().st_size),
            f'Integrity check failed for {path.name}')
    return path


def recording(language):
    suite = json.loads((BENCH / 'benchmark-suite.json').read_text(encoding='utf-8'))
    case = next(item for item in suite['cases'] if item['id'] == f'fleurs-{language}-1994')
    with wave.open(str(verified(BENCH / case['audio'], case))) as wav:
        require((wav.getframerate(), wav.getnchannels(), wav.getsampwidth()) == (16000, 1, 2),
                'Expected 16 kHz mono PCM16')
        pcm = wav.readframes(wav.getnframes())
    return [s / 32768 for s, in struct.iter_unpack('<h', pcm)], case['reference']


def exercise(api, model, vad, source, clip):
    def check(code):
        if code:
            raise RuntimeError(f'{model.name} [{source}] {api.error().decode()}')

    config = Config(c.sizeof(Config), str(model).encode(), str(vad).encode(), b'', b'', b'',
                    source.encode(), 2, 3, 4000, 600, -45, b'cpu', b'')
    session = Handle()
    check(api.create(c.byref(config), c.byref(session)))
    require(session, 'No TinyASR handle')
    try:
        require(api.execution_info(session).startswith(b'CPU'), 'Wrong execution device')
        samples, reference = recording(clip) if clip else ([0.0] * 1600, None)
        previous = drafts = 0
        finals = []
        accepted = 0
        while True:
            block = samples[accepted:accepted + 1600]
            if block:
                check(api.push(session, (c.c_float * len(block))(*block), len(block)))
                accepted += len(block)
            else:
                check(api.finish(session))
            for index in range(65):
                event, ready = Caption(c.sizeof(Caption)), Int()
                check(api.next(session, c.byref(event), c.byref(ready)))
                if ready.value == 0:
                    break
                require(index < 64 and event.size == c.sizeof(Caption), 'Invalid or unbounded output')
                require(previous <= event.samples <= accepted, 'Invalid event timestamp')
                previous = event.samples
                require(event.language == config.language, 'Unexpected recognition language')
                text = event.text.decode().strip()
                if text and event.final:
                    require(text not in finals, 'Repeated final in a single reference sentence')
                    finals.append(text)
                elif text:
                    require(block, 'Draft after finish')
                    drafts += 1
            if not block:
                break
        check(api.reset(session))
        check(api.finish(session))
        event, ready = Caption(c.sizeof(Caption)), Int()
        check(api.next(session, c.byref(event), c.byref(ready)))
        require(ready.value == 0, 'Stale transcript after reset')
    finally:
        api.destroy(session)

    if not clip:
        require(not finals and not drafts, f'{model.name} [{source}] recognized speech in silence')
        return
    require(drafts and finals, f'{source} missing drafts or final speech')
    # A basic language sanity check, not a word-error benchmark.
    def letters(text):
        return ''.join(ch for ch in text.casefold() if ch.isalnum())
    match = SequenceMatcher(None, letters(reference), letters(' '.join(finals))).find_longest_match()
    require(match.size >= 4, f'{source} no recognizable reference fragment')
    print(f'{clip} [{source}] FLEURS 1994: {drafts} drafts, {len(finals)} final(s)', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--library', type=Path, required=True)
    parser.add_argument('--models', type=Path, default=ROOT / 'build/tinyasr/models')
    args = parser.parse_args()
    catalog = json.loads((ROOT / 'docs/models/tinyasr.json').read_text(encoding='utf-8'))
    library = c.CDLL(str(args.library.resolve(strict=True)))
    entry = library.hearth_speech_backend_v1
    entry.argtypes, entry.restype = [], c.POINTER(Backend)
    api = entry().contents
    require(api.version == 2 and api.size == c.sizeof(Backend) and api.id == b'tinyasr' and
            api.revision == catalog['runtimeRevision'].encode(), 'Unexpected backend ABI or revision')
    directory = args.models.resolve()
    vad = verified(directory / catalog['vad']['filename'], catalog['vad'])
    pairs = set()
    for pack in catalog['packs']:
        model = verified(directory / pack['model']['filename'], pack['model'])
        for source in pack['languages']:
            pair = pack['slug'], source
            require(pair not in pairs, f'Duplicate catalog entry {pair}')
            exercise(api, model, vad, source, CLIPS.get(pair))
            pairs.add(pair)
    packs = len({slug for slug, _ in pairs})
    languages = len({lang for _, lang in pairs})
    require((packs, languages, len(pairs)) == (38, 94, 100) and CLIPS.keys() <= pairs,
            'TinyASR catalog changed. Review the smoke coverage.')
    print(f'PASS: {packs} packs, {languages} unique language tags, {len(pairs)} sessions, {len(CLIPS)} speech clips')


if __name__ == '__main__':
    main()
