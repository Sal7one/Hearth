#!/usr/bin/env python3
"""Create an offline-import ZIP from already-downloaded pinned CT2 assets. Never fetches weights."""
from pathlib import Path
import argparse, hashlib, json, zipfile

ROOT = Path(__file__).resolve().parents[3]
DEFAULT_INVENTORY = ROOT / 'docs/handoff/models/translation.json'
SUPPORTED_MODELS = (
    'ct2-quickmt-en-ar',
    'ct2-quickmt-ar-en',
    'ct2-small100-int8',
    'ct2-melser-v67-en-es',
    'ct2-jisr-50m-en-ar',
    'ct2-jisr-50m-ar-en',
    'ct2-jisr-50m-en-ar-int8',
    'ct2-jisr-50m-ar-en-int8',
)


def components_for_model(data, model_id):
    if model_id.startswith('ct2-quickmt-'):
        selected = next(m for m in data['models'] if m['family'] == 'quickmt')
        prefix = model_id.removeprefix('ct2-quickmt-') + '/'
        return [dict(c, filename=c['filename'].removeprefix(prefix))
                for c in selected['components'] if c['filename'].startswith(prefix)]
    if model_id.startswith('ct2-jisr-'):
        selected = next(m for m in data['models'] if m['family'] == 'jisr-mt')
        return next(p['components'] for p in selected['conversionProfiles'] if p['modelId'] == model_id)
    if model_id == 'ct2-melser-v67-en-es':
        selected = next(m for m in data['models'] if m['family'] == 'melser' and m['id'] == model_id)
        return list(selected['components'])
    if model_id == 'ct2-small100-int8':
        return list(next(m for m in data['models'] if m['family'] == 'small100')['components'])
    raise ValueError(f'Unsupported CT2 model id: {model_id}')


def resolve_component_path(directory, component):
    local_name = component['filename']
    if not local_name or '/' in local_name or '\\' in local_name or local_name in ('.', '..'):
        raise ValueError(f'Unsafe CT2 archive entry name: {local_name}')
    candidates = [directory / local_name]
    remote = component.get('remoteFilename')
    if remote:
        remote_name = Path(remote).name
        if remote_name and remote_name != local_name:
            candidates.append(directory / remote_name)
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    tried = ' or '.join(str(path) for path in candidates)
    raise ValueError(f'Missing component {local_name}: looked for {tried}')


def sha256_file(path):
    digest = hashlib.sha256()
    with path.open('rb') as source:
        for block in iter(lambda: source.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def package_model(model_id, directory, output, inventory_path=DEFAULT_INVENTORY):
    # Parse the reviewed machine-readable source inventory; precision does not create a family.
    data = json.loads(Path(inventory_path).read_text(encoding='utf-8'))
    components = components_for_model(data, model_id)
    resolved = []
    for component in components:
        file = resolve_component_path(Path(directory), component)
        if not file.is_file() or file.stat().st_size != component['bytes']:
            raise ValueError(f'Missing/truncated {file}')
        if sha256_file(file) != component['sha256']:
            raise ValueError(f'Checksum differs: {file}')
        resolved.append((file, component['filename']))
    output = Path(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, 'x', compression=zipfile.ZIP_STORED) as archive:
        archive.writestr('hearth-translation.json', json.dumps({'schemaVersion': 1, 'modelId': model_id}))
        for file, entry_name in resolved:
            archive.write(file, entry_name)
    return output


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('model_id', choices=SUPPORTED_MODELS)
    parser.add_argument('directory', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args(argv)
    print(package_model(args.model_id, args.directory, args.output))


if __name__ == '__main__':
    main()
