import * as THREE from 'three'
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js'
import core from '../../src/shaders/dream/core.glsl'

// The headset's own meshes and shader core, in a browser. Only the scaffolding below is preview code.
const query = new URLSearchParams(location.search)
const number = (name, fallback) => query.has(name) ? Number(query.get(name)) : fallback
const still = query.has('t')

const common = `precision highp float;
uniform sampler2D noiseMap; uniform float time, reveal, energy;
#define DREAM_NOISE(uv) texture(noiseMap, (uv))
${core}
vec3 toDream(vec3 w) { return vec3(w.x, -w.z, w.y); }
vec3 toWorld(vec3 d) { return vec3(d.x, d.z, -d.y); }
vec3 display(vec3 c) { c = clamp(c, 0.0, 1.0); return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c)); }
`
const vertex = move => `${common}
in vec4 color; out vec4 tint; out vec2 st; out vec3 at; out vec3 facing;
#include <skinning_pars_vertex>
void main() {
  tint = color; st = uv; vec3 transformed = position; vec3 objectNormal = normal;
  #include <skinbase_vertex>
  #include <skinnormal_vertex>
  #include <skinning_vertex>
  vec3 world = (modelMatrix * vec4(transformed, 1.0)).xyz;
  facing = normalize(mat3(modelMatrix) * objectNormal);
  vec3 p = toDream(world);
  ${move}
  at = p;
  gl_Position = projectionMatrix * viewMatrix * vec4(toWorld(p), 1.0);
}`
const fragment = body => `${common}
in vec4 tint; in vec2 st; in vec3 at; in vec3 facing; out vec4 outColor;
void main() { vec3 eye = toDream(cameraPosition); ${body} }`
const solid = `if (dreamInside(at, reveal) < 0.0) discard;
  outColor = vec4(display(dreamTone(dreamSolid(tint, st.x, at, eye, time, reveal, energy))), 1.0);`
const looks = {
  solid: ['p = dreamArrive(dreamSway(p, uv.y, time), reveal);', solid],
  lantern: [`vec3 o = toDream(modelMatrix[3].xyz); p.z += 0.05 * sin(time * 0.55 + o.x * 3.0 + o.y * 2.0);
    p.x += 0.02 * sin(time * 0.42 + o.y * 5.0); p = dreamArrive(p, reveal);`, solid],
  whale: [`float beat = time * 0.62; p.z += sin(beat - uv.y * 2.6) * uv.y * uv.y * 1.5 + sin(beat * 0.5) * 0.35;
    p.z += sin(beat * 0.8 - 0.7) * uv.x * 1.5;`, `if (dreamSkyInside(vec3(0.0, 0.0, 0.45), reveal, 0.0) < 0.0) discard;
    outColor = vec4(display(dreamTone(dreamSolid(tint, 0.0, at, eye, time, 1.0, energy))), 1.0);`],
  pip: ['p = dreamArrive(p, reveal);', `if (dreamInside(at, reveal) < 0.0) discard;
    outColor = vec4(display(dreamTone(dreamFur(tint.rgb, toDream(normalize(facing)), at, eye, time, energy))), 1.0);`],
  sky: ['', `float turn = st.x * 6.2831853, f = cos(st.y); vec3 d = vec3(sin(turn) * f, cos(turn) * f, sin(st.y));
    float gate = dreamSkyInside(d, reveal, DREAM_NOISE(d.xy * 1.7 + d.z).b); if (gate < 0.0) discard;
    vec3 c = dreamSky(d, time) + DREAM_MINT * 1.2 * smoothstep(0.05, 0.0, gate) * step(reveal, 0.995);
    outColor = vec4(display(dreamTone(c)), 1.0);`],
  cloud: ['p.z += dreamSwell(p.xy, time) * smoothstep(80.0, 30.0, length(p.xy));', `if (dreamInside(at, reveal) < 0.0) discard;
    outColor = vec4(display(dreamTone(dreamClouds(at, eye, time))), 1.0);`],
  fall: ['p = dreamArrive(p, reveal);', `vec4 c = dreamFall(st, at, eye, time);
    outColor = vec4(display(dreamTone(c.rgb)), c.a * step(0.0, dreamInside(at, reveal)));`],
  flame: [`vec3 w = toWorld(DREAM_FIRE - vec3(0.0, 0.0, 0.38)); vec3 look = cameraPosition - w; look = normalize(vec3(look.x, 0.0, look.z));
    vec3 side = cross(vec3(0.0, 1.0, 0.0), look); float grow = smoothstep(0.0, 1.5, dreamInside(DREAM_FIRE, reveal));
    p = toDream(w + (side * (uv.x - 0.5) * 1.15 + vec3(0.0, uv.y * 1.5, 0.0) + look * 0.10) * grow);`,
    'vec4 c = dreamFlame(st, time, energy); outColor = vec4(display(dreamTone(c.rgb)), c.a);'],
  mote: [`float seed = floor(uv.x); vec2 q = (vec2(fract(uv.x), uv.y) - 0.5) * 4.0; float kind = floor(color.a * 4.0);
    DreamMote m = dreamMote(p, seed, kind, time, energy); vec3 w = toWorld(m.p); vec3 look = normalize(cameraPosition - w);
    vec3 side = normalize(cross(vec3(0.0, 1.0, 0.0), look)); w += (side * q.x + cross(look, side) * q.y) * m.size * 2.0;
    st = q; facing = vec3(kind, m.light * smoothstep(0.0, 1.0, dreamInside(m.p, reveal)), m.spin); p = toDream(w);`,
    `vec4 c = dreamMoteColour(st, tint.rgb, facing.x + 0.01, facing.y, facing.z); outColor = vec4(display(dreamTone(c.rgb)), c.a);`],
}

