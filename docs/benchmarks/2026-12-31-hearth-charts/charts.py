"""Make the five Hearth speech charts as standalone HTML and SVG, then render using render.cjs."""
from html import escape
from math import sqrt, log2
from base64 import b64encode
from measurements import (REPO, HERE, LINK, read, win, phone, held, jni, paced, langs, matrix, overlay, records)
from overview import (new_windows, index, latest, experimental, android, whisper, tp, port)
import json
BUILD = REPO / 'build/hearth-charts'
BUILD.mkdir(parents=True, exist_ok=True)
new_windows()
coverage=index()
FONTS = REPO / 'quest/showcase/node_modules/@fontsource-variable/dm-sans'
def b64(p):
    return b64encode(p.read_bytes()).decode()
font = b64(FONTS / 'files/dm-sans-latin-wght-normal.woff2')
lic = read(FONTS / 'LICENSE')
brand = b64(REPO / 'app/src/main/res/drawable-nodpi/hearth_mascot.png')
FACE = ("/*\n"+lic+"\n*/\n@font-face{font-family:DM;src:url(data:font/woff2;base64,"
        +font+") format('woff2');font-weight:100 1000;font-display:block}")
CSS = """text{font-family:DM,'Segoe UI',sans-serif;font-variant-numeric:tabular-nums}
g[data-info]{cursor:help;transition:opacity .12s}g[data-info]:focus-visible{outline:2px solid #64eadc}
g[data-info]:hover text{font-weight:800}"""
W,H=1600,1080
bg='#0e1219'; white='#f5f7fc'; light='#c3ccdc'; dim='#9caec3'; grid='#27313e'; track='#222c39'
mint='#54e6ca';blue='#86b0ff'; orange='#ffb46e';plum='#c6abff';grey='#a9b7cd'; red='#ff958e'
pages=[]
def n(x):
    return f'{x:.2f}'.rstrip('0').rstrip('.')
def out(s):
    parts.append(s)
def txt(x,y,s,size=22,c=white,b=500,a='start',ls=0,halo=False):
    stroke=f' paint-order="stroke" stroke="{bg}" stroke-width="7" stroke-linejoin="round"' if halo else ''
    out(f'<text x="{n(x)}" y="{n(y)}" text-anchor="{a}" font-size="{size}" fill="{c}" font-weight="{b}" letter-spacing="{ls}"{stroke}>{escape(str(s))}</text>')
def cap(x,y,s,c=dim,a='start',sz=17):
    txt(x,y,s.upper(),sz,c,720,a,1.55)
def rect(x,y,w,h,c,r=0,stroke='none',op=1):
    out(f'<rect x="{n(x)}" y="{n(y)}" width="{n(w)}" height="{n(h)}" rx="{r}" fill="{c}" stroke="{stroke}" opacity="{op}"/>')
def line(x,y,xx,yy,c=grid,width=1.5,dash='none'):
    out(f'<line x1="{n(x)}" y1="{n(y)}" x2="{n(xx)}" y2="{n(yy)}" stroke="{c}" stroke-width="{width}" stroke-dasharray="{dash}"/>')
def circle(x,y,r,c,stroke='none',sw=1,op=1):
    out(f'<circle cx="{n(x)}" cy="{n(y)}" r="{n(r)}" fill="{c}" fill-opacity="{op}" stroke="{stroke}" stroke-width="{sw}"/>')
def info(summary):
    s=escape(summary,quote=True)
    out(f'<g data-info="{s}" tabindex="0" role="img" aria-label="{s}">')
def close():
    out('</g>')
def key(x,y,s,c,hollow=False):
    circle(x,y-6,6,bg if hollow else c,c,2.3)
    txt(x+17,y,s,20,light,580)
def bar(x,y,l,v,maxval,c,h=12):
    rect(x,y-h/2,l,h,track,h/2)
    assert 0<=v<=maxval
    rect(x,y-h/2,l*v/maxval,h,c,min(h/2,l*v/maxval/2))
