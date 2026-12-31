"""Resolve real observations for each platform. Keep one primary point per timed package."""
import csv
import hashlib
import re
from statistics import median
from catalog import JNI, cloud_providers, local_models, DESKTOP, IMPORT_ONLY
from measurements import (HERE, MATCH, REPO, rows, broad, phone, win, score, ref, records, table, sweep,
                          alts, measure, alternative, eng, words, audio, read, obj, export)

platforms = ('android','windows')
catalogs = {p:local_models(p) for p in platforms}
family = {p:{mid:k for k,ids in choices.items() for mid in ids} for p,choices in catalogs.items()}
cards = {m['id']:m for m in obj(DESKTOP)['models'] if m['stage']=='STT'}
def annotate(r,platform,mid,method):
    r.update(platform=platform, model_id=mid, family=family[platform][mid], method=method, selected='yes')
    return r
identity = {name:r['engine'] for name,r in broad.items()}
identity.update({'Parakeet 110M':'parakeet-tdt-ctc-110m', 'Parakeet Unified':'parakeet-unified-en-0.6b',
    'Cohere Nano Q8':'cohere-transcribe-2.0-nano-q8', 'TinyASR':'tinyasr-en-es-it-pt',
    'Whisper Small':'whisper-small-q5_1','Audar Flash':'audar-asr-v1-flash-q4_k_m',
    'Parakeet 110M · tstt':'tstt-parakeet-110m','Cohere Nano · tstt':'tstt-cohere-nano-q8',
    'Conformer Small · tstt':'tstt-conformer-small'})

# TranscribePsy repacking in the old broad sweep was a bench-only comparison.
# Preserve that observation but use the dot-product library for the app overview.
tp=broad['TranscribePsy']
tr=next(r for r in table(sweep) if (r['model'],r['config'])==(tp['engine'],'dotprod-t4'))
latest=dict(broad)
latest['TranscribePsy']=eng(1,'Samsung CPU sweep','TranscribePsy',sweep,float(tr['seconds'])*1000,
        round(float(tr['wer_pct'])*1.4),2,download_mb=tp['download_mb'],peak_mib=float(tr['peak_mib']),
        open_ms=float(tr['median_load_s'])*1000,engine=tr['model'],setting=tr['config'])
for name,options in phone.items():
    # Use the latest production 12 s sessions, or the separate one-pass native run.
    latest[name] = options[12 if 12 in options else 0]
whisper=[]
for engine,label in [('hearth-small','Original window'),('hearth-small-window','Short window')]:
    p=MATCH/'production-android-fleurs.jsonl'
    whisper.append(eng(1,'Samsung Whisper CPU','Whisper Small',p,**measure(p,engine),
                       setting=label,download_mb=cards['whisper-small-q5_1']['artifacts'][0]['bytes']/1e6))
latest['Whisper Small']=whisper[1]
port={}
for suite,model in [('i8nano','Cohere Nano Q8'),('i8nemo','Nemotron 3.5')]:
    pair=sorted([r for r in table(alts) if r['suite']==suite],key=lambda r:-int(r['baseline']))
    assert len(pair)==2 and 'i8mm' in pair[1]['engine']
    port[model]=[alternative(r,4,'Samsung speech.cpp lab',model) for r in pair]
# Only compare tstt with the matching seven-clip set on the overview. The held-out
# corpus has 100 different recordings, and remains on the fourth chart.
sizes=dict(re.findall(r'"([\w.]+\.tstt)",\s*(\d+)',read(JNI/'TsttCatalog.kt')))
experimental={}
for name,suite,engine,package in [
    ('Parakeet 110M · tstt','paired6','tstt-110-t4-w12000','accurate.q8.tstt'),
    ('Cohere Nano · tstt','nano6','tstt-nano-t4-w12000','cohere_nano.q8.tstt'),
    ('Conformer Small · tstt','pilot1','tstt-small-t4-w12000','tiny.q8.tstt')]:
    row=next(a for a in table(alts) if (a['suite'],a['engine'])==(suite,engine))
    r=alternative(row,1,'Samsung experimental tstt',name)
    r.update(download_mb=int(sizes[package])/1e6)
    experimental[name]=r
android={**latest,**experimental}
for name,r in android.items():
    assert r['audio_ms']==audio and r['units']==words and r['metric']=='WER' and r['language']=='en'
    method={'Samsung CPU sweep':'Bench · Dec 26','Samsung Whisper CPU':'Short window · Dec 28',
            'Samsung native session':'12 s window · Dec 28–29','Samsung standalone':'Single pass · Dec 28',
            'Samsung experimental tstt':'Experimental tstt · Dec 29'}[r['group']]
    if name in ('Cohere Nano Q8','Nemotron 3.5'):
        method='Packed I8MM · 12 s · Dec 29'
    annotate(r,'android',identity[name],method)
    r['chart']='1,3'
for name,by_hw in win.items():
    for hw,rec in by_hw.items():
        annotate(rec,'windows',identity[name],hw.upper()+' · Dec 28')

