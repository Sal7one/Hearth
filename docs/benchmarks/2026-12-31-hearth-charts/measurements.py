"""Read Hearth's pinned December speech replays. Run from any directory with Python 3.11+."""
import csv
import json
import re
import sys
from pathlib import Path
from statistics import median

HERE = Path(__file__).resolve().parent
BENCH = HERE.parent
REPO = BENCH.parents[1]
MATCH = BENCH / "2026-12-28-hex/data"
ARM = BENCH / "2026-12-29-production-i8mm/data"
SPEECH = BENCH / "2026-12-29-android-speech"
LIVE = BENCH / "2026-12-29-android-overlay/data"
LINK = f"https://github.com/Sal7one/Hearth/tree/main/docs/benchmarks/{HERE.name}/"
sys.path.insert(0, str(REPO / "scripts/speech/hex-compare"))
import score

def read(p):
    return p.read_text(encoding="utf-8-sig")

def obj(p):
    return json.loads(read(p))

def rows(p):
    return [json.loads(line) for line in read(p).splitlines() if line.strip()]

def table(p):
    return list(csv.DictReader(read(p).splitlines()))

def src(p):
    return p.relative_to(BENCH).as_posix()

ref = score.corpus(MATCH / "fleurs.tsv", False)
assert ref == score.corpus(SPEECH / "data/bench-en.tsv", False)
audio = sum(x for x,_ in ref.values())
words = sum(len(x) for _,x in ref.values())
assert audio == 55960 and words == 140
records = []

def add(chart, group, name, path, **fields):
    r = dict(chart=chart, group=group, model=name, source=src(path), **fields)
    records.append(r)
    return r

def eng(chart, group, name, path, ms, errors, passes, **fields):
    return add(chart, group, name, path, language="en", clips=7, audio_ms=audio,
               passes=passes, decode_ms=ms, realtime=audio/ms, metric="WER",
               units=words, edits=errors, error_pct=100*errors/words, **fields)

def measure(file, engine):
    rr = [r for r in rows(file) if r['engine']==engine and r['run']>0]
    runs = {}
    for r in rr:
        run = runs.setdefault(r['run'], {})
        assert r['id'] not in run and r['ms']>0
        run[r['id']] = r
    assert len(runs)==2 and all(set(idx)==set(ref) for idx in runs.values())
    edit = [sum(score.edits(ref[k][1],score.words(t['text'])) for k,t in run.items()) for run in runs.values()]
    assert len(set(edit)) == 1
    total = sum(median([run[k]['ms'] for run in runs.values()]) for k in ref)
    return dict(ms=total, errors=edit[0], passes=len(runs), peak_mib=max(r['rss_kib'] for r in rr)/1024,
                open_ms=median([r['load_ms'] for r in rr]), engine=engine)

# Map the download sizes from the companion table in the order of its model names.
sweep = BENCH / "2026-12-26-samsung-speech.csv"
sizes = {n: int(v) for n,v in re.findall(r"^\| (.*?) \| (\d+) MB \|", read(sweep.with_suffix(".md")),re.M)}
short = {
    "whisper-tiny-q5_1": ("Whisper Tiny","Whisper Tiny Q5_1"),
    "nemotron-3.5-asr-0.6b": ("Nemotron 3.5","Nemotron 3.5 ASR 0.6B"),
    "transcribepsy-250m-eu-sub-q8": ("TranscribePsy","TranscribePsy 250M"),
    "cohere-transcribe-2.0-nano": ("Cohere Nano Q4","Cohere Transcribe 2 Nano"),
    "fun-asr-mlt-nano-2512": ("Fun-ASR Nano","Fun-ASR MLT Nano"),
    "owsm-v4-base-102m": ("OWSM v4","OWSM v4 Base 102M"),
    "audar-asr-v1-flash": ("Audar Flash","Audar V1 Flash"),
    "cohere-transcribe-arabic-07-2026": ("Cohere Arabic","Cohere Transcribe Arabic"),
    "phonon-2": ("Phonon 2","Phonon 2"),
    "phonon-2.5": ("Phonon 2.5","Phonon 2.5"),
    "moonshine-tiny-en-v2": ("Moonshine Tiny","Moonshine Tiny EN"),
    "omnilingual-ctc-300m-v2-int8": ("Omnilingual","Omnilingual CTC 300M v2"),
    "qwen3-asr-0.6b": ("Qwen3-ASR","Qwen3-ASR 0.6B"),
    "vosk-small-en-us-0.15": ("Vosk Small","Vosk Small US English 0.15"),
}
broad={}
for r in table(sweep):
    if r["recommended"]!="True" and not r["model"].startswith("vosk-"): continue
    name, full = short[r["model"]]
    assert r['status']=='ok' and r['hardware']=='CPU' and int(r['attempts'])==2
    broad[name] = eng(1,"Samsung CPU sweep",name,sweep,float(r['seconds'])*1000,
            round(float(r['wer_pct'])*1.4),2,second_pass_edits=round(float(r['second_wer_pct'])*1.4),
            download_mb=sizes[full],peak_mib=float(r['peak_mib']),open_ms=float(r['median_load_s'])*1000,
            engine=r['model'],setting=r['config'])
