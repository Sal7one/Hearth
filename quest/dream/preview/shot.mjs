// node quest/dream/preview/shot.mjs OUT_DIR name "yaw=0&pitch=5&t=40" [name query ...]
import { createRequire } from 'node:module'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
const { chromium } = createRequire(fileURLToPath(new URL('../../showcase/package.json', import.meta.url)))('playwright-core')
const [out, ...rest] = process.argv.slice(2)
const browser = await chromium.launch({ channel: 'chrome', args: ['--use-angle=d3d11', '--ignore-gpu-blocklist', '--enable-gpu'] })
const jobs = []
for (let i = 0; i < rest.length; i += 2) jobs.push([rest[i], rest[i + 1]])
await Promise.all(jobs.map(async ([name, query]) => {
  const page = await browser.newPage({ viewport: { width: 1280, height: 800 } })
  page.on('console', m => ['error', 'warning'].includes(m.type()) && console.log(name, m.text().slice(0, 900)))
  page.on('pageerror', e => console.log(name, e.message.slice(0, 400)))
  await page.goto(new URL('dist/index.html', import.meta.url).href + '?' + query)
  await page.waitForFunction(() => window.dreamReady, null, { timeout: 45000 })
  await page.screenshot({ path: join(out, name + '.png') })
  console.log(name, JSON.stringify(await page.evaluate(() => window.dreamReady)))
}))
await browser.close()
