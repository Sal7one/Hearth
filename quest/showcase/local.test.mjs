import { test } from 'node:test'
import assert from 'node:assert/strict'
import { LocalFeed, SeatEstimate, soundGate } from './src/local.js'

const width = 200, height = 100
const seats = [.22, .5, .78].map(x => ({ x, y: .5 }))

function frame(indices = [], radius = 4, light = 120) {
  const pixels = new Uint8Array(width * height).fill(light)
  for (const index of indices) {
    const x = seats[index].x * width
    for (let j = -radius / 2; j < radius / 2; j++) {
      const row = (height / 2 + j) * width + x
      pixels.fill(75, row - radius, row + radius)
    }
  }
  return pixels
}

test('a localized movement needs audio and two consecutive observations', () => {
  const e = new SeatEstimate()
  const step = (t, affected, sound = true) => e.step(t, frame(affected), width, height, seats, sound)
  assert.equal(step(0, []).active, -1)
  assert.equal(step(81, [2]).active, -1)
  assert.equal(step(161, []).active, 2)
  assert.deepEqual(step(245, [2], false), { active: -1, motion: [0, 0, 1] })
  assert.equal(step(325, []).active, -1)
  assert.equal(step(405, [2]).active, 2)
  assert.equal(step(487, [0]).active, -1, 'two simultaneous movements')
  assert.equal(step(567, [0]).active, -1, 'sound with no movement')
})

test('camera motion, head movement, frame gaps and marker edits invalidate estimates', () => {
  const cases = [
    [frame([], 4, 180), 245, seats],
    [frame([1], 12), 245, seats],
    [frame([1]), 720, seats],
    [frame([1]), 245, [{ x: .5, y: .5 }]],
    [frame([1]), 245, []],
    [frame([1]), 245, [seats[0], { x: .502, y: .5 }, seats[2]]],
  ]
  for (const [pixels, time, points] of cases) {
    const e = new SeatEstimate()
    e.step(0, frame(), width, height, seats, true)
    e.step(80, frame([1]), width, height, seats, true)
    assert.equal(e.step(160, frame(), width, height, seats, true).active, 1)
    assert.equal(e.step(time, pixels, width, height, points, true).active, -1)
  }
})

test('quiet, clipped, broadband and low rumble inputs do not open the audio gate', () => {
  const samples = Float32Array.from({ length: 2048 }, (_, i) => .1 * Math.sin(i * .2))
  const band = new Float32Array(1024).fill(-110)
  band.fill(-31, 9, 42)
  assert.equal(soundGate(samples, band, 48000).speech, true)
  assert.deepEqual(soundGate(samples.map(() => 0), band, 48000), { level: 0, speech: false })
  assert.equal(soundGate(samples.map(v => v * 10), band, 48000).speech, false)
  assert.equal(soundGate(samples, band.fill(-31), 48000).speech, false)
  assert.equal(soundGate(samples, band.fill(-110).fill(-30, 1, 4), 48000).speech, false)
})

// Browser-shaped stubs only. No camera, microphone, audio device or media files.
class Video extends EventTarget {
  async play() { this.paused = false }
  pause() { this.paused = true }
  removeAttribute(key) { delete this[key] }
  load() {}
}

test('an out-of-order permission grant stops the superseded stream and leaves the new file playing', async t => {
  let grant
  const media = { getUserMedia: () => new Promise(resolve => { grant = resolve }) }
  const original = Object.getOwnPropertyDescriptor(globalThis, 'navigator')
  Object.defineProperty(globalThis, 'navigator', { configurable: true, value: { mediaDevices: media } })
  t.after(() => {
    if (original) Object.defineProperty(globalThis, 'navigator', original)
    else delete globalThis.navigator
  })
  const video = new Video()
  const feed = new LocalFeed(video)
  const pending = feed.start(null, false)
  assert.equal(await feed.start(new Blob(['test']), false), true)
  let stopped = 0
  grant({ getTracks: () => [{ stop: () => { stopped++ } }] })
  assert.equal(await pending, false)
  assert.equal(stopped, 1)
  assert.equal(feed.running, true)
  assert.equal(feed.hasAudio, false)
  assert.match(video.src, /^blob:/)
  const revoke = t.mock.method(URL, 'revokeObjectURL')
  const url = video.src
  video.dispatchEvent(new Event('ended'))
  feed.stop()
  assert.equal(feed.running, false)
  assert.equal(video.src, undefined)
  assert.equal(revoke.mock.callCount(), 1)
  assert.deepEqual(revoke.mock.calls[0].arguments, [url])
  assert.deepEqual(feed.sample(seats), { active: -1, level: 0, motion: [0, 0, 0] })
})
