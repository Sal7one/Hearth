# Hearth and Hex on the same recordings

28 December 2026 · [Interactive results](index.html) · [Per-clip data](data/) · [Reproduction guide](../../../scripts/speech/hex-compare/README.md)

**Parakeet 110M was the fastest English model in this comparison.** On the Samsung phone, Hearth's
experimental integration processed 55.96 seconds of speech in 3.21 seconds
with 14 errors in 140 reference words. Hex took 3.25 seconds. Their order
flipped between blocks. Across both platforms, all **204 paired 110M
transcripts** matched exactly, including repeats. All 32 paired Parakeet
Unified transcripts also matched. These are local tests of a prototype.
For the subsequent integration into Hearth, see [local model setup](../../models/gguf-speech.md).
These tests kept the installed apps and their settings unchanged.

## Checks after integration

Hearth now offers Parakeet 110M, Parakeet Unified English and Cohere
Transcribe 2 Nano Q8 as optional downloads. [Install a model](../../models/gguf-speech.md)
or follow the [phone](../../../scripts/speech/hex-compare/android/) and
[Windows](../../../scripts/speech/hex-compare/windows/) reproduction steps.

**Windows.** The production Kotlin and JNI file path returned identical
text on the CPU and the automatically selected RTX 5070 for all 24 pairs
of model and recording. Cohere Nano Q8 made 11 word errors on FLEURS,
Unified made 12 and 110M made 14. All three recognized every reference word
in the separate 22-word JFK diagnostic. On these recordings, each device's
output also matched the corresponding Hex output after normalization.
The [verification record](data/production-windows.json) includes exact
transcripts, model and DLL digests, and the selected device.

| Production decoder | Ryzen 7 7800X3D CPU | RTX 5070 Vulkan | GPU speed relative to audio | Word edits / 140 |
| --- | ---: | ---: | ---: | ---: |
| Parakeet 110M | 0.899 s | 0.284 s | 197× | 14 |
| Parakeet Unified | 3.724 s | 0.463 s | 121× | 12 |
| Cohere Nano Q8 | 2.472 s | 0.619 s | 90× | 11 |

These are three warm passes on 55.96 seconds of English, with four CPU
threads requested. We sum the median time per recording. Every pass
produced the same text. Opening the models in the timed Vulkan run took
another 0.63–0.96 seconds. A first start can take several seconds while
shaders compile. Timing excludes audio capture, translation and display.

**Samsung captions.** Try **Parakeet 110M → Patient** for English sentences.
With the production speech session, 110M took 3.71 seconds to decode 55.96
seconds of audio and made 13 word errors. Standard took 3.79 seconds with
24 errors. The longer setting let more phrases finish naturally. It can
wait up to 12 seconds during uninterrupted speech, compared with four
seconds on Standard. Both can finish after a 600 ms pause. The [Android
results](data/production-android.md) include both Parakeet models, Cohere
Nano Q8, Whisper Small, individual passes and phone temperatures.

**Samsung Whisper Small.** We alternated the full and shorter encoder
windows in the order full, short, short, full. On the same 55.96 seconds of
English speech, the full runs took 109.31 and 117.10 seconds. The shorter
windows took 52.80 and 52.88 seconds, **2.14× faster** comparing means.
Word edits fell from 15 to 14 in both comparisons. Four transcripts
changed. The phone warmed from 34.3 °C to 37.5 °C at the battery sensor.
This measures decoding with the shared Small Q5_1 CPU rule, excluding model
load, capture and display. The change applies to English transcription
with the pinned Android model. Tiny retains its previous settings.

The seven English clips are a small test. The results do not establish
accuracy in other languages or the delay until a live subtitle appears.
Quest builds passed host checks. No headset was connected.

## Matched native tests

The phone was a Samsung SM-S908E with an SM8450 running Android 16.
The PC had a Ryzen 7 7800X3D and RTX 5070. For the rows below both
programs requested four CPU threads, used the same audio and weights,
and kept the model loaded. Time covers warm decoding in seconds, lower
is better. Errors are word edits out of 140. See [Android](data/fleurs-android.json)
and [Windows](data/fleurs-windows.json) for every model and paired timings.

| Platform and model | Hex | Hearth | Hex edits | Hearth edits | Passes per runner |
|---|---:|---:|---:|---:|---:|
| Android · Parakeet 110M Q8 | 3.25 s | 3.21 s | 14 | 14 | 6 |
| Android · Parakeet Unified Q8 | 16.46 s | 16.43 s | 12 | 12 | 1 |
| Android · Whisper Small Q5_1 | 44.18 s | 117.04 s | 15 | 15 | 1 |
| Android · Whisper Tiny Q5_1 | 4.63 s | 13.17 s | 124 | 22 | 1 |
| Windows · Parakeet 110M Q8 | 1.01 s | 1.04 s | 14 | 14 | 3 |
| Windows · Parakeet Unified Q8 | 4.21 s | 4.26 s | 12 | 12 | 3 |
| Windows · Cohere Nano Q8 | 3.49 s | 3.15 s | 11 | 11 | 3 |
| Windows · Nemotron 3.5, Hex Q8 | 4.38 s | 4.79 s | 22 | 20 | 3 |

- **Parakeet.** Both sides linked the same static engine archives per platform.
  Hearth used its native Android speech session and the Windows Kotlin/JNI path.
  Hex used its Android benchmark, compiled for Windows with a clock and memory
  compatibility header and Hex's desktop runtime. Unified on Android is an
  experiment with desktop weights. Both proofs decode the complete clip.
