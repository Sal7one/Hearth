# Speech recognition on a Samsung SM-S908E

26 December 2026 · QTI SM8450 · Android 16 · 14 of 15 models completed

This Samsung processed **55.96 seconds of recorded English in 8.74 seconds**
with Cohere Transcribe 2 Nano. Phonon 2.5 finished in **5.05 seconds** and
made four more word errors. These measurements cover processing after warm-up.
Measuring how soon someone sees a subtitle requires a separate live microphone
test. The phone got hot during Voxtral Mini, so we stopped it before the first
measurement finished.

[39 CPU settings and 3 GPU failures (CSV)](2026-12-26-samsung-speech.csv) ·
[Run Hearth Bench](../../bench/README.md) ·
[Language and streaming guide](2026-12-26-speech-engines.md)

![Processing time and word error rate for the same seven English clips on a Samsung SM-S908E. The dashed line marks the length of the audio.](2026-12-26-samsung-speech.svg)

## Where the differences matter

- **Cohere Transcribe 2 Nano** needed 13.88 s on the standard CPU build and
  8.74 s with Arm dot-product instructions, both using four threads.
  All seven outputs matched across builds. The 13.6% word error rate means
  19 edits against 140 reference words.
- **Phonon 2.5** and **Phonon 2** finished within 0.03 s of each other.
  The newer model made 23 word errors and the older one made 30. Both peaked
  near 1,200 MiB, more than twice Cohere Nano’s 502 MiB. For both Phonon
  models, four threads beat two.
- **Nemotron 3.5 ASR** took 21.89 s with dot product, down from 27.01 s.
  One transcript changed and the total fell from 32 errors to 31.
- **Qwen3-ASR 0.6B** made 17 word errors in 18.39 s. That’s two fewer
  errors than Cohere Nano, with more than twice the processing time and
  about three times the peak memory.
- **Moonshine Tiny EN** finished in 1.56 s with 38 errors. **TranscribePsy**
  took 2.81 s with 30 errors using experimental I8MM and repacked weights.
  Its standard four-thread run took 7.84 s and the plain dot-product build
  took 6.04 s. The [2.79× figure on the home screen](../screenshots/bench/home.png)
  includes repacking.

## All 15 models attempted

The chart shows the 14 completed models. The table also lists the interrupted
run. All recognition used English, including Cohere Transcribe Arabic. Each
standard time uses the reference build and thread count for that model.

| Model | Download | Standard | Setting shown | Time | Audio / time | WER | Peak RSS |
| --- | ---: | ---: | --- | ---: | ---: | ---: | ---: |
| Cohere Transcribe 2 Nano | 335 MB | 13.88 s | Dot product · 4T | 8.74 s | 6.40× | 13.6% | 502 MiB |
| Nemotron 3.5 ASR 0.6B | 742 MB | 27.01 s | Dot product | 21.89 s | 2.56× | 22.1% | 1012 MiB |
| Phonon 2.5 | 339 MB | 5.05 s | Standard · 4T | 5.05 s | 11.09× | 16.4% | 1200 MiB |
| Phonon 2 | 340 MB | 5.02 s | Standard · 4T | 5.02 s | 11.15× | 21.4% | 1200 MiB |
| Cohere Transcribe Arabic | 1558 MB | 57.79 s | Dot product · 4T | 35.72 s | 1.57× | 15.0% | 2590 MiB |
| TranscribePsy 250M | 305 MB | 7.84 s | I8MM repacked · 4T | 2.81 s | 19.93× | 21.4% | 630 MiB |
| Moonshine Tiny EN | 30 MB | 1.56 s | Standard · 4T | 1.56 s | 35.80× | 27.1% | 259 MiB |
| Vosk Small US English 0.15 | 41 MB | 5.70 s | Standard | 5.70 s | 9.81× | 28.6% / 26.4% | 316 MiB |
| Fun-ASR MLT Nano | 891 MB | 36.59 s | Dot product · 4T | 23.34 s | 2.40× | 15.7% | 1213 MiB |
| Omnilingual CTC 300M v2 | 292 MB | 9.42 s | Standard · 4T | 9.42 s | 5.94× | 21.4% | 853 MiB |
| Qwen3-ASR 0.6B | 879 MB | 18.39 s | Standard · 4T | 18.39 s | 3.04× | 12.1% | 1540 MiB |
| OWSM v4 Base 102M | 118 MB | 49.18 s | Dot product · 4T | 47.76 s | 1.17× | 20.7% | 875 MiB |
| Audar V1 Flash | 775 MB | 100.62 s | Dot product · 4T | 90.32 s | 0.62× | 18.6% | 1213 MiB |
| Voxtral Mini Realtime 4B | 2830 MB | – | No measurement | – | – | – | – |
| Whisper Tiny Q5_1 | 32 MB | 16.49 s | Dot product · 4T | 12.83 s | 4.36× | 15.7% | 185 MiB |

## Failures and uncertain results

- **Voxtral Mini Realtime 4B** had yet to finish
  [the first standard CPU step](../screenshots/bench/voxtral-in-progress.png)
  after seven minutes. Android repeatedly reported thermal status 3, so we
  stopped the run manually. We have no timing or transcript for this model.
- **Vulkan** crashed with Whisper Tiny and TranscribePsy. **OpenCL** on
  TranscribePsy returned no text for two clips. The CSV records all three
  failures. We have no GPU speedup to report.