const canvas = document.querySelector('canvas')
const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, preserveDrawingBuffer: still })
renderer.outputColorSpace = THREE.LinearSRGBColorSpace // the shaders encode for display themselves
const scene = new THREE.Scene()
const camera = new THREE.PerspectiveCamera(number('fov', 74), 1, .05, 400)
const uniforms = { time: { value: number('t', 40) }, reveal: { value: number('reveal', still ? 1 : 0) }, energy: { value: number('energy', 0) }, noiseMap: { value: null } }
const made = {}
function look(name, source) {
  const [move, body] = looks[name]
  return made[name + source.side] ??= new THREE.ShaderMaterial({ glslVersion: THREE.GLSL3, vertexShader: vertex(move), fragmentShader: fragment(body),
    uniforms, side: source.side, transparent: source.transparent, depthWrite: !source.transparent })
}
const loader = new GLTFLoader()
const assets = window.DREAM_ASSETS
const load = async name => {
  const bytes = assets ? Uint8Array.from(atob(assets[name]), c => c.charCodeAt(0)).buffer : await (await fetch(`../../src/main/assets/dream/${name}.glb`)).arrayBuffer()
  const gltf = await loader.parseAsync(bytes, '')
  gltf.scene.traverse(o => {
    if (!o.isMesh) return
    o.frustumCulled = false
    if (o.material.map) { uniforms.noiseMap.value = o.material.map; o.material.map.anisotropy = 4 }
    o.material = look(o.material.userData.meta_spatial_sdk_shader.split('/')[1], o.material)
  })
  return gltf
}

// Stand-in for passthrough: a plain room, so the reveal can be judged on a desktop.
const room = new THREE.Group()
const wall = (w, h, x, y, z, ry, rx, c) => { const m = new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshBasicMaterial({ color: c })); m.position.set(x, y, z); m.rotation.set(rx, ry, 0); room.add(m) }
wall(6, 2.7, 0, 1.35, -3, 0, 0, '#c8c1b6'); wall(6, 2.7, -3, 1.35, 0, Math.PI / 2, 0, '#b9b2a8'); wall(6, 2.7, 3, 1.35, 0, -Math.PI / 2, 0, '#aea79e')
wall(6, 2.7, 0, 1.35, 3, Math.PI, 0, '#b2aba1'); wall(6, 6, 0, 0, 0, 0, -Math.PI / 2, '#8a7867'); wall(6, 6, 0, 2.7, 0, 0, Math.PI / 2, '#dcd8d0')
wall(1.6, .8, .6, 1.5, -2.98, 0, 0, '#1d2024'); wall(1.2, 1.5, -2.98, 1.5, -.6, Math.PI / 2, 0, '#e9f1f6')
room.traverse(o => { o.renderOrder = -10; if (o.material) o.material.depthWrite = false })
scene.add(room)

