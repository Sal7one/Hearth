"""Run staged native Android speech comparisons with a shared set of 16 kHz WAV files."""
import argparse
import csv
import json
import os
from pathlib import Path
import re
import subprocess
import time

P = 'parakeet-tdt_ctc-110m-Q8_0.gguf'
C = 'cohere-transcribe-2.0-nano-'
W = 'ggml-small-q5_1.bin'
T = 'ggml-tiny-q5_1.bin'
U = 'parakeet-unified-en-0.6b-Q8_0.gguf'
N = 'nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf'
configs = {
    'hex-110': f'./englishbench {P}',
    'hearth-110': f'./hearthbench parakeet_110m {P}',
    'hearth-prod-110': f'./hearthbench parakeet {P}',
    'hex-unified': f'./englishbench {U}',
    'hearth-unified': f'./hearthbench parakeet_unified_en {U}',
    'hearth-prod-unified': f'./hearthbench parakeet {U}',
    'hex-nemo': f'./englishbench {N}',
    'hearth-nemo-hex': f'./hearthbench nemotron_hex {N}',
    'hex-small': f'HEX_APP=1 ./whisperbench {W}',
    'hex-tiny': f'HEX_APP=1 ./whisperbench {T}',
    'hearth-small': f'./hearthbench whisper {W}',
    'hearth-small-window': f'./hearthbench whisper-window {W}',
    'hearth-tiny': f'./hearthbench whisper {T}',
    'hearth-nano4': f'./hearthbench cohere_v2 {C}Q4_K_M.gguf',
    'hearth-nano8': f'./hearthbench cohere_v2 {C}Q8_0.gguf',
    'hearth-phonon': './hearthbench phonon phonon-2.5/tokens.txt',
    'hearth-nemo': './hearthbench nemotron_3_5 nemotron.gguf',
    'hearth-tinyasr': './hearthbench tinyasr en-es-it-pt.tzf.gz',
}
extra = {
    'hearth-phonon': 'phonon-2.5/joiner.int8.onnx phonon-2.5/encoder.int8.onnx phonon-2.5/decoder.int8.onnx',
    'hearth-tinyasr': 'silero_vad.onnx.gz',
}
def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('engines',nargs='+',choices=configs)
    parser.add_argument('--dir',default='/data/local/tmp/hearth-hex-1228')
    parser.add_argument('--work',type=Path,default=Path('build/hex-match'))
    parser.add_argument('--rounds',type=int,default=1)
    parser.add_argument('--window-ms', type=int, choices=(4000, 6000, 8000, 12000, 15000),
                        help='Maximum production Parakeet or Nano Q8 utterance length (default 4000 ms)')
    parser.add_argument('--out',default='android')
    parser.add_argument('--suites',default='fleurs,jfk')
    parser.add_argument('--adb',default=os.getenv('ADB','adb'))
    args=parser.parse_args()
    if args.window_ms and any(e not in ('hearth-prod-110', 'hearth-prod-unified', 'hearth-nano8')
                              for e in args.engines):
        parser.error('--window-ms applies only to production Parakeet and Nano Q8')
    if not re.fullmatch('/data/local/tmp/[a-zA-Z0-9_-]+',args.dir) or not 1<=args.rounds<=10:
        parser.error("Invalid test directory or round count")
    if not re.fullmatch('[a-zA-Z0-9_-]+',args.out):
        parser.error("Invalid label")
    folder=args.work/'results'/args.out
    folder.mkdir(exist_ok=True,parents=True)
    def adb(*cmd,timeout=450,**kwargs):
        return subprocess.run([args.adb,*cmd],text=True,encoding='utf8',errors='replace',
                              capture_output=True,timeout=timeout,**kwargs)
    def thermal():
        state=adb('shell',"dumpsys thermalservice | grep 'Thermal Status'; dumpsys battery | grep '^  temperature:' | head -1",check=True).stdout.strip()
        level=re.search(r'Thermal Status:\s*(\d+)',state)
        temp=re.search(r'temperature:\s*(\d+)',state)
        return {'thermal':int(level[1]) if level else None,'battery_C':int(temp[1])/10 if temp else None}
    sources={'fleurs':'corpus','jfk':'hex-corpus','vocab':'hex-corpus/vocabulary'}
    clips=[]
    for suite in args.suites.split(','):
        with (args.work/sources[suite]/'manifest.tsv').open(encoding='utf-8-sig') as f:
            for row in csv.DictReader(f,delimiter='\t'):
                if row['language']!='en': raise ValueError('English input required')
                clips.append((suite,row['id']))
    plan=[(0,*clips[0])]+[(r,s,k) for r in range(1,args.rounds+1) for s,k in (clips if r%2 else clips[::-1])]
    file=folder/'order.tsv'
    file.write_bytes(''.join(f'{k}\ten\n' for _,_,k in plan).encode())
    adb('push',str(file),args.dir+'/order.tsv',check=True)
    failed=[]
    for engine in args.engines:
        if (folder/f'{engine}.jsonl').exists(): raise ValueError('Use a fresh --out label')
        start=thermal()
        for _ in range(12):
            if (start['thermal'] or 0)<2 and (start['battery_C'] or 0)<40: break
            print('Cooling',start,flush=True)
            time.sleep(10)
            start=thermal()
        else: raise RuntimeError("Thermal limit")
        window=f'HEARTH_WINDOW_MS={args.window_ms} ' if args.window_ms else ''
        cmd=f'cd {args.dir} && export LD_LIBRARY_PATH=. && {window}{configs[engine]} 4 order.tsv {extra.get(engine,"")}'
        print(engine, start,flush=True)
        result=adb('shell',cmd)
        stop=thermal()
        meta={'start':start,'end':stop,'command':cmd,'code':result.returncode}
        (folder/f'{engine}.meta.json').write_text(json.dumps(meta,indent=2),encoding='utf8')
        (folder/f'{engine}.log').write_text(result.stderr,encoding='utf8')
        (folder/f'{engine}.tsv').write_text(result.stdout,encoding='utf8')
        rows=[]
        try:
            if result.returncode: raise ValueError('runner exit '+str(result.returncode))
            for (r,s,expected),line in zip(plan,result.stdout.splitlines(),strict=True):
                key,wall,cpu,load,rss,hyp=line.split('\t',5)
                if expected!=key: raise ValueError((key,expected))
                rows.append(dict(platform='Samsung SM-S908E',engine=engine,run=r,suite=s,id=key,
                                 ms=float(wall),cpu_ms=float(cpu),load_ms=float(load),rss_kib=int(rss),text=hyp))
        except ValueError as e:
            failed.append(engine)
            print(engine,e,result.stderr[-400:],result.stdout[:180],flush=True)
            continue
        (folder/f'{engine}.jsonl').write_text(''.join(json.dumps(row,ensure_ascii=False)+'\n' for row in rows),encoding='utf8')
        print(engine,len(rows),'warm ms',round(sum(x['ms'] for x in rows if x['run'])/args.rounds,1),
              stop,rows[1]['text'][:95],flush=True)
    if failed: raise SystemExit('Failed: '+', '.join(failed))

if __name__=='__main__': main()