def head(slug,platform,day,title,sub):
    global parts,meta
    idx=len(pages)+1
    parts=[]
    meta=(slug,title,sub)
    rect(0,0,W,H,bg)
    out(f'<use href="#logo" x="60" y="32"/>')
    txt(122,68,'Hearth',32,white,790,ls=-1.15)
    line(248,43,248,72,'#405063',2)
    cap(271,63,'Speech benchmarks',dim,sz=17)
    cap(535,63,platform,mint if platform=='Android' else blue)
    cap(1391,63,day+' DEC 2026',light,'end')
    line(1416,42,1416,72,'#405063',2)
    txt(1540,65,f'{idx:02} / 05',22,white,710,'end',.5)
    txt(58,149,title,56,white,710,ls=-2.3)
    txt(61,194,sub,24,light,470,ls=-.25)
    line(60,223,1540,223)
def end(note,source):
    txt(61,990,note,20,light,475,ls=-.1)
    line(60,1012,1540,1012)
    txt(60,1051,source,18,dim,520)
    txt(1540,1051,'github.com/Sal7one/Hearth',18,dim,650,'end')
    pages.append((*meta,'\n'.join(parts)))

# 1. The seven-clip overview uses the latest timed native configuration for each package.
def detail(r):
    ident=r['model']
    scope=f"{r['method']} · {r['passes']} pass" + ('es' if r['passes']>1 else '')
    more=f" · {r['download_mb']:,.1f} MB download"
    if r.get('peak_mib'): more+=f" · {r['peak_mib']:,.1f} MiB peak RSS"
    if r.get('open_ms') is not None: more+=f" · {r['open_ms']:,.0f} ms to open"
    return (f"{ident} · {scope} · {r['realtime']:.2f}× real time · {r['decode_ms']/1000:.3f} s decode · "
            f"{r['edits']}/140 word edits" + (" on pass one, 37 on pass two" if ident=='Vosk Small' and r['platform']=='android' else '') + more)

head('01-android-speed-accuracy','Android','26–29','Android speech recognition at a glance',
     'Galaxy S22 Ultra  ·  22 measured configurations  ·  Seven English clips  ·  55.96 s of audio  ·  140 reference words')
cap(60,260,'Word error rate',light)
txt(276,260,'Higher is more accurate. Farther right is faster.',19.5,dim)
key(925,260,'12 s window',mint)
key(1112,260,'One pass',orange)
key(1283,260,'Other CPU tests',grey)
def sx(speed): return 138+log2(speed/.5)*210
def sy(error): return 300+(error-8)*22.5
for tick in [10,15,20,25,30]:
    y=sy(tick)
    line(138,y,1539,y)
    txt(110,y+7,f'{tick}%',19.5,dim,540,'end')
for tick in [.5,1,2,4,8,16,32]:
    x=sx(tick)
    line(x,292,x,795,'#708198' if tick==1 else '#202935',1.6 if tick==1 else 1,'6 7' if tick==1 else 'none')
    txt(x,824,f'{tick:g}×',19.5,light if tick==1 else dim,650,'middle')
txt(1539,824,'Real time',18,dim,570,'end')
# Name positions and occasional leaders keep the upper-left cluster legible.
label={
 'Whisper Small':(333,330,'end'), 'Parakeet Unified':(680,309,'end'),
 'TinyASR':(817,309,'start'), 'Parakeet 110M':(1141,309,'end'),
 'Cohere Nano Q8':(1232,345,'start'), 'Qwen3-ASR':(640,389,'end'),
 'Cohere Nano Q4':(996,417,'start'), 'Cohere Arabic':(425,445,'end'),
 'Fun-ASR Nano':(607,531,'middle'), 'Whisper Tiny':(785,431,'middle'),
 'Phonon 2.5':(1202,486,'start'), 'Nemotron 3.5':(784,588,'end'),
 'Audar Flash':(151,606,'start'), 'OWSM v4':(396,629,'middle'),
 'Phonon 2':(1117,600,'start'), 'TranscribePsy':(1023,657,'middle'),
 'Omnilingual':(866,656,'end'), 'Moonshine Tiny':(1497,679,'end'),
 'Vosk Small':(995,733,'end')
}
assert set(label)==set(latest)
for name,r in sorted(latest.items(),key=lambda kv:-kv[1]['download_mb']):
    col=mint if r.get('setting')=='12 s ceiling' else grey if r['passes']>1 else orange
    v,wer=r['realtime'],r['error_pct']
    x,y=sx(v),sy(wer)
    radius=sqrt(r['download_mb'])*.93
    lx,ly,anchor=label[name]
    info(detail(r))
    if name=='Vosk Small':
        yy=sy(100*r['second_pass_edits']/140)
        line(x,yy,x,y,col,1.8)
        circle(x,yy,radius,bg,col,2)
    circle(x,y,radius,col,col,2.25,.26 if col!=grey else .17)
    circle(x,y,min(radius*.45,4.5),col)
    txt(lx,ly,name,20.8,white if col==grey else col,700,anchor,-.35,True)
    value=f"{v:.2f}×  ·  {wer:.1f}%" if name!='Vosk Small' else f"{v:.2f}×  ·  28.6% / 26.4%"
    txt(lx,ly+23,value,18,light,535,anchor,-.1,True)
    close()
