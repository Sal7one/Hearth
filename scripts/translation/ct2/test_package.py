#!/usr/bin/env python3
"""Offline unit tests for scripts/translation/ct2/package.py."""
import hashlib
import importlib.util
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

SCRIPT = Path(__file__).with_name('package.py')
ROOT = SCRIPT.resolve().parents[3]
SPEC = importlib.util.spec_from_file_location('ct2_package', SCRIPT)
ct2_package = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(ct2_package)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class Ct2PackageTest(unittest.TestCase):
    def _synthetic_melser_inventory(self, root: Path):
        payloads = {
            'model.bin': (b'melser-model-int8-payload', 'ctranslate2/tiny-en-es-int8/model.bin'),
            'config.json': (b'{"add_source_eos":false,"decoder_start_token":"</s>"}', 'ctranslate2/tiny-en-es-int8/config.json'),
            'shared_vocabulary.json': (b'["</s>","<unk>"]', 'ctranslate2/tiny-en-es-int8/shared_vocabulary.json'),
            'src.spm.model': (b'melser-source-spm-content', 'ctranslate2/tiny-en-es-int8/source.spm'),
            'tgt.spm.model': (b'melser-target-spm-content-distinct', 'ctranslate2/tiny-en-es-int8/target.spm'),
        }
        inventory = {
            'schemaVersion': 1,
            'category': 'translation',
            'models': [
                {
                    'id': 'ct2-melser-v67-en-es',
                    'family': 'melser',
                    'components': [
                        {
                            'filename': local_name,
                            'remoteFilename': remote_name,
                            'bytes': len(content),
                            'sha256': sha256_bytes(content),
                            'required': True,
                        }
                        for local_name, (content, remote_name) in payloads.items()
                    ],
                },
            ],
        }
        inventory_path = root / 'translation.json'
        inventory_path.write_text(json.dumps(inventory), encoding='utf-8')
        return inventory_path, payloads

    def test_packages_melser_mapping_upstream_spm_basenames_to_local_zip_entries(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            inventory_path, payloads = self._synthetic_melser_inventory(root)
            source_dir = root / 'downloaded'
            source_dir.mkdir()
            for local_name, (content, remote_name) in payloads.items():
                (source_dir / Path(remote_name).name).write_bytes(content)

            out_zip = root / 'out' / 'melser-v67-en-es.zip'
            result = ct2_package.package_model('ct2-melser-v67-en-es', source_dir, out_zip, inventory_path=inventory_path)
            self.assertEqual(out_zip, result)

            with zipfile.ZipFile(out_zip, 'r') as archive:
                names = archive.namelist()
                self.assertTrue(all('/' not in name and '\\' not in name for name in names))
                self.assertEqual(
                    set(names),
                    {'hearth-translation.json', 'model.bin', 'config.json', 'shared_vocabulary.json', 'src.spm.model', 'tgt.spm.model'},
                )
                self.assertEqual(
                    json.loads(archive.read('hearth-translation.json').decode('utf-8')),
                    {'schemaVersion': 1, 'modelId': 'ct2-melser-v67-en-es'},
                )
                for local_name, (content, _) in payloads.items():
                    actual = archive.read(local_name)
                    self.assertEqual(actual, content)
                    self.assertEqual(sha256_bytes(actual), sha256_bytes(content))

    def test_packages_melser_when_input_already_uses_local_spm_names(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            inventory_path, payloads = self._synthetic_melser_inventory(root)
            source_dir = root / 'local-names'
            source_dir.mkdir()
            for local_name, (content, _) in payloads.items():
                (source_dir / local_name).write_bytes(content)

            out_zip = root / 'melser-local.zip'
            ct2_package.package_model('ct2-melser-v67-en-es', source_dir, out_zip, inventory_path=inventory_path)
            with zipfile.ZipFile(out_zip, 'r') as archive:
                self.assertEqual(archive.read('src.spm.model'), payloads['src.spm.model'][0])
                self.assertEqual(archive.read('tgt.spm.model'), payloads['tgt.spm.model'][0])

    def test_rejects_missing_wrong_size_wrong_hash_swapped_spm_and_existing_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            inventory_path, payloads = self._synthetic_melser_inventory(root)

            def prepare_dir(name: str) -> Path:
                directory = root / name
                directory.mkdir()
                for _, (content, remote_name) in payloads.items():
                    (directory / Path(remote_name).name).write_bytes(content)
                return directory

            # Missing file
            missing_dir = prepare_dir('missing')
            (missing_dir / 'target.spm').unlink()
            missing_zip = root / 'missing.zip'
            with self.assertRaisesRegex(ValueError, 'Missing component'):
                ct2_package.package_model('ct2-melser-v67-en-es', missing_dir, missing_zip, inventory_path=inventory_path)
            self.assertFalse(missing_zip.exists())

            # Wrong byte size
            truncated_dir = prepare_dir('truncated')
            (truncated_dir / 'model.bin').write_bytes(payloads['model.bin'][0][:-1])
            truncated_zip = root / 'truncated.zip'
            with self.assertRaisesRegex(ValueError, 'Missing/truncated'):
                ct2_package.package_model('ct2-melser-v67-en-es', truncated_dir, truncated_zip, inventory_path=inventory_path)
            self.assertFalse(truncated_zip.exists())

            # Same byte size, wrong SHA-256
            corrupt_dir = prepare_dir('corrupt')
            (corrupt_dir / 'model.bin').write_bytes(b'X' * len(payloads['model.bin'][0]))
            corrupt_zip = root / 'corrupt.zip'
            with self.assertRaisesRegex(ValueError, 'Checksum differs'):
                ct2_package.package_model('ct2-melser-v67-en-es', corrupt_dir, corrupt_zip, inventory_path=inventory_path)
            self.assertFalse(corrupt_zip.exists())

            # Swapped source.spm / target.spm
            swapped_dir = prepare_dir('swapped')
            (swapped_dir / 'source.spm').write_bytes(payloads['tgt.spm.model'][0])
            (swapped_dir / 'target.spm').write_bytes(payloads['src.spm.model'][0])
            swapped_zip = root / 'swapped.zip'
            with self.assertRaises(ValueError):
                ct2_package.package_model('ct2-melser-v67-en-es', swapped_dir, swapped_zip, inventory_path=inventory_path)
            self.assertFalse(swapped_zip.exists())

            # Pre-existing output file
            valid_dir = prepare_dir('existing-out')
            existing_zip = root / 'already-exists.zip'
            existing_zip.write_bytes(b'keep-existing')
            with self.assertRaises(FileExistsError):
                ct2_package.package_model('ct2-melser-v67-en-es', valid_dir, existing_zip, inventory_path=inventory_path)
            self.assertEqual(existing_zip.read_bytes(), b'keep-existing')

    def test_packages_real_melser_assets_when_present_on_disk(self):
        melser_dir = ROOT / 'build/overlay-voxnexus/melser'
        if not melser_dir.is_dir():
            self.skipTest(f'Real Melser assets not present at {melser_dir}')

        expected_hashes = {
            'model.bin': (71044937, '27f9a348676b550a14c742c917e306f7bbfc9d637cc388f177de2e7d837b1e5d'),
            'config.json': (223, '8f6496adfc930cbfecbe8281112197705c488fab47d34b4829b06d7f478909af'),
            'shared_vocabulary.json': (1276136, '040e48c9d00734f48506e052695837720bd1f6aa01c70636cde83038362baf19'),
            'src.spm.model': (801636, '4dd547c24816a335e7b0b2e63376a8f1b3cbfc671eda5ab808dd44fdadaa8791'),
            'tgt.spm.model': (825924, 'e236ee6d866b635c0142114f8647f39831f9d92534aa2aad75c942f6a78ad0e3'),
        }
        with tempfile.TemporaryDirectory() as tmp:
            out_zip = Path(tmp) / 'ct2-melser-v67-en-es.zip'
            ct2_package.package_model('ct2-melser-v67-en-es', melser_dir, out_zip)
            with zipfile.ZipFile(out_zip, 'r') as archive:
                names = archive.namelist()
                self.assertEqual(len(names), 6)
                self.assertEqual(set(names), set(expected_hashes) | {'hearth-translation.json'})
                self.assertEqual(
                    json.loads(archive.read('hearth-translation.json').decode('utf-8')),
                    {'schemaVersion': 1, 'modelId': 'ct2-melser-v67-en-es'},
                )
                total_bytes = 0
                for name, (expected_size, expected_sha) in expected_hashes.items():
                    info = archive.getinfo(name)
                    self.assertEqual(info.file_size, expected_size)
                    digest = hashlib.sha256()
                    with archive.open(name, 'r') as entry:
                        for block in iter(lambda: entry.read(1024 * 1024), b''):
                            digest.update(block)
                    self.assertEqual(digest.hexdigest(), expected_sha)
                    total_bytes += info.file_size
                self.assertEqual(total_bytes, 73948856)


if __name__ == '__main__':
    unittest.main()
