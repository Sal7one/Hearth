// node quest/dream/preview/build.mjs   (after `npm ci` in quest/showcase)
import { createRequire } from 'node:module'
import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
const here = p => fileURLToPath(new URL(p, import.meta.url))
const { build } = createRequire(here('../../showcase/package.json'))('esbuild')
const { outputFiles: [js] } = await build({ entryPoints: [here('main.js')], bundle: true, write: false, format: 'esm', minify: true, legalComments: 'none',
  loader: { '.glsl': 'text' }, nodePaths: [here('../../showcase/node_modules')], target: 'es2022' })
const assets = {}
for (const n of ['island', 'far', 'effects', 'whale', 'lantern', 'pip']) {
  const file = here(`../../src/main/assets/dream/${n}.glb`)
  if (existsSync(file)) assets[n] = readFileSync(file).toString('base64')
}
const page = readFileSync(here('index.html'), 'utf8').replace('<!--ASSETS-->', () => `<script>window.DREAM_ASSETS=${JSON.stringify(assets)}</script>`)
  .replace('<!--APP-->', () => `<script type="module">${js.text.replaceAll('</script', '<\\/script')}</script>`)
mkdirSync(here('dist'), { recursive: true })
writeFileSync(here('dist/index.html'), page)
console.log('Dream preview', (page.length / 1e6).toFixed(1) + ' MB')