line(60,851,1540,851)
cap(60,886,'Experimental tstt',plum)
txt(60,916,'Same seven clips · ARM64',18,dim)
for (name,r),x in zip(experimental.items(),[399,793,1178]):
    info(detail(r))
    txt(x,886,name.split(' ·')[0],22,white,680,ls=-.5)
    txt(x,920,f"{r['realtime']:.1f}×",25,plum,730)
    txt(x+112,918,f"{r['error_pct']:.1f}% error  ·  "+('1 pass' if r['passes']==1 else f"{r['passes']} passes"),18.5,light,570)
    close()
end('Larger circles mean bigger downloads. Settings vary by engine. Vosk changed on repeat. Voxtral stopped early due to heat.',
    'Android 16  /  FLEURS · Warm CPU decoding · Packed I8MM for Cohere Nano Q8 and Nemotron · Short window for Whisper Small')

# 2. The complete CPU list and its subset with measured GPU runs.
head('02-windows-cpu-gpu','Windows','28–31','Speech recognition on Windows',
     f'Ryzen 7 7800X3D and GeForce RTX 5070  ·  {len(win)} packages across 11 families  ·  55.96 seconds of recorded English')
cap(60,265,'CPU speed',blue)
cap(736,265,'Real time',dim,'end',15)
cap(901,265,'Word error',dim,'end',15)
line(937,252,937,953)
cap(974,265,'GPU comparisons',mint)
key(1291,266,'CPU',blue)
key(1403,266,'GPU',mint)
cpu_scale=max(70,max(m['cpu']['realtime'] for m in win.values()))
ordered=sorted(win.items(),key=lambda kv:-kv[1]['cpu']['realtime'])
for j,(name,cols) in enumerate(ordered):
    r=cols['cpu']
    y=303+j*33.2
    info(detail(r))
    shown='TinyASR · EN-ES-IT-PT' if name=='TinyASR' else name
    if j%2==0: rect(51,y-16,862,32,'#141b25',5)
    if r['passes']==1: shown+=' *'
    txt(61,y+7,shown,20.3,white if r['passes']==3 else orange,590,ls=-.23)
    bar(339,y,298,r['realtime'],cpu_scale,blue,11)
    txt(736,y+7,f"{r['realtime']:.2f}×",20.5,blue,690,'end')
    txt(901,y+7,f"{r['error_pct']:.2f}%",20.5,white,590,'end')
    close()
for i,(name,cols) in enumerate((i for i in win.items() if len(i[1])>1)):
    cpu=cols["cpu"]
    gpu=cols.get('vulkan',cols.get('cuda'))
    y=322+166*i
    gain=gpu['realtime']/cpu['realtime']
    info(detail(gpu)+f" · {gain:.2f}× CPU throughput")
    txt(973,y,name,24.5,white,700,ls=-.6)
    txt(1539,y,f"{gain:.2f}× CPU speed",21,mint,660,'end')
    for r,dy,c in [(cpu,29,blue),(gpu,55,mint)]:
        bar(975,y+dy,442,r['realtime'],200,c,14)
        txt(1539,y+dy+7,f"{r['realtime']:.2f}×",21,c,700,'end')
    backend='Vulkan' if 'vulkan' in cols else 'CUDA'
    txt(974,y+96,f"{backend}   /   {gpu['decode_ms']/1000:.3f} s decode    ·    {gpu['open_ms']/1000:.2f} s to load",19.5,light,535)
    close()
    if i<3: line(974,y+126,1540,y+126)
