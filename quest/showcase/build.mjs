import { build } from 'esbuild'
import { readFileSync, writeFileSync, existsSync, mkdirSync } from 'node:fs'
import { resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
process.chdir(dirname(fileURLToPath(import.meta.url)))
const read = name => readFileSync(name, 'utf8')
const data = file => readFileSync(file).toString('base64')
const cards = [
  ['scan','Room scan'],['scan-empty','Space setup'],['people','People'],['seated','Spatial captions'],['seat','Name tag'],['sizes','Panel sizes'],
  ['game','Daily hunt'],['answer','Answer'],['pip','Pip'],['library','Library'],['word','Room label'],
  ['captions','Listen'],['face-subtitle','Face subtitle'],['review-ru','Review'],['languages','Languages'],['plugins','Plugins']
].map(([key, title]) => {
  const path = resolve(process.env.HEARTH_QUEST_PREVIEWS || '../../build/quest-0.3/previews',key+'.png')
  return existsSync(path) && {key,title,src:'data:image/png;base64,'+data(path)}
}).filter(Boolean)
const song='.artifacts/soundtrack/tour.mp3'
const {outputFiles:[js]} = await build({
  entryPoints:['src/main.js'],bundle:true,write:false,format:'iife',minify:true,legalComments:'none',
  define:{QUEST_CAPTURES:JSON.stringify(cards),TOUR_AUDIO:JSON.stringify(existsSync(song)?'data:audio/mpeg;base64,'+data(song):'')}
})
let styles=read('src/style.css')
for (const name of ['dm-sans','fredoka']) styles=styles.replace('url('+name+')',
  'url(data:font/woff2;base64,'+data('node_modules/@fontsource-variable/'+name+'/files/'+name+'-latin-wght-normal.woff2')+')')
const licenses=['three','lucide','@fontsource-variable/dm-sans','@fontsource-variable/fredoka']
  .map(lib=>lib+'\n'+read('node_modules/'+lib+'/LICENSE')).join('\n\n')
const doc=read('src/index.html').replace('<!--STYLE-->',()=>'<style>'+styles+'</style>')
  .replace('<!--APP-->',()=>'<script>'+js.text.replaceAll('</script','<\\/script')+'</script>')
  .replace('<!--NOTICES-->',()=>'<script type="text/plain" id="notices">'+licenses+'</script>')
mkdirSync('dist',{recursive:true})
writeFileSync('dist/index.html',doc)
console.log('Hearth simulator', (doc.length/1e6).toFixed(2)+'MB',cards.length,'panel captures')
