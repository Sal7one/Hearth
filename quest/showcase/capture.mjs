import { execFileSync, spawn } from 'node:child_process'
import { once } from 'node:events'
import { access, mkdir, rename, rm, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { pipeline } from 'node:stream/promises'
import { fileURLToPath } from 'node:url'
import { parseArgs } from 'node:util'
import { chromium } from 'playwright-core'

// npm run capture -- --duration 2 --renderer swiftshader
const { values } = parseArgs({ options: {
  duration: { type: 'string', default: '17' },
  renderer: { type: 'string', default: 'auto' },
  'posters-only': { type: 'boolean' },
  'no-posters': { type: 'boolean' },
  portrait: { type: 'boolean' },
  help: { type: 'boolean', short: 'h' }
} })
if (values.help) {
  console.log('npm run capture -- [--duration 1..17] [--renderer auto|gpu|swiftshader] [--portrait] [--posters-only | --no-posters]')
  process.exit(0)
}

const fps = 24
const duration = Number(values.duration)
const frames = Math.round(duration * fps)
const renderer = values.renderer
if (!Number.isFinite(duration) || duration > 17 || frames < 1) throw Error('Specify a duration of 1 frame to 17 seconds.')
if (!['auto', 'gpu', 'swiftshader'].includes(renderer)) throw Error('Unknown renderer. Choose auto, gpu or swiftshader.')
if (values['posters-only'] && values['no-posters']) throw Error('Choose posters, video or both.')

const entry = new URL('./dist/index.html', import.meta.url)
const folder = fileURLToPath(new URL('../../build/quest-0.3/', import.meta.url))
const stem = join(folder, values.portrait ? 'Hearth-Quest-Vertical' : 'Hearth-Quest-Simulator')
const movie = stem + (duration === 17 ? '.mp4' : '-preview.mp4')
const posters = [.51, 6, 10.5, 14.6, 16.35]
await access(entry).catch(() => { throw Error('Run npm run build before capture.') })
await mkdir(folder, { recursive: true })

async function openChrome(mode) {
  const args = ['--disable-background-networking', '--disable-dev-shm-usage',
    '--force-device-scale-factor=' + (values.portrait ? 2.5 : 1)]
  if (mode === 'swiftshader') args.push('--use-angle=swiftshader', '--enable-unsafe-swiftshader')
  else {
    args.push('--enable-gpu', '--ignore-gpu-blocklist')
    if (process.platform === 'win32') args.push('--use-angle=d3d11')
  }
  const browser = await chromium.launch({
    ...(process.env.CHROME_PATH ? { executablePath: process.env.CHROME_PATH } : { channel: 'chrome' }),
    headless: true, args
  })
  try {
    const page = await browser.newPage({
      viewport: values.portrait ? {width: 432, height: 768} : { width: 1600, height: 900 },
      deviceScaleFactor: values.portrait ? 2.5 : 1,
      offline: true, serviceWorkers: 'block'
    })
    const name = await page.evaluate(() => {
      const gl = document.createElement('canvas').getContext('webgl2')
      if (!gl) return ''
      const info = gl.getExtension('WEBGL_debug_renderer_info')
      const name = gl.getParameter(info ? info.UNMASKED_RENDERER_WEBGL : gl.RENDERER)
      gl.getExtension('WEBGL_lose_context')?.loseContext()
      return name
    })
    if (!name || (mode === 'gpu' && /SwiftShader|llvmpipe|Basic Render Driver/i.test(name))) {
      throw Error('Requested WebGL 2 renderer is unavailable.')
    }
    console.log('WebGL', name)
    return { browser, page }
  } catch (error) {
    await browser.close()
    throw error
  }
}

async function render(page) {
  let pageError
  page.on('pageerror', error => { pageError ??= error })
  await page.addInitScript(portrait => { window.__showcaseCapture = true; window.__portrait = portrait }, !!values.portrait)
  await page.goto(entry.href, { waitUntil: 'load' })
  if (pageError) throw pageError
  await page.waitForFunction(() => typeof window.hearthFrame === 'function', undefined, { timeout: 15000 })
  await page.addStyleTag({ content: '*, *::before, *::after { animation: none !important; transition: none !important; caret-color: transparent !important; }' })
  await page.evaluate(() => document.fonts.ready.then(() => true))
  const cdp = await page.context().newCDPSession(page)

  async function capture(time, format) {
    await page.evaluate(async time => {
      await window.hearthFrame(time)
      if (document.fonts.status === 'loading') await document.fonts.ready
      await Promise.all(Array.from(document.images).filter(img => !img.complete).map(img => img.decode()))
      await new Promise(requestAnimationFrame)
    }, time)
    if (pageError) throw pageError
    const { data } = await cdp.send('Page.captureScreenshot', {
      format, fromSurface: true, captureBeyondViewport: false,
      ...(format === 'jpeg' ? { quality: 94 } : {})
    })
    return Buffer.from(data, 'base64')
  }

  if (!values['posters-only']) {
    const ffmpeg = process.env.FFMPEG_PATH || execFileSync(process.env.PYTHON || 'python',
      ['-c', 'import imageio_ffmpeg; print(imageio_ffmpeg.get_ffmpeg_exe())'],
      { encoding: 'utf8', windowsHide: true }).trim()
    const temp = stem + '-' + process.pid + '.tmp.mp4'
    const encoder = spawn(ffmpeg, [
      '-hide_banner', '-loglevel', 'error', '-y',
      '-f', 'image2pipe', '-framerate', String(fps), '-vcodec', 'mjpeg', '-i', 'pipe:0',
      '-an', '-vf', 'scale=in_range=full:out_range=tv:in_color_matrix=bt601:out_color_matrix=bt709',
      '-c:v', 'libx264', '-crf', '16', '-pix_fmt', 'yuv420p', '-colorspace', 'bt709',
      '-color_primaries', 'bt709', '-color_trc', 'bt709', '-movflags', '+faststart', temp
    ], { windowsHide: true, stdio: ['pipe', 'ignore', 'inherit'] })
    async function* images() {
      for (let frame = 0; frame < frames; frame++) {
        if (frame % fps === 0) console.log('Rendering', frame + 1, 'of', frames)
        yield await capture(frame / fps, 'jpeg')
      }
    }
    try {
      const [[code]] = await Promise.all([once(encoder, 'close'), pipeline(images(), encoder.stdin)])
      if (code !== 0) throw Error('Video encoder exited with status ' + code)
      await rename(temp, movie)
      console.log(movie, frames, 'frames at', fps, 'fps')
    } catch (error) {
      if (encoder.exitCode === null && encoder.pid) encoder.kill()
      await rm(temp, { force: true }).catch(() => {})
      throw error
    }
  }

  if (!values['no-posters']) {
    for (const [i, time] of posters.entries()) {
      const file = stem + '-0' + (i + 1) + '.png'
      await writeFile(file, await capture(time, 'png'))
      console.log(file, time + 's')
    }
  }
}

const session = renderer === 'auto'
  ? await openChrome('gpu').catch(error => {
    console.warn(error.message, 'Retrying with SwiftShader.')
    return openChrome('swiftshader')
  })
  : await openChrome(renderer)
try {
  await render(session.page)
} finally {
  await session.browser.close()
}