- **Whisper.** Hex's app settings resize the encoder window and implement
  decoding and retry rules. Hearth used its dot-product Bench path. Small
  was 2.65 times faster through Hex on one pass. The shorter Tiny time came
  with repeated text on two clips, especially `fleurs-en-1897`.
  See [raw outputs](data/fleurs-android.jsonl). This comparison covers the
  native runners and their settings, before app-level text cleanup.
- **Cohere and Nemotron.** Hearth gives the model an English hint. The Hex
  native benchmark leaves it unset. On Windows only the Nemotron transcription
  of `fleurs-en-1738` differed, including how it split “T Rex”. Android's
  experimental Hex Nemotron conversion inside Hearth took 18.22 s with 20 edits.
  Stock Hearth took 19.90 s with 31 edits. The two conversions, prompts and
  whole-clip versus streaming behavior differ, so this does not isolate any
  single cause.

## Hearth alternatives on the Samsung

| Native path | Speed vs real time | Word errors | Peak process RSS |
|---|---:|---:|---:|
| Parakeet 110M proof | 17.46× | 10.00% | 309 MiB |
| Phonon 2.5 | 15.07× | 16.43% | 747 MiB |
| Cohere Nano, Hex Q8 via Hearth's existing backend | 9.38× | 13.57% | 539 MiB |
| Cohere Nano Q4_K_M | 7.68× | 13.57% | 355 MiB |
| Telegram TinyASR | 4.37× | 9.29% | 113 MiB |
| Parakeet Unified proof | 3.41× | 8.57% | 1149 MiB |
| Nemotron 3.5 native | 2.81× | 22.14% | 937 MiB |

The 110M result uses six passes. Other phone models had one measured pass.
TinyASR made one fewer error than 110M. Seven clips cannot establish general
accuracy. Peak RSS covers the standalone process. The Android thermal status
ranged from 0 to 2. The harness paused when it observed level 2 between runs.
See the per-run metadata for the start and end states.

## Official Hex 3.9.1 on Windows

The [portable release](https://github.com/anomalyco/hex/releases/tag/v3.9.1)
used an isolated model directory and its embedded local transcription service.
Each figure includes WAV parsing and loopback request time after warmup. The
CPU used Hex defaults, up to eight workers. Vulkan used the RTX 5070.
These timings have a different boundary from the four-thread native table.

| Model | CPU | RTX 5070 Vulkan | Word error rate |
|---|---:|---:|---:|
| Parakeet 110M, imported | 68.29× | 115.36× | 10.00% |
| Parakeet Unified English | 17.52× | 83.44× | 8.57% |
| Cohere Nano Q8 | 25.40× | 71.65× | 7.86% |
| Nemotron 3.5 | 11.94× | 42.93× | 14.29% |

Warm throughput hides startup costs. The first Hex 110M Vulkan request on
the first 8.64-second clip took 8.26 seconds. Hearth's first native CUDA
Nemotron decode took 24.75 seconds. Stock Hearth CUDA then reached 44.24×
with 25 edits. Hex's own [internal GPU decode timer](data/fleurs-hex-offline.json)
measured Nemotron at 52.25× with 20 edits. Their Nemotron conversions and
decode paths differ. [Service data](data/fleurs-hex-service.jsonl)

## Hex's audio and streaming checks

- The [11-second diagnostic](data/jfk-android.json) took 636 ms through Hex
  and 639 ms through Hearth on Android with 110M. Both had zero errors.
  On a single [paced RTX 5070 replay](data/jfk-hex-finish.jsonl), Hex
  Nemotron finished a stream in 54 ms. Unified fell back to whole-clip
  decoding and took 261 ms. Both exclude the held-back 200 ms audio tail.
  Neither is the time to first visible subtitle.
- The [66 synthetic vocabulary clips](data/proper-names.json) cover 48 target
  names and 18 distractors, with no vocabulary hints. Parakeet 110M recovered
  40/48 names and made one false replacement in both runners. On the same
  Samsung, Hearth with Cohere Nano Q8 recovered 45/48 with zero false
  replacements. Parakeet took 9.14 s in Hex and 9.85 s in Hearth. Cohere
  took 21.20 s. All clips in the checked-out manifest were included.
- The separate Android 40-prompt set has no distributed WAVs in the clone.
  We used the available recordings, with no synthetic recreation. There
  was no microphone, keyboard, translation or Quest display test.

## Method and provenance

[Hearth dd2cbda6](https://github.com/Sal7one/Hearth/tree/dd2cbda61701400caa7798ff0eef5057ad59ebf2) plus the local
[plugin](../../../scripts/speech/hex-compare/bridge/) ·
[Hex 02da46d](https://github.com/anomalyco/hex/tree/02da46dba7b7e4ce07b0882f9e2329590b09a983) ·
[Hex weights](data/hex-weights.json) · [Hearth weights](data/hearth-weights.json)

The seven English recordings come from [FLEURS](data/FLEURS-LICENSE.txt)
with the same peak adjustment as Hearth Bench. Hex's
[diagnostic](https://github.com/anomalyco/hex/blob/02da46dba7b7e4ce07b0882f9e2329590b09a983/android/app/src/diagnostics/assets/speed-test.wav)
retains all PCM samples and uses a manually supplied 22-word reference.
The [vocabulary fixtures](https://github.com/anomalyco/hex/tree/02da46dba7b7e4ce07b0882f9e2329590b09a983/tests/fixtures/vocabulary)
use the [Hex MIT license](data/Hex-LICENSE.txt). No weights or audio are included here.

We excluded run zero, summed per-clip median elapsed times and divided
audio duration by that total for throughput. Word error rates use the first
measured pass and each corpus's own tokenization. Hex's vocabulary scorer
also counted proper names. Identical transcript counts compare strings by
clip and run. The 74 unique clips account for 1,452 measured records across
the test cases, including two timing metrics for the paced replays.