assert len(broad)==14

win = {}
p = MATCH/'production-windows.json'
prod = obj(p)
manifest = {m['sha256']:m["bytes"] for m in obj(MATCH/'hex-weights.json')["models"]}
weights = {m['name']:m['bytes'] for m in obj(MATCH/'hearth-weights.json')}
packages={}
for key,name in zip(['parakeet-110m','parakeet-unified','cohere-nano-q8'],
                    ['Parakeet 110M','Parakeet Unified','Cohere Nano Q8']):
    model=prod['results'][key]
    packages[name] = manifest[next(iter(model["weights_sha256"].values()))]/1e6
    assert model["cpu"]["transcripts"]==model["vulkan"]["transcripts"]
    for hw in ["cpu","vulkan"]:
        run=model[hw]
        t=run['timing']
        ms=sum(median(t["clip_ms"][id]) for id in ref)
        e=sum(score.edits(ref[k][1],score.words(run['transcripts'][k])) for k in ref)
        assert abs(t["fleurs_ms"]-ms)<0.001 and not t["changed_transcripts"] and e==run['fleurs']['edits']
        win.setdefault(name,{})[hw]=eng(2,"Windows production",name,p,ms,e,prod['passes'],
                                    engine=hw,open_ms=t["open_ms"],download_mb=packages[name])
packages.update({
    "Nemotron 3.5":weights["nemotron-3.5-asr-streaming-0.6b.q8_0.gguf"]/1e6,
    "Cohere Nano Q4":weights["cohere-transcribe-2.0-nano-Q4_K_M.gguf"]/1e6,
    "Phonon 2.5":weights["phonon-2.5-hearth-int8.tar.bz2"]/1e6,
    "Whisper Tiny":weights["ggml-tiny-q5_1.bin"]/1e6,
    "TinyASR":(weights["silero_vad.onnx.gz"]+weights["en-es-it-pt.tzf.gz"])/1e6,
})
def stock(platform, key, name, chart, group):
    path=MATCH/f"fleurs-{platform}.json"
    r=next(i for i in obj(path)['results'] if i['engine']==key)
    if platform=='windows':
        raw=[x for x in rows(path.with_suffix('.jsonl')) if x["engine"]==key]
        assert raw and all(x["benchmark_plugin"] is False for x in raw)
    assert abs(r["total_ms"]*r["realtime"]-audio)<0.01
    return eng(chart,group,name,path,r["total_ms"],r['edits'],r["runs"],engine=key,
               download_mb=packages[name],peak_mib=r['peak_rss_mib'],open_ms=r['median_load_ms'])

for name,key in [('Nemotron 3.5','nemotron'),('Phonon 2.5','phonon-2.5'),('TinyASR','tinyasr')]:
    win[name] = {"cpu":stock("windows",'hearth-'+key,name,2,"Windows stock")}
win["Nemotron 3.5"]["cuda"]=stock("windows","hearth-nemotron-cuda","Nemotron 3.5",2,"Windows stock")
phone={}
for name,code in [('Parakeet 110M','110'),('Cohere Nano Q8','nano'),('Parakeet Unified','unified'),('Nemotron 3.5','nemo')]:
    phone[name]={}
    for w in (4,12):
        if name.startswith('Parakeet'):
            p=MATCH/'production-android-fleurs.jsonl'
            key=f"hearth-prod-{code}-final-{w}000ms"
        else:
            p=ARM/f"{code}-en-{w}000.jsonl"
            key=f"auto-{code}-t4-w{w}000"
        phone[name][w]=eng(3,"Samsung native session",name,p,**measure(p,key),
                            download_mb=packages[name],setting=f'{w} s ceiling')
