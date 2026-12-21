// A local plain-text viewer. No HTML from a subtitle track is inserted into the page.
export function readTrack(text) {
  const cues=[]
  const seconds=s=>{
    const parts=s.replace(',','.').split(':').reverse().map(Number)
    return parts[0]+parts[1]*60+(parts[2]||0)*3600
  }
  for(const chunk of text.replace(/^\uFEFF/,'').replaceAll('\r','').split(/\n[ \t]*\n/)){
    const lines=chunk.trim().split('\n')
    const index=lines.findIndex(s=>s.includes('-->'))
    if(index<0||index>1)continue
    const timing=lines[index].match(/^((?:\d{1,3}:)?\d\d:\d\d[.,]\d{3})\s+-->\s+((?:\d{1,3}:)?\d\d:\d\d[.,]\d{3})(?:\s.*)?$/)
    if(!timing)continue
    const start=seconds(timing[1]),end=seconds(timing[2])
    const body=lines.slice(index+1).join(' ').replace(/<[^>]*>/g,'').trim().slice(0,220)
    if(body&&start<end)cues.push({start,end,body})
    if(cues.length>5000)throw Error('Too many captions')
  }
  if(!cues.length)throw Error('No captions')
  return cues.sort((a,b)=>a.start-b.start)
}
export function lineAt(cues,time) {
  let low=0, high=cues.length
  while(low<high){
    const mid=(low+high)>>>1
    if(cues[mid].start<=time)low=mid+1
    else high=mid
  }
  const cue=cues[low-1]
  return cue&&cue.end>time?cue.body:''
}
