"""Build a standalone HTML report from collect.py output. No browser network requests."""
import argparse
import csv
import html
import json
from pathlib import Path

p = argparse.ArgumentParser(description=__doc__)
p.add_argument('report', type=Path)
args = p.parse_args()
folder = args.report/'data'
cards = {}
clips = {}
for path in sorted(folder.glob('*.json')):
    if not path.with_suffix('.jsonl').is_file():
        continue
    doc = json.loads(path.read_bytes())
    suite = doc['suite']
    with (folder/f'{suite}.tsv').open(encoding='utf-8-sig') as f:
        clips[suite] = list(csv.DictReader(f, delimiter='\t'))
    cards[path.stem] = doc
    doc['rows'] = [[r['engine'], r['id'], r['run'], r['ms'], r['text'], r.get('source', '')]
                   for r in map(json.loads, path.with_suffix('.jsonl').read_text('utf8').splitlines())]
payload = json.dumps([cards, clips], separators=(',', ':'), ensure_ascii=False).replace('<', '\\u003c')
base = Path(__file__).with_name('report.html').read_text('utf8')
licenses = '\n\n'.join((folder/name).read_text('utf8') for name in ['Hex-LICENSE.txt','FLEURS-LICENSE.txt'])
(args.report/'index.html').write_text(base.replace('@@LICENSE@@', html.escape(licenses))
                                      .replace('@@DATA@@', payload), encoding='utf8')
