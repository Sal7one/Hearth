/* After running charts.py, export native SVG artwork in a local headless browser. */
const path=require('node:path')
const fs=require('node:fs')
const {pathToFileURL}=require('node:url')
const root=path.resolve(__dirname,'../../..')
const {chromium}=require(path.join(root,'quest/showcase/node_modules/playwright-core'))
const output=path.join(root,'build/hearth-charts')
const browserPath=[process.env.CHROME_PATH,'C:/Program Files/Google/Chrome/Application/chrome.exe',
 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe','/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
 '/usr/bin/chromium','/usr/bin/google-chrome'].find(p=>p&&fs.existsSync(p))
const url=file=>pathToFileURL(file).href
async function run(){
 const browser=await chromium.launch({executablePath:browserPath,headless:true,args:['--disable-background-networking']})
 try{
  const doc=await browser.newPage({viewport:{width:1600,height:1080},deviceScaleFactor:1,offline:true})
  const errors=[]
  doc.on('pageerror',e=>errors.push(e.message))
  await doc.goto(url(path.join(__dirname,'index.html')))
  await doc.evaluate(()=>document.fonts.ready)
  const first=doc.locator('.sheet g[data-info]').first()
  await first.focus()
  if(!(await doc.locator('#hint').isVisible()))throw Error('No chart details on focus')
  await doc.keyboard.press('Escape')
  if(await doc.locator('#hint').isVisible())throw Error('Chart details did not close')
  await doc.evaluate(()=>document.activeElement.blur())
  const count=async expected=>{
    const actual=await doc.locator('#options tr').count()
    if(actual!==expected)throw Error('Expected '+expected+' options, got '+actual)
  }
  await doc.selectOption('#scope','Android')
  await count(103)
  await doc.selectOption('#measured','timed')
  await count(22)
  await doc.selectOption('#scope','Windows')
  await count(20)
  await doc.fill('#query','TinyASR')
  await count(5)
  await doc.fill('#query','')
  await doc.selectOption('#measured','any')
  await count(90)
  await doc.selectOption('#scope','all')
  await doc.fill('#query','Parakeet')
  await count(3)
  await doc.fill('#query','')
  await doc.selectOption('#order','g')
  if(!(await doc.locator('#options tr').first().innerText()).includes('Parakeet 110M'))throw Error('Wrong GPU ordering')
  await doc.selectOption('#order','name')
  await doc.evaluate(()=>{document.activeElement.blur();window.scrollTo(0,0)})
  await doc.emulateMedia({media:'print'})
  const names=await doc.locator('.sheet').evaluateAll(ss=>ss.map(s=>s.dataset.name))
  if(names.length!==5) throw Error('Missing chart')
  const collisions=await doc.locator('.sheet').evaluateAll(ss=>ss.map(s=>{
   const texts=[...s.querySelectorAll('text')].map(el=>({name:el.textContent,box:el.getBBox()}))
   const issues=[]
   for(let i=0;i<texts.length;i++){
    const {name,box:b}=texts[i]
    if (b.x<24||b.y<10||b.x+b.width>1568||b.y+b.height>1078)issues.push(['margin',name,b.x+b.width])
    for(const {name:other,box:a} of texts.slice(i+1)){
     const dx=Math.min(a.x+a.width,b.x+b.width)-Math.max(a.x,b.x)
     const dy=Math.min(a.y+a.height,b.y+b.height)-Math.max(a.y,b.y)
     if(dx>2&&dy>5)issues.push([name,other,Math.round(dx),Math.round(dy)])
    }
   }
   return issues
  }))
  console.log('Layout checks',JSON.stringify(collisions))
  if(collisions.some(s=>s.length))throw Error('Overlapping chart labels')
  await doc.pdf({path:path.join(output,'Hearth-speech-benchmarks.pdf'),preferCSSPageSize:true,printBackground:true,tagged:true})
  for(const scale of [1,2]){
   const art=await browser.newPage({viewport:{width:1600,height:1080},deviceScaleFactor:scale,offline:true})
   for(const n of names){
    await art.goto(url(path.join(output,n+'.svg')))
    await art.evaluate(()=>document.fonts.ready)
    if(await art.locator('parsererror').count())throw Error('Invalid XML '+n)
    if(!await art.evaluate(()=>[...document.fonts].some(f=>f.family==='DM' && f.status==='loaded')))throw Error('Missing font')
    const filename=scale===1?path.join(output,n+'-proof.png'):path.join(__dirname,n+'.png')
    await art.screenshot({path:filename})
    console.log(n,scale)
   }
   await art.close()
  }
  await doc.emulateMedia({media:'screen'})
  await doc.setViewportSize({width:415,height:850})
  await doc.locator('nav a[href="#p5"]').click()
  const phone=await doc.evaluate(()=>[document.documentElement.scrollWidth,location.hash,document.getElementById('p5').scrollWidth])
  if(phone[0]!==415||phone[1]!=='#p5'||phone[2]<900)throw Error('Mobile layout '+phone)
  await doc.locator('nav a[href="#catalog"]').click()
  await doc.fill('#query','tinyasr')
  await count(38)
  if(await doc.evaluate(()=>document.documentElement.scrollWidth>415))throw Error('Catalog overflow')
  if(errors.length)throw Error(JSON.stringify(errors))
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
