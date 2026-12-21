"""Prepare the publisher-pinned Vosk and SMaLL-100 files for the offline Quest APK."""
import hashlib
import json
from pathlib import Path
import re
import stat
import tempfile
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / 'common-jni/src/main/java/com/sal7one/common_jni/translation/Ct2Catalog.kt'
DEST = ROOT / 'build/quest-models/ct2-small100-int8'
NAMES = {'model.bin', 'config.json', 'sentencepiece.bpe.model', 'shared_vocabulary.json'}


def speech_model():
    name = 'vosk-model-small-en-us-0.15'
    catalog = json.loads((ROOT / 'desktop-data/src/main/resources/desktop-models.json').read_text(encoding='utf-8'))
    spec = next(item for item in catalog['models'] if item['id'] == name)
    archive, = spec['artifacts']
    url = f'https://alphacephei.com/vosk/models/{name}.zip'
    if url != archive['url'] or spec['archive']['root'] != name:
        raise ValueError('Unexpected speech publisher')
    local = DEST.parent / archive['filename']
    if not local.is_file():
        print('Fetching', name, flush=True)
        with urllib.request.urlopen(url, timeout=90) as response:
            data = response.read(archive['bytes'] + 1)
        if len(data) != archive['bytes'] or hashlib.sha256(data).hexdigest() != archive['sha256']:
            raise ValueError('Publisher Vosk ZIP does not match the Hearth pin')
        local.write_bytes(data)
    if local.stat().st_size != archive['bytes'] or hashlib.sha256(local.read_bytes()).hexdigest() != archive['sha256']:
        raise ValueError('Invalid cached Vosk ZIP')
    digest = hashlib.sha256(b'model-tree-sha256-v1\x00')
    with zipfile.ZipFile(local) as package:
        files = sorted((f for f in package.infolist() if not f.is_dir()), key=lambda f: f.filename)
        if len(files) > 128 or sum(f.file_size for f in files) != spec['archive']['expandedBytes']:
            raise ValueError('Unexpected speech package size')
        seen = set()
        for item in files:
            parts = item.filename.split('/')
            if (parts[0] != name or len(parts) < 2 or any(p in ('', '.', '..') or '\\' in p or ':' in p for p in parts)
                    or stat.S_IFMT(item.external_attr >> 16) not in (0, stat.S_IFREG) or item.filename in seen):
                raise ValueError('Unexpected archive entry')
            seen.add(item.filename)
            path = '/'.join(parts[1:]).encode()
            data = package.read(item)
            digest.update(len(path).to_bytes(8, 'big') + path + len(data).to_bytes(8, 'big') + hashlib.sha256(data).digest())
        if digest.hexdigest() != spec['archive']['treeSha256']:
            raise ValueError('Unexpected speech tree')
        for item in files:
            path = DEST.parent / item.filename
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(package.read(item))
    print('Verified speech model', len(files), 'files')


def main():
    spec = CATALOG.read_text(encoding='utf-8').split('Ct2ModelSpec("ct2-small100-int8",', 1)[1].split('), "MIT"', 1)[0]
    pins = re.findall(r'Ct2File\("([^"]+)", (\d+)L, "([a-f0-9]{64})", "solavr/small100-ctranslate2-int8", "([a-f0-9]{40})"\)', spec)
    if len(pins) != 4 or {p[0] for p in pins} != NAMES or len({p[3] for p in pins}) != 1:
        raise ValueError('Unexpected SMaLL-100 catalogue. Review the package before downloading.')
    DEST.mkdir(parents=True, exist_ok=True)
    speech_model()
    for name, size, digest, revision in pins:
        path = DEST / name
        if path.is_file() and path.stat().st_size == int(size):
            with path.open('rb') as source:
                if hashlib.file_digest(source, 'sha256').hexdigest() == digest:
                    print('Verified cached', name)
                    continue
        url = f'https://huggingface.co/solavr/small100-ctranslate2-int8/resolve/{revision}/{name}'
        print('Fetching', name, size, flush=True)
        with tempfile.TemporaryDirectory(dir=DEST.parent) as temp:
            stage = Path(temp) / name
            sha = hashlib.sha256()
            with urllib.request.urlopen(url, timeout=90) as response, stage.open('xb') as dest:
                if not response.url.startswith('https://'):
                    raise ValueError('Unexpected redirect')
                while chunk := response.read(1024 * 1024):
                    if dest.tell() + len(chunk) > int(size):
                        raise ValueError('Oversize component')
                    sha.update(chunk)
                    dest.write(chunk)
            if stage.stat().st_size != int(size) or sha.hexdigest() != digest:
                raise ValueError(f'Package verification failed for {name}')
            stage.replace(path)
            print('Verified', name)


if __name__ == '__main__':
    main()
