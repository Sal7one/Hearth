"""Verify and package the offline report after render.cjs. No raw audio or models in ZIP."""
import csv
import re
import shutil
import struct
import zipfile
from collections import Counter
from pathlib import Path
from xml.etree.ElementTree import parse

HERE=Path(__file__).resolve().parent
BUILD=HERE.parents[2]/'build/hearth-charts'
def rows(name):
    with (HERE/name).open(encoding='utf-8') as f:
        return list(csv.DictReader(f))

def main():
    pngs=sorted(HERE.glob('0[1-5]-*.png'))
    assert len(pngs)==5
    svgs=[BUILD/(p.stem+'.svg') for p in pngs]
    for png,svg in zip(pngs,svgs):
        assert struct.unpack('>II',png.read_bytes()[16:24])==(3200,2160)
        root=parse(svg).getroot()
        assert root.attrib['viewBox']=='0 0 1600 1080'
        if png.name[1] in '123':
            labels=' '.join(root.itertext())
            assert all(x in labels for x in ('Parakeet 110M','TinyASR','Nemotron 3.5','Cohere Nano'))
    pdf=BUILD/'Hearth-speech-benchmarks.pdf'
    assert len(re.findall(rb'/Type\s*/Page\b',pdf.read_bytes()))==5
    assert not re.search(rb'(?i)(S:[/\\]+games|C:[/\\]+Users|file:/{3})',pdf.read_bytes())
    shell=(HERE/'index.html').read_text('utf-8')
    assert not re.search('@[A-Z]+@',shell)
    measures=rows('measurements.csv')
    coverage=rows('coverage.csv')
    for row in measures:
        assert (HERE.parent/row['source']).is_file(),row['source']
        if row['realtime']:
            assert abs(float(row['audio_ms'])/float(row['decode_ms'])-float(row['realtime']))<.00001
        if row['edits']:
            assert abs(float(row['error_pct'])-100*int(row['edits'])/int(row['units']))<.00001
    for p,n,c,f in [('Android',103,22,16),('Windows',90,20,11)]:
        local=[r for r in coverage if r['platform']==p and r['status']!='Cloud']
        observed=[r for r in local if r['status']=='Measured']
        assert len(local)==len(set(r['model_id'] for r in local))==n
        assert len(observed)==c and len(set(r['family'] for r in observed))==f
        assert all(len([r for r in observed if r['family']==label])>=1 for label in ['TinyASR','Parakeet'])
        selected=[r for r in measures if r['selected']=='yes' and r['platform']==p.lower()]
        assert {r['model_id'] for r in selected}=={r['model_id'] for r in observed}
        assert all(r['clips']=='7' and r['units']=='140' and r['language']=='en' for r in selected)
        print(p,Counter(r['status'] for r in local),f,'timed families')
    assert sum(bool(r['gpu_x']) for r in coverage)==4
    assert sum(r['status']=='Cloud' for r in coverage)==9
    assert sum(r['status']=='Thermal stop' for r in coverage)==1
    paths=pngs+[HERE/file for file in ['README.md','measurements.py','catalog.py','charts.py','gallery.html',
        'render.cjs','index.html','coverage.csv','measurements.csv','overview.py','verify.py',
        'windows/WindowsReplay.java','windows/README.md','windows/replay.py','windows/tiny_packs.py',
        'windows/results.json','windows/tiny-packs.jsonl']]
    archive=BUILD/'Hearth-benchmark-charts.zip'
    with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=7) as z:
        for file in paths:
            if file.suffix!='.png':
                assert not re.search(r'(?i)(S:[/\\]+games|C:[/\\]+Users|file:/{3})',file.read_text('utf-8')),file
            z.write(file,file.relative_to(HERE))
        for file in svgs:
            z.write(file,'SVG/'+file.name)
        z.write(pdf,pdf.name)
    with zipfile.ZipFile(archive,'r') as z:
        assert z.testzip() is None
        print(len(measures),'observations,',len(z.namelist()),'verified ZIP entries,',archive.stat().st_size,'bytes')
    shutil.copyfile(pdf, HERE/pdf.name)

if __name__=='__main__':
    main()
