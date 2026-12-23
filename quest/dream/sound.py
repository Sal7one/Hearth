"""Compose the dream's sound from scratch: python quest/dream/sound.py  (needs numpy and an ffmpeg with libvorbis).

Nothing is sampled. Loops are rendered onto a circle, so every tail wraps into the start without a seam.
"""
import os
import subprocess
import sys
import wave

import numpy as np

SR = 48000
OUT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../src/main/assets/dream"))
rng = np.random.default_rng(8)


def ffmpeg():
    if os.environ.get("FFMPEG_PATH"):
        return os.environ["FFMPEG_PATH"]
    import imageio_ffmpeg
    return imageio_ffmpeg.get_ffmpeg_exe()


def save(name, audio, quality=4):
    audio = np.atleast_2d(audio)
    audio = audio / max(np.abs(audio).max(), 1e-9) * .82
    path = os.path.join(OUT, name + ".wav")
    with wave.open(path, "wb") as w:
        w.setnchannels(audio.shape[0])
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes((audio.T * 32767).astype("<i2").tobytes())
    ogg = path[:-3] + "ogg"
    subprocess.run([ffmpeg(), "-y", "-loglevel", "error", "-i", path, "-c:a", "libvorbis", "-q:a", str(quality), "-map_metadata", "-1", ogg], check=True)
    os.remove(path)
    print(name, f"{audio.shape[1] / SR:.1f}s", os.path.getsize(ogg) // 1024, "KB")


def hz(note):
    return 440 * 2 ** ((note - 69) / 12)


def ring(length, seconds):
    """Circular frequency-domain reverb, dark and wide."""
    n = int(seconds * SR)
    t = np.arange(n) / SR
    out = []
    for _ in range(2):
        noise = rng.normal(0, 1, n) * np.exp(-t * 6.9 / seconds) * np.minimum(1, t / .03)
        spectrum = np.fft.rfft(noise)
        f = np.fft.rfftfreq(n, 1 / SR)
        out.append(np.fft.irfft(spectrum / (1 + (f / 2300) ** 2) * (f > 90), n))
    pad = np.zeros((2, length))
    for c in range(2):
        for i in range(0, n, length):
            part = out[c][i:i + length]
            pad[c, :len(part)] += part
    return pad / np.sqrt((pad ** 2).sum(1, keepdims=True))


def wet(dry, seconds, amount):
    room = ring(dry.shape[1], seconds)
    tail = np.fft.irfft(np.fft.rfft(dry, axis=1) * np.fft.rfft(room, axis=1), dry.shape[1], axis=1)
    return dry * (1 - amount * .5) + tail * amount


def stamp(track, sound, at, pan=0.0, gain=1.0):
    index = (int(at * SR) + np.arange(len(sound))) % track.shape[1]
    np.add.at(track[0], index, sound * gain * np.cos((pan + 1) * np.pi / 4))
    np.add.at(track[1], index, sound * gain * np.sin((pan + 1) * np.pi / 4))


def bell(note, seconds=3.2, bright=1.0):
    """A soft music-box tine."""
    t = np.arange(int(seconds * SR)) / SR
    f = hz(note)
    tone = np.sin(2 * np.pi * f * t) * np.exp(-t * 1.9)
    tone += .34 * bright * np.sin(2 * np.pi * f * 2.0 * t) * np.exp(-t * 3.4)
    tone += .16 * bright * np.sin(2 * np.pi * f * 5.42 * t) * np.exp(-t * 11)
    return tone * np.minimum(1, t / .004) * np.minimum(1, (seconds - t) / .08)


# --- music: 8 chords, 8 seconds each, in D flat lydian ------------------------------------------------
BAR = 8.0
CHORDS = [(49, 56, 60, 65, 68), (46, 53, 58, 61, 68), (42, 54, 58, 61, 65), (44, 56, 60, 63, 70),
          (49, 56, 63, 65, 72), (41, 53, 60, 63, 68), (42, 54, 61, 65, 68), (44, 51, 58, 60, 66)]
total = int(len(CHORDS) * BAR * SR)
pad = np.zeros((2, total))
for i, chord in enumerate(CHORDS):
    n = int((BAR + 5) * SR)
    t = np.arange(n) / SR
    shape = np.minimum(1, t / 3.2) * np.minimum(1, (BAR + 5 - t) / 4.6)
    shape = shape * shape * (3 - 2 * shape)
    for k, note in enumerate(chord):
        for side in (-1, 1):
            f = hz(note) * (1 + side * .0017)
            drift = .003 * np.sin(2 * np.pi * (.11 + .03 * k) * t + k * 2 + side)
            phase = 2 * np.pi * np.cumsum(f * (1 + drift)) / SR + rng.uniform(0, 6)
            voice = np.sin(phase) + .30 * np.sin(2 * phase) * (.6 + .4 * np.sin(2 * np.pi * .09 * t + k)) + .10 * np.sin(3 * phase)
            breath = .78 + .22 * np.sin(2 * np.pi * .125 * t + k * 1.3)
            stamp(pad, voice * shape * breath, i * BAR, side * (.25 + .12 * k), .17 / (1 + .16 * k))
tines = np.zeros((2, total))
SCALE = [61, 63, 65, 67, 68, 70, 72, 73, 75, 77, 80]
position = 5
for beat in np.arange(0, len(CHORDS) * BAR, 1.0):
    chord = {n % 12 for n in CHORDS[int(beat // BAR)]}
    if rng.random() > (.62 if beat % 2 == 0 else .30):
        continue
    position = int(np.clip(position + rng.integers(-3, 4), 0, len(SCALE) - 1))
    while beat % 4 == 0 and SCALE[position] % 12 not in chord:
        position = (position + 1) % len(SCALE)
    at = beat + rng.normal(0, .012)
    note, pan = SCALE[position] + 12, rng.uniform(-.7, .7)
    for echo in range(3):
        stamp(tines, bell(note, 3.0, 1 - echo * .4), at + echo * .75, pan * (-1) ** echo, .15 * .42 ** echo)
save("music", wet(pad, 4.5, .55) + wet(tines, 5.0, .7), 5)

# --- fire: low roar, soft hiss, irregular pops ----------------------------------------------------------------
n = 14 * SR
f = np.fft.rfftfreq(n, 1 / SR)


def coloured(low, high, slope):
    phase = np.exp(1j * rng.uniform(0, 2 * np.pi, len(f)))
    x = np.fft.irfft(phase * ((f > low) & (f < high)) / np.maximum(f, 20) ** slope, n)
    return x / x.std()


t = np.arange(n) / SR
fire = coloured(40, 420, .9) * (.75 + .25 * np.sin(2 * np.pi * t * 3 / 14)) * .11 + coloured(700, 6000, .7) * .028
for _ in range(230):
    size = rng.pareto(2.2) * .10 + .03
    m = int(rng.uniform(.002, .014) * SR)
    pop = rng.normal(0, 1, m) * np.exp(-np.arange(m) / m * 6) * min(size, .85)
    np.add.at(fire, (rng.integers(n) + np.arange(m)) % n, pop)
save("fire", fire, 3)

# --- wind over the cloud sea -----------------------------------------------------------------------------------
n = 24 * SR
f = np.fft.rfftfreq(n, 1 / SR)
t = np.arange(n) / SR
wind = np.stack([coloured(90, 900, 1.1) * (.55 + .30 * np.sin(2 * np.pi * t * 2 / 24 + c * 1.4) + .15 * np.sin(2 * np.pi * t * 5 / 24 + c)) for c in (0, 1)])
save("wind", wind, 2)


def once(sound, seconds, room, amount):
    dry = np.zeros((2, int(seconds * SR)))
    for item in sound:
        stamp(dry, *item)
    out = wet(dry, room, amount)
    fade = np.minimum(1, (seconds - np.arange(out.shape[1]) / SR) / .5)
    return out * fade


# --- whale: two gliding calls -------------------------------------------------------------------------------------
def call(path, seconds):
    t = np.arange(int(seconds * SR)) / SR
    pitch = np.interp(t / seconds, np.linspace(0, 1, len(path)), path)
    pitch = np.convolve(np.pad(pitch, 4800, "edge"), np.hanning(9601) / np.hanning(9601).sum(), "valid")[:len(t)]
    phase = 2 * np.pi * np.cumsum(pitch * (1 + .006 * np.sin(2 * np.pi * 4.6 * t))) / SR
    tone = np.sin(phase) + .42 * np.sin(2 * phase + .4) + .16 * np.sin(3 * phase) + .05 * np.sin(5 * phase)
    return tone * np.sin(np.pi * t / seconds) ** .8


save("whale", once([(call([92, 138, 185, 172, 116], 4.2), 0, -.1, .8), (call([165, 247, 220, 277, 208], 3.4), 4.0, .2, .5)], 13, 7, .8).mean(0), 4)
# --- a word learned: rising tines, with a shimmer --------------------------------------------------------------------
notes = [(73, 0), (77, .11), (80, .22), (85, .36), (89, .52)]
save("learned", once([(bell(n_, 2.6), at, -.4 + i * .2, .5) for i, (n_, at) in enumerate(notes)], 4.5, 3, .55).mean(0), 4)
save("lantern", once([(bell(85, 2.2, .7), 0, 0, .6), (bell(92, 1.8, .4), .06, 0, .22)], 3, 2.4, .5).mean(0), 4)
# --- crossing over: a breath of air and a chord -------------------------------------------------------------------------
n = 7 * SR
f = np.fft.rfftfreq(n, 1 / SR)
t = np.arange(n) / SR
swell = coloured(200, 5200, .9) * np.sin(np.pi * np.clip(t / 5.2, 0, 1)) ** 2 * .10
bloom = [(swell, 0, 0, 1.0)] + [(bell(n_, 3.4, .6), .9 + i * .34, -.6 + i * .2, .22) for i, n_ in enumerate((61, 68, 72, 77, 80, 84, 89))]
save("bloom", once(bloom, 7.5, 4, .6), 4)