for name,code in [('TinyASR','tinyasr'),('Whisper Tiny','tiny'),('Cohere Nano Q4','nano4'),('Phonon 2.5','phonon')]:
    phone[name]={0:stock("android",'hearth-'+code,name,3,'Samsung standalone')}

alts = SPEECH/'data/summary.csv'
def alternative(r,chart,group,name):
    return add(chart,group,name,alts,engine=r['engine'],setting=r['suite'],
            language=r['manifest'].split('-')[-1].split('.')[0],passes=int(r['passes']),
            clips=int(r['clips']),audio_ms=float(r['audio_ms']),decode_ms=float(r['decode_ms']),
            realtime=float(r['audio_ms'])/float(r['decode_ms']),metric=r['metric'],units=int(r['reference_units']),
            edits=int(r['edits_by_pass'].split('|')[0]),error_pct=100*int(r['edits_by_pass'].split('|')[0])/int(r['reference_units']),
            open_ms=float(r['load_ms']),peak_mib=float(r['peak_mib']))
held=[]
for r in table(alts):
    if r['suite']!='helden': continue
    name={'hearth-110-t4-w12000':'Parakeet 110M','tstt-110-t4-w12000':'Parakeet 110M · tstt',
          'tstt-small-t4-w12000':'Conformer Small · tstt'}[r['engine']]
    held.append(alternative(r,4,'Samsung held-out English',name))
assert len(held)==3 and all(r['clips']==100 and r['units']==2116 for r in held)
paced=[]
for key in ("standard","tstt"):
    p = SPEECH / f"pace-{key}.jsonl"
    rr = [r for r in rows(p) if r['index']>1]
    assert len(rr)==7 and set(r['id'] for r in rr)==set(ref)
    paced.append(add(4,'Samsung paced replay','Parakeet 110M',p,engine=key,language="en",clips=len(rr),
                     audio_ms=audio,passes=1,last_final_lag_ms=median([r['last_final_lag_ms'] for r in rr])))
jni={}
for name,key in [('Cohere Nano Q8','cohere'),('Nemotron 3.5','nemo')]:
    p=ARM/f"jni-{key}.jsonl"
    jni[name]=[eng(4,"Samsung app session",name,p,**measure(p,f'{key}-{v}')) for v in ('control','auto')]

langs={'en':'English','es':'Spanish','ar':'Arabic','zh':'Mandarin','ru':'Russian'}
matrix={}
for r in table(alts):
    if r['suite'] not in ('es','ar','ru','zh','pilot1'): continue
    k=r['engine']
    model=next((v for stem,v in [('hearth-nano-t4','Cohere Nano Q8'),('tstt-nano-t4','tstt Nano Q8'),
        ('speechcpp-nano-t4','speech.cpp Nano'),('canary-','Canary'),('crisp-x-','CrispASR X-ASR'),
        ('giga-ctc-','GigaAM CTC'),('giga-rnnt-','GigaAM RNN-T')] if k.startswith(stem)),None)
    if not model: continue
    val=alternative(r,5,"Samsung language pilot",model)
    matrix.setdefault(model,{})[val['language']]=val
assert sum(map(len,matrix.values()))==17
overlay={}
for mode in ('before','auto'):
    p=LIVE/f'nemotron-{mode}.json'
    for row in obj(p)['rows']:
        lang=row['expected']
        overlay.setdefault(lang,{})[mode]=add(5,"Samsung translation preview","Nemotron 3.5 + SMaLL-100",p,
            setting=mode, language=lang,target=row['target'],clips=1,passes=1,audio_ms=row['audio_ms'],
            first_source_ms=row["first_source_ms"],first_target_ms=row["first_target_ms"])
assert set(overlay)==set(langs)

def export():
    keys=list(dict.fromkeys(k for row in records for k in row))
    with (HERE/'measurements.csv').open('w',newline='',encoding='utf-8') as f:
        w=csv.DictWriter(f,keys,lineterminator='\n')
        w.writeheader()
        for row in records:
            w.writerow({k:round(v,6) if isinstance(v,float) else v for k,v in row.items()})

if __name__=='__main__':
    print(len(records),'baseline rows loaded. Run charts.py to join the expanded replays and export the complete comparison.')
