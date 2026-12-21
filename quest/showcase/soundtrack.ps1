# Run after npm run capture. -MixOnly renders just the local WAV for monitoring.
[CmdletBinding()]
param([switch] $MixOnly)

$ErrorActionPreference = 'Stop'
$folder = Join-Path $PSScriptRoot '.artifacts\soundtrack'
$delivery = Join-Path $PSScriptRoot '..\..\build\quest-0.3'
$source = Join-Path $delivery 'Hearth-Quest-Simulator.mp4'
$target = Join-Path $delivery 'Hearth-Quest-Spatial.mp4'
$mix = Join-Path $folder 'Hearth-Quest-Spatial.wav'
if (-not $MixOnly -and -not (Test-Path -LiteralPath $source -PathType Leaf)) {
    throw 'Run npm run capture to render the 17-second silent film first.'
}
$encoder = $env:FFMPEG_PATH
if (-not $encoder) {
    $encoder = & python -c 'import imageio_ffmpeg; print(imageio_ffmpeg.get_ffmpeg_exe())'
    if ($LASTEXITCODE -ne 0) { throw 'Set FFMPEG_PATH or install imageio-ffmpeg for Python.' }
}
New-Item -ItemType Directory -Path $folder -Force | Out-Null

# Explicit file output avoids opening either the system microphone or speakers.
Add-Type -AssemblyName System.Speech
$voice = New-Object System.Speech.Synthesis.SpeechSynthesizer
try {
    $voice.Rate = -1
    $lines = @(
        @{ Name = 'Microsoft Zira Desktop';  Text = 'Where is the cup?' },
        @{ Name = 'Microsoft David Desktop'; Text = 'On the table.' },
        @{ Name = 'Microsoft Zira Desktop';  Text = 'Coffee or tea?' }
    )
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $voice.SelectVoice($lines[$i].Name)
        $voice.SetOutputToWaveFile((Join-Path $folder "line-$i.wav"))
        $voice.Speak($lines[$i].Text)
        $voice.SetOutputToNull()
    }
} finally {
    $voice.Dispose()
}

# Stationary and moving equal-power pans. All accompanying sounds are generated
# here from oscillators and filtered seeded noise. No sample downloads.
@'
import { execFileSync } from 'node:child_process'
import { join } from 'node:path'
const [folder, ffmpeg, wave] = process.argv.slice(2)
const rate = 48000, seconds = 17, tau = 2 * Math.PI
const samples = new Float32Array(rate * seconds * 2)
const { sin, cos, exp, abs, min, max, round, sqrt } = Math
function put(i, value, pan) {
  if (i >= rate * seconds) return
  const angle = (1 + pan) * Math.PI / 4
  samples[2*i] += value * cos(angle)
  samples[2*i+1] += value * sin(angle)
}

function line(id, start, pan) {
  const raw = execFileSync(ffmpeg, ['-loglevel','error','-i',join(folder,'line-'+id+'.wav'),
    '-af','highpass=f=85,lowpass=f=9200,acompressor=threshold=0.08:ratio=2.5:attack=8:release=70',
    '-ac','1','-ar',String(rate),'-f','f32le','pipe:1'])
  const clip = new Float32Array(raw.buffer, raw.byteOffset, raw.length / 4)
  // SAPI writes about 0.8 seconds of extra silence after the last syllable.
  const threshold = value => abs(value) > .002
  const first = clip.findIndex(threshold)
  const last = clip.findLastIndex(threshold)
  if (first === -1) throw Error('Empty voice line ' + id)
  const from = max(0, first - round(rate * .014))
  const until = min(clip.length, last + round(rate * .050))
  const length = until - from
  if (length > rate * 1.5) throw Error('Voice line ' + id + ' exceeds its time slot.')
  let power = 0, peak = 0
  for (let i = from; i < until; i++) {
    power += clip[i] ** 2
    peak = max(peak, abs(clip[i]))
  }
  const gain = min(.165 / sqrt(power / length), .86 / peak)
  console.log('Voice', id+1, 'at', start, 'duration', (length / rate).toFixed(3), 's, pan', pan)
  let reflection = 0
  for (let j = 0; j < length; j++) {
    const i = round(start * rate) + j
    const value = clip[from+j] * gain * min(1, j / 144, (length-j) / 480)
    put(i, value, pan)
    reflection += .31 * (value - reflection)
    put(i+1152, reflection * .070, -pan * .65)
    put(i+2112, reflection * .045, pan * .55)
    put(i+3456, reflection * .022, -pan)
  }
}
line(0, 8.10, -.50)
line(1, 9.77, 0)
line(2, 11.44, .50)

