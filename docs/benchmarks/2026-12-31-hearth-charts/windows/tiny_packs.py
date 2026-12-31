"""Replay each additional English-capable TinyASR pack on the pinned Windows runner."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
sys.path.insert(0, str(ROOT / 'scripts/speech/hex-compare'))
import score

def main():
    catalog = json.loads((ROOT/'desktop-data/src/main/resources/desktop-models.json').read_text('utf-8'))
    base = ROOT/'build/tinyasr/models'
    corpus = ROOT/'build/hex-match/corpus'
    reference = ROOT/'docs/benchmarks/2026-12-28-hex/data/fleurs.tsv'
    assert score.corpus(corpus/'manifest.tsv', True) == score.corpus(reference, False)
    target = HERE/'tiny-packs.jsonl'
    with TemporaryDirectory(dir=ROOT/'build') as temp:
        files = []
        for model in catalog['models']:
            if model['family'] != 'TinyASR' or 'en' not in model['languages']:
                continue
            if model['id'] == 'tinyasr-en-es-it-pt':
                continue  # Already measured by the same production runner on Dec 28.
            pack=None
            for part in model['artifacts']:
                path = base/part['filename']
                with path.open('rb') as f:
                    assert hashlib.file_digest(f, 'sha256').hexdigest()==part['sha256']
                if path.name.endswith('.tzf.gz'):
                    pack = path
            assert pack is not None
            output = Path(temp)/(model['id']+'.jsonl')
            subprocess.run([sys.executable,'-B',str(ROOT/'scripts/speech/hex-compare/windows/run.py'),
                            '--engines','tinyasr','--model',str(pack),'--output',str(output)],check=True)
            rows = [json.loads(s) for s in output.read_text('utf-8').splitlines()]
            assert len(rows)==22
            for row in rows:
                row.update(engine=model['id'], model_id=model['id'])
            files.extend(rows)
            print(model['id'], 'done', flush=True)
        assert len(files)==88
        target.write_text(''.join(json.dumps(row,ensure_ascii=False)+'\n' for row in files),
                          encoding='utf-8',newline='\n')

if __name__=='__main__':
    main()