end('* Whisper Large v3 Turbo had one warm pass under heavy load. Others had three. The two panels use different speed scales.',
    'Windows x64  /  Seven FLEURS clips · 140 reference words · Four CPU threads requested · Speed excludes model loading')

# 3. Display resources on matching scales for the full Android overview.
head('03-android-model-costs','Android','26–29','What each Android model costs to run',
     'Galaxy S22 Ultra  ·  Sorted by download size  ·  Peak memory is for the measured process  ·  Decode covers all seven English clips')
for x,title in [(60,'Model'),(370,'Download · MB'),(676,'Peak memory · MiB'),(1000,'Decode · seconds')]:
    txt(x,266,title,21,light,690,ls=-.3)
txt(1540,266,'Word error',21,light,690,'end')
for i,(name,r) in enumerate(sorted(android.items(),key=lambda kv:kv[1]['download_mb'])):
    y=304+i*30.5
    info(detail(r))
    if i%2==0: rect(53,y-15,1496,29,'#141b25',5)
    txt(60,y+6.6,name,19.6,plum if name in experimental else white,610,ls=-.3)
    for x,right,v,lim,col,fmt in [(370,630,r['download_mb'],1600,blue,',.0f'),(676,952,r['peak_mib'],2600,plum,',.0f'),(1000,1274,r['decode_ms']/1000,92,mint,'.2f')]:
        bar(x,y,185,v,lim,col,10)
        txt(right,y+6.5,format(v,fmt),19.2,light,610,'end')
    value=f"{r['error_pct']:.1f}%" if name!='Vosk Small' else '28.6% / 26.4%'
    txt(1540,y+6.5,value,19.2,white,620,'end')
    close()
end('TinyASR includes its English language pack and voice detector. Purple names mark experimental tstt models. Voxtral had no complete run.',
    'Android 16  /  55.96 s of English · Warm CPU time · Peak RSS includes mapped files · Package size excludes the Hearth app')

# 4. Keep held-out throughput, paced lag and application replay separate.
factor=held[0]['decode_ms']/held[1]['decode_ms']
head('04-android-upgrades','Android','26–29',f'Parakeet ran {factor:.2f}× as fast with tstt',
     'Galaxy S22 Ultra  ·  The experimental Parakeet setup made four extra word edits across 2,116 words. Both versions used Q8 weights.')
cap(60,269,'100 unseen English clips',mint)
txt(1540,269,'838.5 s of audio   /   Two warm passes',20,light,530,'end')
txt(60,320,'Speech model',21,light,600)
txt(396,320,'Speed relative to playback',21,light,600)
for x,s in [(1104,'Decode'),(1324,'Word error'),(1540,'Peak memory')]:
    txt(x,320,s,21,light,600,'end')
for i,(r,c) in enumerate(zip(held,[blue,mint,plum])):
    y=377+i*71
    info(f"{r['model']} · {r['decode_ms']/1000:.3f} s warm · {r['edits']}/2,116 edits · {r['peak_mib']:.1f} MiB")
    txt(60,y+7,r['model'],24,white,650,ls=-.5)
    bar(396,y,440,r['realtime'],180,c,21)
    txt(955,y+8,f"{r['realtime']:.1f}×",24,c,710,'end')
    txt(1104,y+8,f"{r['decode_ms']/1000:.2f} s",24,white,600,'end')
    txt(1324,y+5,f"{r['error_pct']:.2f}%",24,white,650,'end')
    txt(1324,y+28,f"{r['edits']} edits",17.5,dim,520,'end')
    txt(1540,y+8,f"{r['peak_mib']:.1f} MiB",23,white,580,'end')
    close()
line(60,580,1540,580)
cap(60,626,'Seven-clip comparisons',mint)
txt(1540,626,'Each row compares two runs with the same audio. Shorter is faster.',19,light,530,'end')
for x,s,align in [(60,'Speech model','start'),(356,'What changed','start'),(885,'Before','end'),(1070,'After','end'),(1308,'Time saved','end'),(1540,'Word edits','end')]:
    txt(x,678,s,20,dim,650,align)