# Additional Windows CPU coverage. Rebuild the aggregates from the per-clip records.
def new_windows():
    manifest=REPO/'desktop-runtime/native-libs/windows-x64/manifest.json'
    pins=obj(manifest)['files']
    tiny_digest=pins['hearth_tinyasr.dll']
    standalone={'hearth-nemotron':'hearth_nemotron.dll','hearth-nemotron-cuda':'hearth_nemotron_cuda.dll',
                'hearth-phonon-2.5':'hearth_desktop_qwen3_asr.dll','hearth-tinyasr':'hearth_tinyasr.dll'}
    for name,digest in obj(MATCH/'production-windows.json')['library_sha256'].items():
        assert pins[name]==digest, f'Windows runtime changed. Recheck {name}'
    for r in rows(MATCH/'fleurs-windows.jsonl'):
        if r['engine'] in standalone:
            assert pins[standalone[r['engine']]]==r['library_sha256'] and not r['benchmark_plugin']
    path=HERE/'windows/results.json'
    for item in obj(path):
        key=item['model_id']
        assert item['native_manifest_sha256']==hashlib.sha256(manifest.read_bytes()).hexdigest()
        assert '7800X3D' in item['cpu'] and item['threads_requested']==4
        raw=item['observations']
        assert len(raw)==item['passes']==(1 if key=='whisper-large-v3-turbo-q5_0' else 3)
        assert all(set(run)==set(ref) for run in raw)
        ms=sum(median(run[k]['ms'] for run in raw) for k in ref)
        err=[sum(score.edits(ref[k][1],score.words(run[k]['text'])) for k in ref) for run in raw]
        assert abs(ms-item['decode_ms'])<.001 and err==item['edits_by_pass']
        name={'whisper-small-q5_1':'Whisper Small','whisper-tiny-q5_1':'Whisper Tiny',
              'whisper-large-v3-turbo-q5_0':'Whisper Large v3 Turbo','qwen3-asr-0.6b':'Qwen3-ASR',
              'omnilingual-ctc-300m-v2-int8':'Omnilingual','transcribepsy-250m-eu-sub-q8':'TranscribePsy'}.get(key,item['model'])
        rec=eng(2,'Windows CPU replay',name,path,ms,err[0],len(raw),engine=item['engine'],open_ms=item['open_ms'],
                download_mb=item['download_mb'],pass_edits='|'.join(map(str,err)))
        assert name not in win
        win[name]={'cpu':annotate(rec,'windows',key,'CPU · Dec 31' if len(raw)==3 else 'Single pass · Dec 31')}
    path=HERE/'windows/tiny-packs.jsonl'
    for pair,runs in score.observations([path],ref).items():
        key=pair[1]
        data=score.summarize(pair,runs,ref,audio,words,'decode','hearth')
        pins={a['filename']:a['sha256'] for a in cards[key]['artifacts']}
        assert data['runs']==3 and all(r['weights_sha256']==pins and not r['benchmark_plugin']
            and r['library_sha256']==tiny_digest
            for run in runs.values() for r in run.values())
        size=sum(a['bytes'] for a in cards[key]['artifacts'])/1e6
        label=key.removeprefix('tinyasr-').upper()
        name='TinyASR · '+label
        rec=eng(2,'Windows TinyASR packs',name,path,data['total_ms'],data['edits'],data['runs'],
                open_ms=data['median_load_ms'],download_mb=size,engine=key,pass_edits='|'.join(map(str,data['edits_by_run'])))
        win[name]={'cpu':annotate(rec,'windows',key,'CPU · Dec 31')}

def index():
    current={'windows':{v['cpu']['model_id']:v for k,v in win.items()},
             'android':{r['model_id']:{'cpu':r} for r in android.values()}}
    assert len(current['windows'])==len(win)
    assert len(current['android'])==len(android)
    missing={p:set(catalogs[p])-{family[p][mid] for mid in current[p]} for p in platforms}
    assert missing['android']=={'Voxtral Realtime'} and not missing['windows'],missing
    data=[]
    for p in platforms:
        for fam,ids in catalogs[p].items():
            for mid in ids:
                by_hw=current[p].get(mid,{})
                row=by_hw.get('cpu',{})
                gpu=by_hw.get('cuda',by_hw.get('vulkan',{}))
                status='Measured' if row else ('Thermal stop' if fam=='Voxtral Realtime' else 'No score')
                data.append(dict(platform=p.title(),family=fam,model_id=mid,status=status,
                    model=row.get('model',''),method=row.get('method',''),passes=row.get('passes',''),
                    speed_x=round(row['realtime'],4) if row else '',wer_pct=round(row['error_pct'],4) if row else '',
                    gpu_x=round(gpu['realtime'],4) if gpu else '',gpu_backend=gpu['method'].split(' ')[0] if gpu else '',
                    source=row.get('source',''),import_only='yes' if mid in IMPORT_ONLY else ''))
        for provider in cloud_providers(p):
            data.append(dict(platform=p.title(),family=provider,status='Cloud',model_id='Online speech provider'))
    with (HERE/'coverage.csv').open('w',newline='',encoding='utf-8') as f:
        w=csv.DictWriter(f,fieldnames=data[0].keys(),lineterminator='\n')
        w.writeheader()
        w.writerows(data)
    for row in records:
        row.setdefault('platform','windows' if row['group'].startswith('Windows') else 'android')
        row.setdefault('selected','no')
    export()
    return data
