import {chromium} from 'playwright-core'
import {mkdir} from 'node:fs/promises'
import assert from 'node:assert/strict'
import {lineAt,readTrack} from './src/captions.js'
const track=readTrack('WEBVTT\n\n00:01.000 --> 00:03.000\n杯子\n\n2\n00:00:04,100 --> 00:00:06,000\n<b>la taza</b>')
assert.equal(lineAt(track,.1),'')
assert.equal(lineAt(track,1.5),'杯子')
assert.equal(lineAt(track,3),'')
assert.equal(lineAt(track,4.1),'la taza')
assert.throws(()=>readTrack('hello'))
await mkdir('.artifacts',{recursive:true})
const browser=await chromium.launch({...(process.env.CHROME_PATH?{executablePath:process.env.CHROME_PATH}:{channel:'chrome'}),headless:true,args:['--enable-gpu','--disable-background-networking']})
const page=await browser.newPage({viewport:{width:1440,height:900},offline:true})
page.setDefaultTimeout(5000)
const issues=[]
page.on('pageerror',err=>issues.push(String(err)))
page.on('request',r=>{if(/^https?:/.test(r.url()))issues.push(r.url())})
page.on('console',msg=>{if(msg.type()==='error')issues.push(msg.text().slice(0,500))})
// Never let test clicks prompt for real microphones or cameras.
await page.addInitScript(()=>{window.requests=0;Object.defineProperty(navigator,'mediaDevices',{value:{
  getUserMedia:()=>{window.requests++;return Promise.reject(new DOMException('Test denied','NotAllowedError'))}
}})})
try {
 await page.goto(new URL('./dist/index.html',import.meta.url).href)
 const click=k=>page.locator('[data-key="'+k+'"]').first().click()
 const snap=async name=>{await page.waitForTimeout(400);await page.screenshot({path:'.artifacts/'+name+'.png'})}
 const value=sel=>page.locator(sel).first().innerText()
 await page.waitForSelector('#focus')
 assert.equal(await value('#focus h1'),'la taza')
 await click('light');await snap('dusk')
 await click('reel')
 await page.waitForSelector('#end')
 await page.waitForSelector('.scanbox',{timeout:7500})
 await page.keyboard.press('Escape')
 assert.equal(await page.locator('#end').isHidden(),true)
 assert.equal(await value('#focus h1'),'la taza')
 await click('light')
 await click('next');assert.equal(await value('#focus h1'),'el plato')
 await page.selectOption('#language','1');await click('prev')
 assert.equal(await value('#focus h1'),'杯子')
 await click('settings');await click('scale:1.25');await click('shape:pill');await click('close')
 await snap('large')
 await click('quiz')
 for(let i=0;i<5;i++){await click('guess:'+i);await click('advance')}
 assert.match(await value('.interact'),/5 of 5/)
 await click('tutor');await click('say:tea');await click('say:yes');await click('say:thanks')
 await click('scan');await page.waitForFunction(()=>document.getElementById('count')?.textContent.startsWith('5 /'),null,{timeout:7500})
 await click('people');await click('pause');await click('guest2')
 await click('names');await page.fill('#name2','<b>Luna</b>');await click('apply')
 assert.equal(await value('#seat2 button'),'<b>Luna</b>')
 assert.equal(await page.evaluate(()=>window.requests),0)
 await click('source');await click('start')
 await page.waitForFunction(()=>document.getElementById('feed').hidden)
 assert.equal(await page.evaluate(()=>window.requests),1)
 if(process.env.HEARTH_TEST_CLIP){
   const [picker]=await Promise.all([page.waitForEvent('filechooser'),click('file')])
   await picker.setFiles(process.env.HEARTH_TEST_CLIP)
   await page.waitForFunction(()=>document.getElementById('health')?.textContent==='Tap a mouth to mark a seat')
   await page.locator('#feed').click({position:{x:480,y:395}})
   await page.waitForSelector('#seat0')
   await page.fill('#phrase','¡Hola!')
   await click('submit')
   assert.equal(await value('.fallback,.words strong'),'¡Hola!')
   await click('guest0')
   await page.setInputFiles('#subs',{name:'test.vtt',mimeType:'text/vtt',buffer:Buffer.from('WEBVTT\n\n00:00.000 --> 00:16.000\n早上好')})
   await page.waitForFunction(()=>document.querySelector('#seat0 .words strong')?.textContent==='早上好')
   await click('stop')
   assert.equal(await page.evaluate(()=>{const v=document.getElementById('feed');return v.hidden&&!v.srcObject&&!v.hasAttribute('src')}),true)
   assert.equal(await page.evaluate(()=>window.requests),1)
   console.log('Local video, manual marks, typed subtitles, timed VTT and teardown passed')
 }
 await click('panels');await snap('panels')
 const count=await page.locator('#slides option').count()
 if(count>0){
   await click('next');assert.equal(await page.locator('#slides').inputValue(),String(1%count))
   for(let i=0;i<count;i++){
     await page.selectOption('#slides',String(i))
     await page.locator('.panelStage img').evaluate(image=>image.decode())
   }
   await page.selectOption('#slides','0')
 }else assert.match(await value('#overlay'),/Export Quest previews/)
 console.log(count,'host panels loaded')
 await click('clean');await page.keyboard.press('Escape')
 await click('settings');await click('scale:1');await click('shape:bubble');await click('close')
 await page.selectOption('#language','0')
 for (const [width,height] of [[390,844],[844,390],[1024,768]]) {
   await page.setViewportSize({width,height})
   for (const mode of ['explore','people','scan','tutor','panels']) {
      if(mode==='tutor')await click('explore')
      await click(mode)
      await snap(mode+width)
      const invisible=await page.locator('#nav button, #tools button, #dock button').evaluateAll(els=>els.filter(el=>{
        const r=el.getBoundingClientRect()
        return r.left<0 || r.right>innerWidth+1 || r.top<0 || r.bottom>innerHeight+1
      }).map(el=>el.title))
      assert.deepEqual(invisible,[],mode+' '+width)
   }
 }
 assert.deepEqual(issues,[])
 console.log('Offline 3D, lighting, tour, controls, language, quiz, tutor, scan, simulator seats, permission denial, panel gallery and viewport checks passed')
}finally{await browser.close()}