pairs=[
    ('Cohere Nano Q8','Packed I8MM · app',jni['Cohere Nano Q8'],'decode_ms'),
    ('Nemotron 3.5','Packed I8MM · app',jni['Nemotron 3.5'],'decode_ms'),
    ('Cohere Nano Q8','I8MM · speech.cpp lab',port['Cohere Nano Q8'],'decode_ms'),
    ('Nemotron 3.5','I8MM · speech.cpp lab',port['Nemotron 3.5'],'decode_ms'),
    ('Whisper Small','Shorter window · native',whisper,'decode_ms'),
    ('TranscribePsy','Repacked I8MM · lab only',[latest['TranscribePsy'],tp],'decode_ms'),
    ('Parakeet 110M','Final event lag · tstt',paced,'last_final_lag_ms')]
for i,(name,change,(a,b),metric) in enumerate(pairs):
    y=714+i*36.5
    saved=1-b[metric]/a[metric]
    decode=metric=='decode_ms'
    def fmt(v): return f"{v/1000:.2f} s" if decode else f"{v:.0f} ms"
    info(f"{name} · {change} · {fmt(a[metric])} → {fmt(b[metric])} · {saved:.1%} less time"+
         (f" · {a['edits']} → {b['edits']} edits in 140 words" if decode else " · Measured at the engine boundary before screen rendering"))
    if i%2==0: rect(50,y-18,1500,36,'#151d28',6)
    txt(60,y+7,name,22,white,640,ls=-.4)
    txt(356,y+7,change,21,light,520)
    txt(885,y+7,fmt(a[metric]),22,blue,660,'end')
    txt(1070,y+7,fmt(b[metric]),22,mint,660,'end')
    bar(1112,y,109,saved,1,mint,12)
    txt(1308,y+7,f"{saved:.0%}",22,white,650,'end')
    txt(1540,y+7,f"{a['edits']} → {b['edits']}" if decode else '—',22,orange if decode and b['edits']>a['edits'] else light,640,'end')
    close()
end('The timed app calls use 20 ms frames. Final event lag starts at the audio boundary reported by the engine and excludes rendering.',
    'Hearth on Android  /  The two Parakeet exports differ · TranscribePsy compares dot product with experimental repacking')

# 5. Store absent observations as missing. Chinese character errors have a separate column title.
head('05-multilingual-captions','Android','29','Speech and subtitles in five languages',
     'Galaxy S22 Ultra  ·  One speech pass per language  ·  Seven English clips and eight per other language  ·  Compare down each column')
def heat(v):
    return ('#196958','#e0fff6') if v<5 else (('#174443','#dcf7ef') if v<10 else (('#66502f','#ffdda1') if v<13 else ('#673841','#ffced1')))
txt(60,270,'Recognition error',28,white,700,ls=-.8)
for x,threshold,labeltext in [(553,3,'Under 5%'),(708,8,'5 to <10%'),(875,12,'10 to <13%'),(1060,14,'13% or more'),(1283,None,'No test result')]:
    rect(x,251,20,20,heat(threshold)[0] if threshold else '#171e28',4,'#394350' if not threshold else 'none')
    txt(x+30,268,labeltext,18.5,light,570)
cap(60,334,'Model or runtime',dim,sz=16)
codes=list(langs)
for i,code in enumerate(codes):
    x=372+i*235+113
    sample=next(r[code] for r in matrix.values() if code in r)
    txt(x,315,langs[code],21.5,white,640,'middle')
    txt(x,340,f"{sample['units']} "+('characters' if code=='zh' else 'words'),17.5,dim,550,'middle')
for j,name in enumerate(['Cohere Nano Q8','tstt Nano Q8','speech.cpp Nano','Canary','CrispASR X-ASR','GigaAM CTC','GigaAM RNN-T']):
    y=355+j*40
    txt(60,y+25,'Canary 180M Flash' if name=='Canary' else name,20.5,light,580)
    for i,code in enumerate(codes):
        x=372+i*235
        r=matrix[name].get(code)
        if r:
            c,fg=heat(r['error_pct'])
            info(f"{name} · {langs[code]} · {r['edits']}/{r['units']} {r['metric']} edits · {r['error_pct']:.2f}% · {r['decode_ms']/1000:.2f} s · {r['realtime']:.2f}× real time")
            rect(x,y,227,35,c,6)
            txt(x+113.5,y+25,f"{r['error_pct']:.1f}%",21,fg,680,'middle')
            close()
        else:
            rect(x,y,227,35,'#141b25',6,'#222d3a')
            txt(x+113.5,y+24,'—',18,'#627287',500,'middle')