const mixers = []
let pip, whale, lantern
const lit = []
export function lanternSpot(i) { // same spiral as DreamSky.kt
  const turn = -0.62 + ((i * 0.381966) % 1) * 1.24 + (i % 2 ? .06 : -.06)
  const far = 3.4 + ((i * 0.7548777) % 1) * 5.2 + i * .035
  return [Math.sin(turn) * far, 2.15 + ((i * 0.5698403) % 1) * 2.7 + far * .16, -Math.cos(turn) * far]
}
function light(count) {
  while (lit.length < count) { const o = lantern.scene.clone(); o.position.set(...lanternSpot(lit.length)); o.scale.setScalar(1.15); scene.add(o); lit.push(o) }
}
const names = ['island', 'far', 'effects', 'whale', 'lantern', 'pip']
const loaded = Object.fromEntries(await Promise.all(names.map(async n => [n, await load(n).catch(e => { if (n !== 'pip') throw e })])))
for (const n of ['far', 'island', 'effects']) scene.add(loaded[n].scene)
whale = loaded.whale.scene; whale.scale.setScalar(1.35); scene.add(whale)
lantern = loaded.lantern
light(number('lanterns', 24))
if (loaded.pip) {
  pip = loaded.pip.scene
  pip.position.set(1.35, .155, -1.75)
  pip.rotation.y = Math.atan2(-1.35, 1.75) + number('turn', 0)
  scene.add(pip)
  const mixer = new THREE.AnimationMixer(pip); mixers.push(mixer)
  const clips = Object.fromEntries(loaded.pip.animations.map(c => [c.name, mixer.clipAction(c)]))
  let current = clips[query.get('clip') || 'Idle']; current?.play()
  window.playPip = name => { const next = clips[name]; if (!next) return; next.reset().play(); current?.crossFadeTo(next, .25); current = next }
}

let yaw = THREE.MathUtils.degToRad(number('yaw', 0)), pitch = THREE.MathUtils.degToRad(number('pitch', 4))
camera.position.set(number('x', 0), number('y', 1.3), number('z', 0))
canvas.onpointermove = e => { if (e.buttons) { yaw -= e.movementX * .003; pitch = THREE.MathUtils.clamp(pitch + e.movementY * .003, -1.4, 1.5) } }
canvas.onpointerdown = e => canvas.setPointerCapture(e.pointerId)
const resize = () => { renderer.setPixelRatio(Math.min(devicePixelRatio, 2)); renderer.setSize(innerWidth, innerHeight, false); camera.aspect = innerWidth / innerHeight; camera.updateProjectionMatrix() }
addEventListener('resize', resize); resize()
let goal = still ? uniforms.reveal.value : 1
const bind = (id, act) => document.getElementById(id)?.addEventListener('click', act)
bind('room', e => { goal = goal ? 0 : 1; e.target.textContent = goal ? 'Back to my room' : 'Enter the dream' })
bind('word', () => { light(lit.length + 1); uniforms.energy.value = 1; window.playPip?.('Happy'); setTimeout(() => window.playPip?.('Idle'), 1900) })
let last = performance.now()
function draw(now) {
  const dt = Math.min((now - last) / 1000, .1); last = now
  if (!still) {
    uniforms.time.value += dt
    uniforms.reveal.value = THREE.MathUtils.clamp(uniforms.reveal.value + Math.sign(goal - uniforms.reveal.value) * dt / 6, 0, 1)
    uniforms.energy.value = Math.max(0, uniforms.energy.value - dt / 2.2)
  }
  const t = uniforms.time.value
  const swim = t * .026 + number('swim', -1.05), far = 25 // clockwise circle, same as DreamWorld.kt
  whale.position.set(Math.sin(swim) * far, 7.5 + Math.sin(t * .05) * 1.2, -Math.cos(swim) * far)
  whale.rotation.y = -swim - Math.PI / 2
  mixers.forEach(m => still ? m.setTime(t % 8) : m.update(dt))
  room.visible = uniforms.reveal.value < 1
  camera.rotation.set(pitch, -yaw * 1, 0, 'YXZ')
  renderer.render(scene, camera)
  window.dreamReady = renderer.info.render
  if (!still) requestAnimationFrame(draw)
}
draw(last)
document.body.classList.add('ready')
