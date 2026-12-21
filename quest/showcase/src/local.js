// Manual mouth markers in the source frame. The result is a seat estimate.
// No identity, transcription, or automatic guesses about unmarked people.
const clamp = v => Math.max(0, Math.min(1, v))
const empty = (count, level = 0) => ({ active: -1, level, motion: Array(count).fill(0) })
const freshFor = 280
const delta = (a, b) => Math.max(0, Math.abs(a - b) - 5)

function measure(a, b, width, height, points) {
  // Reject scene cuts, pans and exposure shifts across the whole frame.
  let moving = 0, total = 0
  for (let i = 0; i < a.length; i += 3) {
    const d = delta(a[i], b[i])
    if (d > 13) moving++
    total += d
  }
  if (moving * 3 > a.length * .12 || total * 3 > a.length * 7) return null

  const rx = Math.max(4, Math.round(Math.min(width, height) * .051))
  const ry = Math.round(rx * .58)
  return points.map(point => {
    const x = Math.round(point.x * width), y = Math.round(point.y * height)
    if (!(x >= rx * 2 && x < width - rx * 2 && y >= ry * 2 && y < height - ry * 2)) return 0
    let inner = 0, outer = 0
    for (let j = -2 * ry; j < 2 * ry; j++) {
      for (let i = -2 * rx; i < 2 * rx; i++) {
        const k = (y + j) * width + x + i
        const d = delta(a[k], b[k])
        if (i >= -rx && i < rx && j >= -ry && j < ry) inner += d
        else outer += d
      }
    }
    // The ring around a moving head tends to move with it. Speech should
    // produce stronger local change in the marked mouth than in the ring.
    const area = 4 * rx * ry
    const ring = outer / (area * 3)
    return ring > 10 ? 0 : clamp((inner / area - 2 * ring - 2) / 18)
  })
}

// Kept independent of camera APIs so tests can supply synthetic luma frames.
export class SeatEstimate {
  constructor() { this.reset() }

  reset() {
    this.last = null
    this.candidate = -1
    this.since = Infinity
  }

  step(now, pixels, width, height, points, speech) {
    const key = [width, height, ...points.flatMap(p => [p.x, p.y])].join('/')
    const prior = this.last
    this.last = { now, pixels, key }
    const fresh = prior && key === prior.key && now > prior.now && now - prior.now <= freshFor
    const motion = fresh && measure(prior.pixels, pixels, width, height, points)
    if (!motion || !speech) {
      this.candidate = -1
      this.since = Infinity
      return { active: -1, motion: motion || Array(points.length).fill(0) }
    }
    const max = Math.max(0, ...motion)
    const best = motion.indexOf(max)
    const runnerUp = Math.max(0, ...motion.filter((_, i) => i !== best))
    if (runnerUp >= .2 || max < .22 || max < runnerUp * 1.8 + .05) {
      this.candidate = -1
      this.since = Infinity
    } else if (best !== this.candidate) {
      this.candidate = best
      this.since = now
    }
    return { active: now - this.since >= 55 ? this.candidate : -1, motion }
  }
}

// A conservative activity gate. Absolute level alone also fires on hiss,
// rumble and loud steady room noise. Nothing here identifies a voice.
export function soundGate(samples, spectrum, sampleRate) {
  let mean = 0, square = 0
  for (const v of samples) { mean += v; square += v * v }
  const rms = Math.sqrt(Math.max(0, square / samples.length - (mean / samples.length) ** 2))
  const level = clamp(rms * 7)
  if (!(rms > .009 && rms < .48)) return { level, speech: false }
  let sum = 0, band = 0, peak = 0
  for (let i = 1; i < spectrum.length; i++) {
    const hz = i * sampleRate / (2 * spectrum.length)
    const energy = 10 ** (spectrum[i] / 10)
    sum += energy
    peak = Math.max(peak, energy)
    if (hz > 115 && hz < 3700) band += energy
  }
  return { level, speech: band > .66 * sum && peak < .79 * sum }
}

function release(stream) {
  stream?.getTracks().forEach(track => track.stop())
}

export class LocalFeed {
  constructor(videoElement) {
    this.video = videoElement
    this.session = null
  }

  get running() { return !!this.session?.ready && !this.video.ended }
  get hasAudio() {
    const s = this.session
    return !!s?.analyser && s.context.state === 'running' && s.track.readyState === 'live' && !s.track.muted
  }