txt(60,663,'Mandarin counts character edits. Other languages count word edits. The pilot includes experimental and test-only engines.',19.5,dim,490)
line(60,684,1540,684)
txt(59,732,'Time to the first translated words',28,white,690,ls=-.65)
key(748,730,'Original caption',blue)
key(955,730,'Translation after update',mint)
key(1251,730,'Translation before update',grey,True)
for tick in [0,2,4,6,8]:
    x=372+tick*145
    line(x,777,x,948,grid,1.3)
    txt(x,769,f'{tick} s',17.5,dim,570,'middle')
for i,code in enumerate(codes):
    row=overlay[code]
    a,b=row['before'],row['auto']
    y=796+i*35.5
    text=langs[code]+' to '+langs[b['target']]
    info(f"{text} · First source {b['first_source_ms']:.0f} ms · First target {a['first_target_ms']:.0f} → {b['first_target_ms']:.0f} ms · One recorded sentence")
    txt(60,y+7,text,20,white,550)
    one,two,three=[372+v*.145 for v in [b['first_source_ms'],b['first_target_ms'],a['first_target_ms']]]
    line(372,y,one,y,'#324d73',3)
    line(one,y,two,y,mint,3)
    line(two,y,three,y,'#576678',1.65,'4 5')
    circle(one,y,6.5,blue)
    circle(two,y,7,mint)
    circle(three,y,6.5,bg,grey,2.3)
    txt(two+19,y+6,f"{b['first_target_ms']/1000:.2f} s",19,mint,710,halo=True)
    txt(three+16,y+6,f"{a['first_target_ms']/1000:.2f} s",18.5,light,560)
    close()
end('The subtitle test used Nemotron 3.5 with SMaLL-100 on one clip per language. Timing starts with the audio. Drafts can change.',
    'Hearth on Android  /  FLEURS · One-pass recognition pilots above · Separate Auto translation replays below · SM-S908E')

# Offline edition. The gallery shares one font and the existing app mark across all pages.
defs = f'''<defs><clipPath id="brandclip"><rect width="48" height="48" rx="13"/></clipPath>
<image id="logo" clip-path="url(#brandclip)" width="48" height="48" href="data:image/png;base64,{brand}"/></defs>'''
def canvas(p, standalone):
    slug,title,sub,body=p
    style='<style>'+escape(FACE+CSS)+'</style>'+defs if standalone else ''
    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="1600" height="1080" viewBox="0 0 1600 1080" role="group" aria-label="{escape(title)}">
<title>{escape(title)}</title><desc>{escape(sub)}</desc>{style}{body}</svg>'''
slides=''
for i,p in enumerate(pages):
    (BUILD/(p[0]+'.svg')).write_text(canvas(p,True),encoding='utf-8')
    slides+=f'<section class="sheet" id="p{i+1}" data-name="{p[0]}">{canvas(p,False)}</section>\n'
names=['Android','Windows','Model costs','Optimizations','Languages']
buttons=''.join(f'<a href="#p{i+1}"><b>0{i+1}</b> {escape(label)}</a>' for i,label in enumerate(names))
shell=read(HERE/'gallery.html')
windows_html=''
for name,runs in phone.items():
    if 4 not in runs:
        continue
    windows_html+='<tr><td>'+escape(name)+'</td>'
    for window in [4,12]:
        row=runs[window]
        windows_html+=f"<td>{row['decode_ms']/1000:.2f} s</td><td>{row['edits']} / 140</td><td>{row['error_pct']:.2f}%</td>"
    windows_html+='</tr>'
for key,value in [('STYLE',FACE+CSS),('DEFS',defs),('CHARTS',slides),('NAV',buttons),
                  ('DATA',b64(HERE/'measurements.csv')),('SOURCE',LINK),
                  ('WINDOWS',windows_html),
                  ('COVERAGE',json.dumps(coverage,ensure_ascii=False).replace('<','\\u003c')),
                  ('PACKAGES',b64(HERE/'coverage.csv'))]:
    shell=shell.replace('@'+key+'@',value)
(HERE/'index.html').write_text(shell,encoding='utf-8',newline='\n')
print(f'Built {len(pages)} charts from {len(records)} records')