function bell(start, pitch, pan, gain, decay = .39) {
  const f = 440 * 2 ** ((pitch - 69) / 12)
  for (let j = 0; j < rate * decay * 7; j++) {
    const t = j / rate, phase = tau * f * t
    const env = gain * (1 - exp(-340*t)) * exp(-t/decay)
    const chime = .70 * sin(phase) + .27 * sin(phase * 1.003)
      + .25 * exp(-10*t) * sin(phase * 2.009) + .15 * exp(-24*t) * sin(phase * 4.128)
    const i = round(start * rate) + j
    put(i, env * chime, pan)
    put(i+6336, env * chime * .105, -pan)
  }
}
function chord(start, length, tones, level) {
  tones.forEach((pitch,k) => {
    const f = 440 * 2 ** ((pitch - 69) / 12)
    for (let j = 0; j < rate * length; j++) {
      const t = j / rate, phase = tau * f * t
      const env = min(1,t/.27,(length-t)/.67)
      const body = .57 * sin(phase) + .40 * sin(phase * 1.0036) + .12 * sin(phase * 2.002)
      put(round(start * rate) + j, body * env * level, (k - 1) * .26)
    }
  })
}

// A soft ceramic motif, the room-scanning sweep, and a shorter answer from Pip.
chord(.02,4.45,[45,52,61],.031)
bell(.14,69,-.27,.138,.47)
bell(.44,73,-.13,.105)
bell(.75,76,.09,.09,.65)
bell(2.16,71,.23,.093)
bell(2.46,73,.04,.085,.64)
chord(3.85,4.26,[42,49,57],.028)
let seed = 183, low = 0, high = 0
for (let j = 0; j < rate * 3.6; j++) {
  const t = j / rate, x = t / 3.6
  seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0
  const noise = (seed / 4294967296) - .5
  low += .019 * (noise - low)
  high += (.051 + x * .135) * (noise - high)
  const sweep = .20 * (high - low) + .013 * sin(tau * (205*t + 29*t*t))
  put(round(4.08*rate) + j, sweep * sin(Math.PI*x), 1.42*x - .71)
}
for (let i = 0; i < 5; i++) bell(4.4 + .67*i,[66,69,71,73,76][i],-.57 + .285*i,.068,.21)
bell(7.41,81,.42,.058,.26)
chord(7.9,5.23,[40,47,56],.009)
chord(12.95,2.63,[38,45,54],.027)
bell(13.07,69,.18,.103)
bell(13.26,74,.25,.09)
bell(13.62,78,.31,.074,.54)
chord(14.93,2.03,[45,52,61],.030)
bell(15.09,76,.05,.087)
bell(15.34,73,-.1,.10)
bell(15.64,69,-.27,.114,.54)
let peak = 0
for (let i = 0; i < samples.length; i++) {
  samples[i] *= min(1, (samples.length - i) / (rate * .46))
  peak = max(peak, abs(samples[i]))
}
if (!Number.isFinite(peak) || peak <= 0) throw Error('Invalid mix.')
const gain = min(1.15, .81 / peak)
for (let i = 0; i < samples.length; i++) samples[i] *= gain
execFileSync(ffmpeg, ['-y','-loglevel','error','-f','f32le','-ar',String(rate),'-ac','2',
  '-i','pipe:0','-c:a','pcm_s24le',wave], {input:Buffer.from(samples.buffer)})
console.log('17 seconds, stereo, 48 kHz, peak', (20 * Math.log10(peak * gain)).toFixed(2), 'dBFS')
'@ | node --input-type=module - $folder $encoder $mix
if ($LASTEXITCODE -ne 0) { throw 'Soundtrack synthesis failed.' }
& $encoder -hide_banner -loglevel error -nostdin -y -i $mix -codec:a libmp3lame -b:a 192k (Join-Path $folder 'tour.mp3')
if ($LASTEXITCODE -ne 0) { throw 'Browser soundtrack failed.' }
if ($MixOnly) {
    Write-Output $mix
    return
}

& $encoder -hide_banner -loglevel error -nostdin -y -i $source -i $mix -map 0:v:0 -map 1:a:0 -c:v copy -c:a aac -b:a 192k -movflags '+faststart' -shortest $target
if ($LASTEXITCODE -ne 0) { throw 'Could not mux the stereo demo.' }
Write-Output $target
$vertical = Join-Path $delivery 'Hearth-Quest-Vertical.mp4'
if (Test-Path -LiteralPath $vertical) {
    $output = Join-Path $delivery 'Hearth-Quest-Short.mp4'
    & $encoder -hide_banner -loglevel error -nostdin -y -i $vertical -i $mix -map 0:v:0 -map 1:a:0 -c:v copy -c:a aac -b:a 192k -movflags '+faststart' -shortest $output
    if ($LASTEXITCODE -ne 0) { throw 'Could not mux the portrait demo.' }
    Write-Output $output
}