- **Vosk** changed four of seven transcripts between passes. The error count
  fell from 40 to 37. Both scores appear in the chart. No alternative setting
  was tested.
- **OWSM** took 46.40 s and 51.97 s on its two standard runs. The apparent
  1.03× gain falls within that spread. **Whisper Tiny** was faster with
  four dot-product threads than with eight. With eight threads on both builds,
  dot product took 17.60 s versus 16.49 s for the standard build.
- **Audar V1 Flash** took 90.32 s even with dot product. On this phone,
  processing the seven recordings took longer than playing them.

## How to read the measurements

- **Time** is the sum of each clip’s median processing time across two passes, excluding model initialization and one warm-up on the first clip. **Audio / time** divides the 55.96 seconds of source audio by that time. At 2×, a batch takes half as long as playback. A speedup in the CSV instead uses the same model’s standard time as the numerator.
- **Setting shown** is the fastest tested setting that produced stable text across the two passes without a higher word error rate than the standard setting. A model without a qualifying comparison shows its standard timing only. T denotes CPU threads. I8MM uses ARM integer matrix multiplication. Repacked means the engine rearranges the weights for that computation.
- **WER** is word error rate against the reference transcripts. We sum substitutions, insertions and deletions across clips and divide by 140 reference words. Scoring lowercases words, preserves apostrophes and treats other punctuation as separators. One edit changes the score by about 0.71 percentage points. The CSV also records exact first-pass string matches against the standard configuration, including punctuation, and how many strings repeated exactly on pass two.
- **Download** is the size of the pinned package or component set in decimal MB. Installed archives take additional space. **Peak RSS** is the highest worker-process resident memory observed for the setting in MiB. It includes native allocations and mapped pages. The app process and system memory sit outside that number.

### Test conditions

We ran [Hearth Bench](../../bench/README.md) on a physical Samsung SM-S908E with a QTI SM8450, Android 16 and ARM64. USB stayed connected. No microphone recordings, paid APIs or private speech were used. The clips are from Conneau et al., [FLEURS](https://huggingface.co/datasets/google/fleurs), under CC BY 4.0. See the [attribution and conversion notes](../../app/src/main/assets/benchmark/LICENSE.txt) and [test cases](../../app/src/main/assets/benchmark/benchmark-suite.json).

Each setting runs in a fresh Android process. The second pass reverses the order. Bench uses mono 16 kHz audio, raises the level of quiet clips and feeds the shared speech sessions in 100 ms chunks. It collects final events, finishes and resets each session. Whisper receives a whole clip. Vosk uses Hearth’s PCM16 batch recognizer. The measured time includes decoding and finalizing the text. No translation, rendering, speaker assignment or live microphone delay is included.

Whisper Tiny and TranscribePsy used the full CPU and GPU plan. The other measured models used Quick. Full explores more settings, so compare the standard column first. Quick compares the CPU reference with a dot-product build for the GGML paths. The ONNX Runtime engines select kernels internally, so Quick compares four threads with two. Vosk has a single available CPU setting. The app pauses between settings at Android thermal status 2 or above. Some passes reached 2 during decoding. See `max_thermal` in the CSV. The phone was not held at a fixed temperature or clock speed.

The early Whisper Tiny and TranscribePsy runs came from the initial Bench build. OWSM, Nemotron, Cohere Nano, Audar and Fun-ASR used Bench 2.0. The remaining runs used Bench 2.1. The [native registry](../../common-jni/src/main/cpp/speech/backend_registry.h) selects each speech backend by ID and the [benchmark harness](../../bench/src/main/cpp/bench_jni.cpp) checks its ABI and revision before creating a session. An unsupported setting or missing output cannot win a comparison.

### Repeat the comparison

The measurements used the benchmark sources through `e831fa8`. The six ARM64 dot-product libraries rebuilt in `d6c0810` match their measured counterparts byte-for-byte outside the GNU build IDs. Follow [the build and USB instructions](../../bench/README.md#run-over-usb). For an offline run put the pinned model files and intact publisher archives in a local directory. These commands use `./models`. Each completed model gets a separate file in `build/bench/results`. The last command lists Voxtral separately so you can skip it or monitor heat before trying it.

```sh
python bench/run_on_phone.py --mode full --passes 2 --each --models ./models whisper-tiny-q5_1 transcribepsy-250m-eu-sub-q8
python bench/run_on_phone.py --mode quick --passes 2 --each --models ./models owsm-v4-base-102m nemotron-3.5-asr-0.6b cohere-transcribe-2.0-nano audar-asr-v1-flash fun-asr-mlt-nano-2512
python bench/run_on_phone.py --mode quick --passes 2 --each --models ./models phonon-2.5 phonon-2 moonshine-tiny-en-v2 vosk-small-en-us-0.15 omnilingual-ctc-300m-v2-int8 qwen3-asr-0.6b cohere-transcribe-arabic-07-2026
# Optional. This model triggered thermal status 3 on the Samsung.
python bench/run_on_phone.py --mode quick --passes 2 --each --models ./models voxtral-mini-4b-realtime-2602
```

Use [the report tool](../../bench/README.md#contribute-phone-results) on just those files. Keep the raw reports private. The aggregates omit serial numbers, raw error strings, device build identifiers and transcripts. Separate hardware, OS versions, suite revisions and languages into different reports. See [the speech engine guide](2026-12-26-speech-engines.md) for candidates that need their own streaming evaluation.
