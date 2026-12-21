import { Coffee,ScanLine,UsersRound,PanelsTopLeft,Globe2,Settings2,Maximize2,Rotate3d,BookOpen,
  Play,Pause,X,PawPrint,Volume2,Video,Camera,UserRound,Check,ChevronLeft,ChevronRight,
  Sun,Moon,AudioLines,MapPin,View,RefreshCw,ArrowRight,Star,Layers3,MicOff } from 'lucide'
import { makeWorld,anchors,clamp } from './world.js'
import { LocalFeed } from './local.js'
import { readTrack, lineAt } from './captions.js'
import { objects,dialogue,langs,codes,lines,demoNames } from './content.js'
const $=id=>document.getElementById(id)
const app=$('app'),canvas=$('scene'),dock=$('dock'),info=$('info'),labels=$('labels'),overlay=$('overlay'),dialog=$('dialog')
const video=$('feed'),feed=new LocalFeed(video),caps=QUEST_CAPTURES
const icon=(svg,size=20)=>svg?'<svg width="'+size+'" height="'+size+'" xmlns="http://www.w3.org/2000/svg" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" viewBox="0 0 24 24" aria-hidden="true">'+svg.map(([tag,attr])=>'<'+tag+' '+Object.entries(attr).map(([k,v])=>k+'="'+v+'"').join(' ')+'/>').join('')+'</svg>':''
const safe=x=>String(x).replace(/[&<>"']/g,s=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[s]))
const button=(key,i,title,cls='',only=false)=>`<button type="button" data-key="${key}" class="${cls} ${only?'square':''}" title="${safe(title)}" aria-label="${safe(title)}">${icon(i)}${only?'':safe(title)}</button>`
const btn=(key,i,title,cls='')=>button(key,i,title,cls,true)
const chip=text=>'<div class="chip">'+safe(text)+'</div>'
const line='<span class="line"></span>'
const state={mode:'explore',lang:0,selected:'cup',changed:0,scale:1,shape:'bubble',scan:0,speaker:0,manual:-1,turn:0,paused:false,clip:0,stage:'welcome',quiz:0,score:0,feedback:null,orbit:0}
const items=Object.keys(objects)
const modes=[['explore',Coffee,'Café'],['scan',ScanLine,'Scan room'],['people',UsersRound,'People'],['panels',PanelsTopLeft,'Quest UI']]
const capture=!!window.__showcaseCapture
const reduce=matchMedia('(prefers-reduced-motion: reduce)').matches
const clock=()=>performance.now()/1000
const mix=TOUR_AUDIO?new Audio(TOUR_AUDIO):null
let tour=null,nightMode=false
state.reduce=reduce
state.greet=clock()
state.dusk=0
let now=clock(),videoMode=false,localFile=false,marks=[],names=[...demoNames],phrase='',held=-1
let toastId,uiKey='',videoRequest=0,clean=false,cues=[]
function toast(message){
  $('toast').textContent=message;$('toast').hidden=false
  clearTimeout(toastId);toastId=setTimeout(()=>$('toast').hidden=true,3600)
}
function say(text){
  if(!window.speechSynthesis)return toast('No browser speech service available.')
  const engine=window.speechSynthesis;engine.cancel()
  const lang=codes[state.lang]
  const voice=engine.getVoices().find(x=>x.localService&&x.lang.toLowerCase().startsWith(lang.slice(0,2)))
  if(!voice)return toast('Install a local '+langs[state.lang]+' voice to hear this line.')
  const request=new SpeechSynthesisUtterance(text);request.voice=voice;request.lang=lang;request.rate=.84
  request.onerror=()=>toast('Voice unavailable.');engine.speak(request)
}
window.speechSynthesis?.getVoices()
function pick(key){
  if(!key)return
  if(key.startsWith('guest'))return action(key)
  if(key==='pip'){go('tutor');return}
  if(state.mode==='explore'&&items.includes(key)){state.selected=key;state.changed=now;paint()}
  else if(state.mode==='scan'&&items.includes(key)){state.selected=key;go('explore')}
}
let world
try{world=makeWorld(canvas,pick)}catch(e){console.error(e);toast('3D is unavailable. You can still browse the captured Quest UI.');state.mode='panels'}
function setClean(value){
  clean=value
  app.classList.toggle('clean',clean)
  $('return').hidden=!clean
}
function resetVideo(){
  videoRequest++
  cues=[];$('subs').value=''
  feed.stop();video.hidden=true;app.classList.remove('video');videoMode=false
  marks=[];names=[...demoNames];phrase='';held=-1;$('file').value=''
}
function go(mode,t=now){
  $('toast').hidden=true
  if(!world && mode!=='panels')return toast('This browser needs WebGL 2 to show the 3D room.')
  if(videoMode||!video.hidden)resetVideo()
  if(dialog.open)dialog.close()
  window.speechSynthesis?.cancel()
  state.mode=mode;state.changed=t;state.paused=false;state.manual=-1;state.turn=0;state.speaker=0;state.scan=0
  if(mode==='tutor'||mode==='explore')state.greet=t
  if(mode==='tutor')state.stage='welcome'
  if(mode==='quiz'){state.quiz=0;state.feedback=null;state.score=0}
  if(mode==='explore'&&innerWidth<720)state.selected='cup'
  world?.reset();uiKey='';paint()
}
const translated=entry=>entry[state.lang+1]
const navKey=()=>['tutor','quiz'].includes(state.mode)?'explore':state.mode
const tr=entry=>safe(translated(entry))
function paint(){
  const {mode,lang,selected}=state
  app.dataset.mode=mode;app.dataset.shape=state.shape;app.style.setProperty('--s',state.scale)
  $('nav').innerHTML=modes.map(([k,i,x])=>button(k,i,x,k===navKey()?'selected':'')).join('')
  $('tools').innerHTML='<label class="glass lang">'+icon(Globe2)+'<select id="language" aria-label="Target language">'+langs.map((l,i)=>'<option value="'+i+'" '+(i===lang?'selected':'')+'>'+l+'</option>').join('')+'</select></label>'+(!videoMode?btn('light',nightMode?Sun:Moon,nightMode?'Sunlight':'Moonlight','glass'):'')+btn('settings',Settings2,'Display settings','glass')+(!videoMode?btn('clean',Maximize2,'Clean preview','glass'):'')
  $('language').onchange=e=>{state.lang=Number(e.target.value);state.feedback=null;paint()}
  $('legend').innerHTML=mode==='panels'?icon(Layers3)+' Host UI captures':videoMode?'':icon(Rotate3d,19)+' Drag to orbit'
  overlay.innerHTML='';labels.innerHTML='';info.innerHTML='';dock.innerHTML='';$('pins').innerHTML='';uiKey=''
  if(mode==='explore'){
    const word=objects[selected]
    labels.innerHTML=`<div id="focus" class="pin"><div class="glass bubble">
      <div><div class="micro">${icon(MapPin,14)}${langs[lang]}</div><h1 dir="auto">${tr(word)}</h1>
      <p>${safe(word[0])}${lang===1?' · '+safe(word[5]):''}</p></div>
      ${btn('hear',Volume2,'Hear word','primary')}</div><span class="stem"></span><span class="dot"></span></div>`
    dock.innerHTML=button('quiz',Star,'Daily hunt','peach')+button('tutor',PawPrint,'Talk to Pip')+line+btn('prev',ChevronLeft,'Previous word')+'<b class="tiny">'+(items.indexOf(selected)+1)+' / '+items.length+'</b>'+btn('next',ChevronRight,'Next word')+line+button('reel',Play,'Play tour','primary')
  }else if(mode==='scan'){
    info.innerHTML=`<div class="glass card scanbox"><small>Simulated scan</small><h2 id="progress">Mapping café</h2><canvas width="460" height="290" id="map"></canvas><p id="count"></p></div>`
    dock.innerHTML=button('scan',RefreshCw,'Rescan')+button('people',UsersRound,'Place people','primary')
  }else if(mode==='people'){
    if(videoMode)return paintVideo()
    info.innerHTML=chip('Simulated conversation')
    dock.innerHTML=btn('pause',state.paused?Play:Pause,state.paused?'Resume':'Pause')+button('names',UserRound,'Names')+line+button('source',Camera,'Camera','primary')+button('file',Video,'Open video')
  }else if(mode==='panels'){
    const slide=caps[state.clip]
    if(!slide){overlay.innerHTML='<div class="glass card"><h2>Export Quest previews to load the gallery.</h2></div>';return}
    overlay.innerHTML='<div class="panelStage"><img alt="'+slide.title+' Quest panel" class="'+(['seat','word','face-subtitle'].includes(slide.key)?'smallPanel':'')+'" src="'+slide.src+'"></div>'
    dock.innerHTML=btn('prev',ChevronLeft,'Previous panel')+'<select id="slides" aria-label="Quest component">'+caps.map((c,i)=>'<option value="'+i+'" '+(i===state.clip?'selected':'')+'>'+c.title+'</option>').join('')+'</select>'+btn('next',ChevronRight,'Next panel')+line+button('settings',Settings2,Math.round(state.scale*100)+'%')
    $('slides').onchange=e=>{state.clip=+e.target.value;paint()}
  }else if(mode==='tutor'){
    const prompt=lines[state.stage]
    const answers=state.stage==='welcome'?['coffee','tea']:state.stage==='ready'?['thanks']:['yes','no']
    overlay.innerHTML=`<div class="glass card interact"><div class="row"><small>Café with Pip</small>${btn('hear',Volume2,'Hear Pip')}</div>
      <h2 dir="auto">${tr(prompt)}</h2><p>${prompt[0]}</p>
      ${answers.map(k=>`<button data-key="say:${k}">${icon(ArrowRight)}<span dir="auto">${tr(lines[k])} <br><span class="tiny">${lines[k][0]}</span></span></button>`).join('')}</div>`
    dock.innerHTML=button('explore',Coffee,'Back to café')+button('tutor',RefreshCw,'Restart')
  }else if(mode==='quiz'){
    const q=state.quiz,word=items[q],answers=[q,(q+2)%5,(q+3)%5].sort((a,b)=>(a*3+q+1)%5-(b*3+q+1)%5)
    overlay.innerHTML=q===5?`<div class="glass card interact"><small>Round complete</small><h2>${state.score} of 5</h2>${button('quiz',RefreshCw,'Play again')}</div>`:
      `<div class="glass card interact"><small>Daily hunt · ${q+1} / 5</small><h2>${word}</h2>
      ${answers.map(i=>button('guess:'+i,null,translated(objects[items[i]]),state.feedback===null?'':i===q?'correct':i===state.guess?'wrong':'')).join('')}
      ${state.feedback!==null?button('advance',ArrowRight,state.feedback?'Correct! Next':'Keep practising · Next'):''}</div>`
    dock.innerHTML=button('explore',Coffee,'Back to café')+button('tutor',PawPrint,'Talk to Pip')
  }
  if(mode==='explore'||mode==='scan'){
    $('pins').innerHTML=Object.keys(anchors).filter(k=>mode==='scan'?k!=='pip':k!==selected).map(k=>`<button class="spot" id="spot-${k}" data-key="pick:${k}" aria-label="${k}"><span>${k==='pip'?'Meet Pip':k}</span></button>`).join('')
  }
}
function popup(html){
  dialog.innerHTML=html
  if(!dialog.open)dialog.showModal()
}
const title=name=>'<div class="row"><h2>'+name+'</h2>'+btn('close',X,'Close')+'</div>'
function settings(){
  popup(title('Display')+'<h3>Panel size</h3><div class="row actions">'+[.8,1,1.25].map(s=>button('scale:'+s,null,Math.round(s*100)+'%',s===state.scale?'selected':'')).join('')+'</div>'+
    '<h3>Glass shape</h3><div class="row actions">'+['bubble','pill','tile'].map((k,i)=>button('shape:'+k,null,['Bubble','Capsule','Tile'][i],k===state.shape?'selected':'')).join('')+'</div>'+
    '<p>Shape changes the simulator overlays. Captured Quest components retain their original design.</p><div class="row actions">'+button('reset',View,'Reset view')+button('clean',Maximize2,'Preview','primary')+'</div>')
}
function namesDialog(){
  popup(title('Name the seats')+'<p>Only used in this view. No faces or voice profiles are saved.</p>'+names.map((name,i)=>`<input maxlength="16" aria-label="Seat ${i+1}" value="${safe(name)}" id="name${i}">`).join('')+'<div class="row actions">'+button('apply',Check,'Apply','primary')+'</div>')
}
function action(k){
  if(tour)return
  const [cmd,arg]=k.split(':')
  if(cmd==='reel')return startTour()
  if(cmd==='light'){nightMode=!nightMode;paint();return}
  if(['people','explore','panels','scan','quiz','tutor'].includes(cmd))return go(cmd)
  if(cmd==='pick')return pick(arg)
  if(cmd==='close'){dialog.close();return}
  if(cmd==='hear'){say(translated(state.mode==='tutor'?lines[state.stage]:objects[state.selected]));return}
  if(cmd==='say'){
    if(arg==='thanks')return go('explore')
    state.stage=arg==='coffee'?'milk':arg==='tea'?'lemon':'ready';state.changed=now;paint();return
  }
  if(cmd==='guess'&&state.feedback===null){
    state.guess=+arg;state.feedback=+arg===state.quiz
    if(state.feedback){state.score++;celebrate()}
    paint();return
  }
  if(cmd==='advance'){state.feedback=null;state.quiz++;paint();return}
  if(cmd==='settings')return settings()
  if(cmd==='reset'){world?.reset();dialog.close();return}
  if(cmd==='shape'||cmd==='scale'){state[cmd]=cmd==='scale'?+arg:arg;paint();settings();return}
  if(cmd==='clean'){dialog.close();if(!videoMode)setClean(!clean);return}
  if(cmd==='apply'){
    names=names.map((x,i)=>$('name'+i).value.trim()||('Seat '+(i+1)));dialog.close();paint();return
  }
  if(cmd==='names')return namesDialog()
  if(cmd==='next'||cmd==='prev'){
    const d=cmd==='next'?1:-1
    if(state.mode==='panels')state.clip=(state.clip+d+caps.length)%caps.length
    else state.selected=items[(items.indexOf(state.selected)+d+5)%5]
    state.changed=now;paint();return
  }
  if(cmd==='pause'){
    state.paused=!state.paused
    if(!state.paused){state.manual=-1;state.changed=now-state.turn*3.35}
    paint();return
  }
  if(cmd.startsWith('guest')){
    const n=Number(cmd.slice(-1))
    if(videoMode){held=held===n?-1:n;uiKey='';return}
    state.paused=true;state.speaker=state.turn=n;paint();return
  }
  if(cmd==='source'){
    popup(title('Live camera')+'<p>Only with everyone’s consent. Mark each mouth on the video. Optional microphone activity and visible motion can suggest one speaker. Movement or noise may confuse it. Video and audio stay on this device.</p><p>Type captions manually. This browser preview does not transcribe audio.</p><div class="row actions">'+button('start',Camera,'Camera + mic','primary')+button('silent',MicOff,'Camera only')+'</div>');return
  }
  if(cmd==='file'){$('file').value='';$('file').click();return}
  if(cmd==='subs'){$('subs').value='';$('subs').click();return}
  if(cmd==='start'||cmd==='silent'){dialog.close();startVideo(null,cmd==='start');return}
  if(cmd==='clear'){marks=[];held=-1;phrase='';paint();return}
  if(cmd==='submit'){phrase=$('phrase').value.trim().slice(0,120);cues=[];uiKey='';return}
  if(cmd==='stop'){go('people');return}
}

async function startVideo(file,audio=true){
  if(videoMode)resetVideo()
  names=['Seat 1','Seat 2','Seat 3'];marks=[];held=-1;phrase=''
  const request=++videoRequest
  localFile=!!file;video.controls=false;video.hidden=false;videoMode=true;app.classList.add('video')
  paint()
  try{
    const started=await feed.start(file,audio)
    if(!started||request!==videoRequest)return
    paint()
  }catch{
    if(request!==videoRequest)return
    go('people');toast(file?'Could not open this video. Try MP4 or WebM.':'Camera unavailable. Check permissions or open a local video.')
  }
}
function paintVideo(){
  info.innerHTML='<div class="chip" id="health">Starting local media…</div>'
  dock.innerHTML=(localFile?btn('playfile',video.paused?Play:Pause,'Play or pause video')+button('subs',BookOpen,'SRT / VTT'):'')+
    button('names',UserRound,'Names')+btn('clear',RefreshCw,'Clear marks')+
    '<input id="phrase" maxlength="120" placeholder="Type a subtitle" aria-label="Subtitle" value="'+safe(phrase)+'">'+
    btn('submit',Check,'Show subtitle','primary')+button('stop',X,'Stop','peach')
  $('phrase').onkeydown=e=>{if(e.key==='Enter')action('submit')}
}
function videoBox(){
  const s=Math.min(innerWidth/video.videoWidth,innerHeight/video.videoHeight),w=video.videoWidth*s,h=video.videoHeight*s
  return {w,h,x:(innerWidth-w)/2,y:(innerHeight-h)/2}
}
video.onclick=e=>{
  if(!feed.running)return
  const b=videoBox(),x=(e.clientX-b.x)/b.w,y=(e.clientY-b.y)/b.h
  if(x<0||x>1||y<0||y>1)return
  if(marks.length>=3)return toast('Clear marks to reposition the three seats.')
  marks.push({x,y});uiKey=''
}
$('file').onchange=e=>{const file=e.target.files[0];if(file)startVideo(file)}
$('subs').onchange=async e=>{
  const file=e.target.files[0],session=videoRequest
  if(!file||!localFile||!videoMode)return
  try{
    if(file.size>1048576)throw Error('size')
    const parsed=readTrack(await file.text())
    if(session!==videoRequest)return
    cues=parsed;phrase='';$('phrase').value=''
    toast(cues.length+' timed captions loaded')
  }catch{toast('Use a UTF-8 SRT or VTT file up to 1 MB and 5,000 cues.')}
}
video.onended=()=>{if(videoMode){go('people');toast('Video ended. Local markers cleared.')}}
document.addEventListener('visibilitychange',()=>{if(document.hidden){if(videoMode)go('people');if(tour)endTour()}})
window.addEventListener('pagehide',resetVideo)
function coord(el,{x,y}){
  el.style.left=x.toFixed(1)+'px';el.style.top=y.toFixed(1)+'px'
}
function markers(positions,active,text,sub='',vol=.5){
  const key=JSON.stringify([positions.length,active,text,sub,names])
  if(uiKey!==key){
    uiKey=key
    labels.innerHTML=(text&&active<0?'<div class="glass fallback" dir="auto">'+safe(text)+'</div>':'')+positions.map((p,i)=>`<div class="seat" id="seat${i}"><div>
      ${button('guest'+i,active===i?AudioLines:UserRound,names[i],active===i?'primary':'glass')}
      ${active===i && text ? '<div class="glass words"><strong dir="auto">'+safe(text)+'</strong><p dir="auto">'+safe(sub)+'</p></div>':''}
      </div></div>`).join('')+'<div id="halo" class="spectrum"></div>'
  }
  const phone=innerWidth<720
  positions.forEach(({x,y},i)=>{
    const seat=$('seat'+i)
    if(i===active&&phone){
      const words=seat.querySelector('.words')
      if(words)words.style.transform='translateX('+((innerWidth*.5-x)/state.scale)+'px)'
    }
    const extent=(seat.offsetWidth*state.scale)/2+6
    const pad=phone?Math.min(56,extent):extent
    const maxY=innerHeight-(phone?122:105)-seat.offsetHeight*state.scale
    coord(seat,{x:clamp(x,pad,innerWidth-pad),y:clamp(y,phone?150:86,Math.max(86,maxY))})
  })
  const halo=$('halo');halo.hidden=active<0
  if(active>=0){
    const p=positions[active],size=Math.min(innerHeight*.47,innerWidth*.30)*(1+vol*.13)
    halo.style.width=halo.style.height=size+'px'
    coord(halo,{x:p.x-size*.5,y:p.y-size*(videoMode?.65:.81)})
  }
}
function renderVideo(){
  if(!feed.running){
    if(!feed.session){go('people');toast('Media stopped. Markers cleared.')}
    return
  }
  const b=videoBox()
  const {active,level}=feed.sample(marks)
  const index=held>=0?held:active
  const status=held>=0?'Manual · '+names[index]:!marks.length?'Tap a mouth to mark a seat':!feed.hasAudio?'Manual · Tap a name':active<0?'No clear speaker':'Estimate · '+names[active]
  $('health').textContent=status
  markers(marks.map(p=>({x:p.x*b.w+b.x,y:p.y*b.h+b.y+22})),index,cues.length?lineAt(cues,video.currentTime):phrase,'',level)
}
function mapFrame(){
  const progress=state.scan
  $('progress').textContent=progress<1?'Scanning '+Math.floor(progress*100)+'%':'Café mapped'
  const map=$('map'),c=map.getContext('2d')
  c.clearRect(0,0,460,290);c.lineWidth=1;c.strokeStyle='#779da63a'
  for(let i=0;i<460;i+=24){c.beginPath();c.moveTo(i,0);c.lineTo(i,290);c.moveTo(0,i);c.lineTo(460,i);c.stroke()}
  c.save();c.beginPath();c.rect(0,0,progress*460,290);c.clip()
  c.lineWidth=5;c.strokeStyle='#9affe0';c.strokeRect(19,19,422,252)
  c.fillStyle='#9affe030';c.fillRect(19,80,422,94);c.strokeRect(19,80,422,94)
  const found=items.filter(k=>anchors[k][0]<progress*7.4-3.7)
  c.fillStyle='#ffbf90'
  for(const k of found){
    const [x,,z]=anchors[k];c.beginPath();c.arc(230+x*74,90+z*75,8,0,Math.PI*2);c.fill()
  }
  c.restore()
  c.fillStyle='#fff';c.beginPath();c.moveTo(230,210);c.lineTo(246,248);c.lineTo(230,242);c.lineTo(214,248);c.fill()
  if(progress<1)c.fillRect(460*progress,0,3,290)
  $('count').textContent=found.length+' / 5 objects mapped'
}
function frame(t){
  now=t
  if(videoMode){renderVideo();return}
  const {mode,changed,selected}=state,elapsed=t-changed
  if(mode==='scan'){
    state.scan=clamp(elapsed/3.8,0,1)
    mapFrame()
  }
  if(mode==='people'&&!state.paused){
    state.turn=Math.floor(elapsed/3.35)%6
    state.speaker=state.turn%3
  }
  if(!world)return
  world.render(t,state)
  for(const [key,a] of Object.entries(anchors)){
    const el=$('spot-'+key)
    if(!el)continue
    const p=world.project(a)
    el.hidden=(mode==='scan'&&a[0]>state.scan*7.4-3.7)||p.x<16||p.x>innerWidth-16
    coord(el,p)
  }
  if(mode==='explore'){
    const el=$('focus'),p=world.project(anchors[selected])
    const half=el.offsetWidth*state.scale*.5+14
    const h=el.querySelector('.bubble').offsetHeight*state.scale
    const y=Math.min(innerHeight-115,Math.max(h+99,p.y))
    const room=y-h-(innerWidth<760?139:98)
    const stem=clamp(innerHeight*.087+(reduce?0:Math.sin(t*2)*3),23,Math.max(23,room))
    el.style.setProperty('--stem',stem+'px')
    const center=clamp(p.x,half,innerWidth-half)
    coord(el,{x:center,y})
    const diff=p.x-center
    el.querySelector('.stem').style.transform='translateX('+diff/2+'px) skewX('+Math.atan2(diff,stem)+'rad)'
    el.querySelector('.dot').style.transform='translateX('+diff+'px)'
  }
  if(mode==='people'){
    const word=dialogue[state.turn]
    markers(world.guestX.map(x=>world.project([x,.37,.21])),state.speaker,translated(word),word[0],.5+.35*Math.sin(t*14))
  }
}
document.addEventListener('click',e=>{
  const el=e.target.closest('[data-key]')
  if(!el)return
  const k=el.dataset.key
  if(k==='playfile'){if(video.paused)video.play();else video.pause();paintVideo();return}
  action(k)
})
document.addEventListener('keydown',e=>{
  if(tour){if(e.key==='Escape')endTour();return}
  if(dialog.open||['INPUT','SELECT'].includes(e.target.tagName))return
  if(e.key==='Escape'){if(clean)setClean(false);else if(videoMode)go('people');else go('explore')}
  if(e.key==='h'&&!videoMode)setClean(!clean)
  if(['panels','explore'].includes(state.mode)){
    if(e.key==='ArrowRight')action('next')
    if(e.key==='ArrowLeft')action('prev')
  }
})
$('return').onclick=()=>setClean(false)
if(!world)state.mode='panels'
paint()
function celebrate(){
  if(reduce)return
  const {x,y}=world.project(anchors.pip)
  for(let n=0;n<24;n++){
    const confetti=document.createElement('i')
    confetti.className='confetti';app.appendChild(confetti)
    const a=n*2.4, r=55+(n*53)%140
    const dx=r*Math.cos(a),dy=r*Math.sin(a)
    coord(confetti,{x,y:y+60})
    confetti.style.background=['#94ffdf','#ffcf70','#fd8a6e','#ffffff'][n%4]
    const burst=confetti.animate([
      {transform:'scale(.25)',opacity:0},
      {transform:'translate('+dx*.7+'px,'+(dy*.7-38)+'px) rotate(55deg)',opacity:1,offset:.32},
      {transform:'translate('+dx+'px,'+(dy+82)+'px) rotate(270deg)',opacity:0}
    ],{duration:790+n%7*73,delay:n%5*22,easing:'ease-out',fill:'both'})
    burst.onfinish=()=>confetti.remove()
  }
}
function startTour(){
  if(!world||videoMode||tour)return
  tour={start:clock(),previous:{...state},names,nightMode}
  names=[...demoNames];nightMode=false
  state.inShow=true;state.lang=0;state.shape='bubble';state.scale=1;state.selected='cup'
  state.changed=-1
  if(mix){mix.currentTime=0;mix.play().catch(()=>{if(tour)tour.silent=true})}
  app.classList.add('tour');$('end').hidden=false
}
function endTour(){
  if(!tour)return
  mix?.pause()
  const previous=tour.previous
  nightMode=tour.nightMode;names=tour.names
  tour=null;state.inShow=false
  Object.assign(state,previous)
  app.classList.remove('tour');$('end').hidden=true
  now=clock();state.changed=state.greet=now
  world.reset();paint()
}
function film(t){
  const mode=t<4?'explore':t<8?'scan':t<13?'people':t<15?'tutor':'explore'
  const start=t<4?0:t<8?4:t<13?8:t<15?13:15
  state.inShow=true
  state.dusk=clamp((t-14.68)/.86,0,1)
  const next=state.dusk>.5
  if(mode!==state.mode||state.changed!==start||nightMode!==next){
    nightMode=next;state.lang=t>=13&&t<15?1:0;go(mode,start)
  }
  state.orbit=.17*Math.sin(t*2*Math.PI/8.5)
  state.dolly=1+.052*Math.sin(t*Math.PI/4)**2
  if(window.__portrait){
    app.classList.add('portraitFilm')
    const story=[$('chapter'),$('headline')]
    const idx=t<4?0:t<8?1:t<13?2:t<15?3:4
    const headings=['One cup. Four languages.','Map your room','Follow the conversation','Practise with Pip','One more round?']
    const kicker=['01   ·   DAILY HUNT','02   ·   SIMULATED SCAN','03   ·   SIMULATED SPEAKERS','04   ·   MANDARIN','HEARTH   /   QUEST']
    story[0].textContent=kicker[idx]
    story[1].textContent=headings[idx]
    app.style.setProperty('--blip',Math.min(1,(t-start)*6))
    state.orbit*=.59
    state.dolly=1.01+.045*Math.sin(t*Math.PI/4)**2
  }
  if(mode==='people'){
    state.paused=true;state.turn=state.speaker=Math.min(2,Math.floor((t-8)/1.67))
  }
  app.style.setProperty('--tour',t/17)
  frame(t)
}
$('end').onclick=endTour
if(capture)window.hearthFrame=film
else{
  let previous=clock()
  const loop=()=>{
    const t=clock()
    if(!document.hidden){
      if(tour){
        const delta=t-tour.start
        const playhead=(tour.silent||!mix)?delta:mix.currentTime
        if(playhead>=16.99||delta>=19||mix?.ended)endTour()
        else film(playhead)
      }else{
        const target=nightMode?1:0
        state.dusk+=(target-state.dusk)*(reduce?1:1-Math.exp(-5*(t-previous)))
        if(Math.abs(target-state.dusk)<.002)state.dusk=target
        frame(t)
      }
    }
    previous=t;requestAnimationFrame(loop)
  }
  loop()
}