  async start(file = null, audio = true) {
    this.stop()
    const video = this.video
    const s = this.session = {
      controller: new AbortController(),
      estimate: new SeatEstimate(),
      lastRead: -Infinity,
    }
    const signal = s.controller.signal
    const terminate = () => { if (this.session === s) this.stop() }
    try {
      // Unlock audio while the explicit user gesture is current. The analyser
      // is a sink. A live microphone is never routed back to a speaker.
      if (audio && globalThis.AudioContext) {
        try {
          s.context = new AudioContext()
          s.context.resume().catch(() => {})
        } catch { /* A disabled audio engine leaves manual captions usable. */ }
      }
      video.playsInline = true
      video.muted = !file || !audio
      if (file) {
        if (!(file instanceof Blob)) throw new TypeError('Choose a local video file.')
        s.url = URL.createObjectURL(file)
        video.src = s.url
      } else {
        if (!navigator.mediaDevices?.getUserMedia) throw new Error('Camera access needs a secure browser context.')
        const capture = mic => navigator.mediaDevices.getUserMedia({ video: true, audio: mic })
        let stream
        try { stream = await capture(!!audio) }
        catch (error) {
          if (signal.aborted || !audio || error.name !== 'NotFoundError') throw error
          stream = await capture(false)
        }
        // Permission dialogs can outlive a mode switch or a second start.
        if (signal.aborted) { release(stream); return false }
        s.stream = stream
        for (const t of stream.getVideoTracks()) t.addEventListener('ended', terminate, { signal })
        video.srcObject = stream
      }
      await video.play()
      if (signal.aborted) return false
      video.addEventListener('ended', terminate, { signal })
      video.addEventListener('error', terminate, { signal })
      for (const name of ['pause', 'seeking', 'resize', 'waiting']) {
        video.addEventListener(name, () => {
          s.estimate.reset()
          s.result = null
          s.lastRead = -Infinity
        }, { signal })
      }
      if (audio && s.context) {
        try {
          // captureStream doesn't rewire the video element. Reopening a file
          // can use a fresh context, and its native playback controls still work.
          if (file) s.stream = video.captureStream?.() ?? video.mozCaptureStream?.()
          s.track = s.stream?.getAudioTracks()[0]
          if (s.track) {
            s.source = s.context.createMediaStreamSource(s.stream)
            const a = s.context.createAnalyser()
            a.fftSize = 2048
            a.smoothingTimeConstant = .25
            s.wave = new Float32Array(a.fftSize)
            s.bins = new Float32Array(a.frequencyBinCount)
            s.source.connect(a)
            s.analyser = a
          }
        } catch { /* Files without a capturable audio track use manual seats. */ }
      }
      if (video.requestVideoFrameCallback) {
        const presented = (_, meta) => {
          if (signal.aborted) return
          s.frame = meta.presentedFrames
          s.callback = video.requestVideoFrameCallback(presented)
        }
        s.callback = video.requestVideoFrameCallback(presented)
      }
      s.ready = true
      return true
    } catch (error) {
      if (signal.aborted) return false
      terminate()
      throw error
    }
  }

  sample(points) {
    const s = this.session, video = this.video
    const marks = points.slice(0, 3)
    if (!this.running || video.paused || video.seeking || video.readyState < 2 ||
        !video.videoWidth || !video.videoHeight) return empty(marks.length)
    const now = performance.now()
    const key = marks.map(p => [p.x, p.y]).join('/')
    if (key !== s.key) {
      s.key = key
      s.estimate.reset()
      s.result = null
      s.lastRead = -Infinity
    }
    const frame = s.frame ?? video.currentTime
    if (now - s.lastRead < 72 || frame === s.lastFrame) {
      if (now - s.lastRead > freshFor) {
        s.estimate.reset()
        s.result = null
      }
      if (!s.result) return empty(marks.length)
      return this.hasAudio ? s.result : { active: -1, level: 0, motion: s.result.motion }
    }
    s.lastRead = now
    s.lastFrame = frame
    let level = 0, speech = false
    if (this.hasAudio) {
      s.analyser.getFloatTimeDomainData(s.wave)
      s.analyser.getFloatFrequencyData(s.bins)
      const gate = soundGate(s.wave, s.bins, s.context.sampleRate)
      level = gate.level
      speech = gate.speech
    }
    if (!marks.length) return s.result = empty(0, level)
    const factor = Math.min(1, 320 / Math.max(video.videoWidth, video.videoHeight))
    const w = Math.round(video.videoWidth * factor), h = Math.round(video.videoHeight * factor)
    try {
      if (!s.ctx) {
        const canvas = document.createElement('canvas')
        s.ctx = canvas.getContext('2d', { willReadFrequently: true, alpha: false })
      }
      const canvas = s.ctx.canvas
      if (canvas.width !== w || canvas.height !== h) {
        canvas.width = w
        canvas.height = h
      }
      s.ctx.drawImage(video, 0, 0, w, h)
      const rgba = s.ctx.getImageData(0, 0, w, h).data
      const luma = new Uint8Array(w * h)
      for (let i = 0; i < luma.length; i++) {
        const j = 4 * i
        luma[i] = (rgba[j] + 2 * rgba[j + 1] + rgba[j + 2]) >> 2
      }
      return s.result = { level, ...s.estimate.step(now, luma, w, h, marks, speech) }
    } catch {
      s.estimate.reset()
      return s.result = empty(marks.length, level)
    }
  }

  stop() {
    const s = this.session
    if (!s) return
    this.session = null
    s.controller.abort()
    const video = this.video
    if (s.callback != null) video.cancelVideoFrameCallback?.(s.callback)
    release(s.stream)
    s.source?.disconnect()
    s.analyser?.disconnect()
    s.context?.close().catch(() => {})
    s.estimate.reset()
    if (s.ctx) s.ctx.canvas.width = 0
    video.pause()
    video.srcObject = null
    video.removeAttribute('src')
    video.load()
    if (s.url) URL.revokeObjectURL(s.url)
  }
}
