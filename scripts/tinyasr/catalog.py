#!/usr/bin/env python3
"""Regenerate one KMP catalogue and the desktop build input from verified publisher files."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / 'docs/models/tinyasr.json'
KOTLIN = ROOT / 'hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/models/TinyAsrCatalog.kt'
REVISION = '7a22af6ecb5b28aab96afb92be6b528b079a4d7d'
RUNTIME_REVISION = '39021c5372df3d311c9968583c60331e03ab097b'
MODEL_CARD = 'https://huggingface.co/TelegramMessenger/TinyASR'
FIRST = ['en-es-it-pt', 'en-ru-uk', 'ar', 'zh']
NAMES = dict(pair.split(':', 1) for pair in """
af:Afrikaans
am:Amharic
ar:Arabic
ar-eg:Egyptian Arabic
ar-levantine:Levantine Arabic
ar-gulf:Gulf Arabic
ar-iq:Iraqi Arabic
ar-ma:Moroccan Arabic
ar-dz:Algerian Arabic
ar-tn:Tunisian Arabic
ar-ly:Libyan Arabic
ar-sd:Sudanese Arabic
ar-ye:Yemeni Arabic
ar-mr:Mauritanian Arabic
as:Assamese
az:Azerbaijani
ba:Bashkir
be:Belarusian
bg:Bulgarian
bn:Bengali
bs:Bosnian
cs:Czech
da:Danish
de:German
el:Greek
en:English
es:Spanish
et:Estonian
fa:Persian
fi:Finnish
fr:French
gu:Gujarati
he:Hebrew
hi:Hindi
hi-deva:Hindi (Devanagari)
hr:Croatian
hu:Hungarian
hy:Armenian
id:Indonesian
is:Icelandic
it:Italian
ja:Japanese
ja-hira:Japanese (Hiragana)
ja-kana:Japanese (Katakana)
ka:Georgian
kk:Kazakh
km:Khmer
kn:Kannada
ko:Korean
ku-kurmanji:Kurdish (Kurmanji)
ku-sorani:Kurdish (Sorani)
ky:Kyrgyz
lo:Lao
lt:Lithuanian
lv:Latvian
mk:Macedonian
ml:Malayalam
mn:Mongolian
mr:Marathi
mr-deva:Marathi (Devanagari)
ms:Malay
my:Burmese
nl:Dutch
no-bokmal:Norwegian (Bokmål)
no-nynorsk:Norwegian (Nynorsk)
or:Odia
pa:Punjabi
pl:Polish
pt:Portuguese
ro:Romanian
ru:Russian
si:Sinhala
sk:Slovak
sl:Slovenian
sq:Albanian
sr:Serbian
sr-latn:Serbian (Latin)
sv:Swedish
ta:Tamil
te:Telugu
tg:Tajik
th:Thai
tk:Turkmen
tr:Turkish
tt:Tatar
uk:Ukrainian
ur:Urdu
uz-latn:Uzbek (Latin)
uz-latin-russian:Uzbek (Latin and Russian)
uz-cyrl:Uzbek (Cyrillic)
vi:Vietnamese
yue:Cantonese
zh-hans:Chinese (Simplified)
zh-hant:Chinese (Traditional)
""".strip().splitlines())


def language_table(path):
    # Read the same two configuration maps as tinyasr::model, before the tensor data.
    with gzip.open(path, 'rb') as stream:
        def integer():
            return int.from_bytes(stream.read(4), 'little')

        def string():
            return stream.read(int.from_bytes(stream.read(2), 'little')).decode()

        if stream.read(4) not in (b'TZF3', b'TZF4', b'TZF5', b'TZF6', b'TZF7'):
            raise ValueError(path)
        config = {string(): integer() for _ in range(integer())}
        tags = {string(): string() for _ in range(integer())}
        return [tags[f'lang.{index}'].lower().replace('_', '-').replace('å', 'a')
                for index in range(config['n_langs'])]


def from_publisher(directory):
    meta = json.loads((directory / 'meta.json').read_text(encoding='utf-8-sig'))
    if meta['sha'] != REVISION or meta['id'] != 'TelegramMessenger/TinyASR':
        raise ValueError('Unexpected publisher or revision')
    records = {item['rfilename']: item for item in meta['siblings']}

    def record(name):
        item = records['models/' + name]
        path = directory / 'models' / name
        with path.open('rb') as f:
            digest = hashlib.file_digest(f, 'sha256').hexdigest()
        if digest != item['lfs']['sha256'] or path.stat().st_size != item['size']:
            raise ValueError(f'Wrong publisher bytes for {name}')
        return dict(filename=name, bytes=item['size'], sha256=digest,
                    url=f'{MODEL_CARD}/resolve/{REVISION}/models/{name}')

    packs = []
    for filename in sorted(records):
        if not filename.startswith('models/') or not filename.endswith('.tzf.gz'):
            continue
        slug = Path(filename).name.removesuffix('.tzf.gz')
        model = record(Path(filename).name)
        langs = language_table(directory / filename)
        special = {'ar': 'Arabic and dialects', 'zh': 'Chinese', 'ku': 'Kurdish', 'uz': 'English / Uzbek',
                   'nl-sv-no-da-is-af': 'Dutch / Swedish / Norwegian / Danish / Icelandic / Afrikaans'}
        label = special.get(slug) or ' / '.join(NAMES[c] for c in slug.split('-'))
        packs.append(dict(id='tinyasr-' + slug, slug=slug, label='TinyASR · ' + label, languages=langs, model=model))
    packs.sort(key=lambda p: FIRST.index(p['slug']) if p['slug'] in FIRST else len(FIRST))
    return dict(revision=REVISION, runtimeRevision=RUNTIME_REVISION, source=MODEL_CARD,
                license='GPL-3.0', vad=record('silero_vad.onnx.gz'), packs=packs)


def kotlin(data):
    def file(f):
        expected = f"{MODEL_CARD}/resolve/{REVISION}/models/{f['filename']}"
        if f['url'] != expected:
            raise ValueError(f['url'])
        return f'TinyAsrFile("{f["filename"]}", {f["bytes"]}L, "{f["sha256"]}")'

    assert len({p['id'] for p in data['packs']}) == len(data['packs']) == 38
    assert {code for p in data['packs'] for code in p['languages']} == set(NAMES)
    assert data['runtimeRevision'] == RUNTIME_REVISION and data['revision'] == REVISION
    result = f'''// Generated by scripts/tinyasr/catalog.py from docs/models/tinyasr.json.
package com.sal7one.hearth.core.models

data class TinyAsrFile(val filename: String, val bytes: Long, val sha256: String) {{
    val url: String get() = "{MODEL_CARD}/resolve/${{TinyAsrCatalog.REVISION}}/models/$filename"
}}

data class TinyAsrPack(
    val slug: String, val label: String, val languages: List<String>, val model: TinyAsrFile,
) {{
    val id: String get() = "tinyasr-$slug"
}}

object TinyAsrCatalog {{
    const val REVISION = "{REVISION}"
    const val RUNTIME_REVISION = "{RUNTIME_REVISION}"
    val vad = {file(data['vad'])}
    val packs = listOf(
'''
    for p in data['packs']:
        assert p['id'] == 'tinyasr-' + p['slug'] and p['model']['filename'] == p['slug'] + '.tzf.gz'
        langs = ', '.join(json.dumps(c) for c in p['languages'])
        result += f'        TinyAsrPack("{p["slug"]}", "{p["label"]}", listOf({langs}),\n            {file(p["model"])}),\n'
    result += '    )\n    private val byId = packs.associateBy { it.id }\n'
    result += '    fun find(id: String): TinyAsrPack? = byId[id]\n'
    result += '''    /** Keep writing systems and dialects in ASR. Translate using the ISO language. */
    fun translationLanguage(tag: String): String = when (val code = tag.lowercase()) {
        "no-bokmal" -> "nb"
        "no-nynorsk" -> "nn"
        else -> code.substringBefore('-')
    }

    fun languageLabel(code: String): String = when (code.lowercase()) {
'''
    for code, label in NAMES.items():
        result += f'        "{code}" -> "{label}"\n'
    return result + '        else -> code\n    }\n}\n'


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--publisher', type=Path, help='Directory containing meta.json and verified models/*.gz')
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    data = from_publisher(args.publisher) if args.publisher else json.loads(SOURCE.read_text(encoding='utf8'))
    for dest, text in [(SOURCE, json.dumps(data, indent=2, ensure_ascii=False) + '\n'), (KOTLIN, kotlin(data))]:
        if args.check:
            if dest.read_text(encoding='utf8') != text:
                raise SystemExit(f'Catalogue drift: {dest}')
        else:
            dest.write_text(text, encoding='utf8', newline='\n')
    print(f"{len(data['packs'])} speech packs, {len(NAMES)} unique source tags and Silero VAD")
