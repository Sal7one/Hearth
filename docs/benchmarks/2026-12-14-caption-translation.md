# Translation after speech recognition

Measured on an Apple M2 Pro using local CPU inference. These timings apply
to this Mac. The Android adapter ran on the host JVM. No device was involved.

## QuickMT on the Android JNI path

The same pinned English ↔ Arabic QuickMT files now use INT8 computation
on Android ARM64. The JNI replay loaded both modes in one process and
alternated their order for each sentence. Each row contains 56 calls over
14 distinct inputs after warm-up, with the same two Ruy CPU threads and
greedy decoding. All 224 calls returned complete text. The clocks cover
the native translation call on this Mac, excluding file loading and display.

| Pair | Compute | Median ms | p95 ms | Mean sentence chrF++ |
| --- | --- | ---: | ---: | ---: |
| en → ar | FP32 | 253.82 | 530.91 | 65.43 |
| en → ar | INT8 | 89.13 | 220.67 | 66.93 |
| ar → en | FP32 | 222.14 | 409.50 | 80.54 |
| ar → en | INT8 | 93.00 | 185.75 | 80.54 |

The median fell 65% and 58% respectively. Of 28 distinct outputs, 27 were
identical across both compute modes. This small test cannot establish
general accuracy or sustained phone performance. The original model files
remain installed. The [CT2 runtime](https://opennmt.net/CTranslate2/quantization.html)
converts weights at load time.

### A newer alternative

For comparison, the [Hy-MT3 1.8B Q4_K_M release](https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/tree/02969629feae5b30a9c084179517a5de188f8862)
ran on the same Mac in a separate offline llama.cpp process with four CPU
threads. The test used the publisher's translation prompt, temperature 0.7,
top-p 0.6, top-k 20, repetition penalty 1.05, seed 43 and a cap of 192
output tokens. After one warm-up per direction, all 28 requests finished
without truncation. Median request time was 994 ms for English → Arabic
and 744 ms for Arabic → English. Mean sentence chrF++ was 60.87 and 75.73.
The timings include prompt handling and a local Unix socket. The runtimes
and decoding strategies differ, so use these as a deployment comparison.
This build keeps QuickMT as the recommendation for live speech.

The [OptimaMT English → Arabic](https://huggingface.co/OptimaMT/en-ar) and
[Arabic → English](https://huggingface.co/OptimaMT/ar-en) packages optimize
an older OPUS-MT ONNX graph. Their published gains concern that graph.
They were not timed against Hearth here.

## First translated caption

The desktop replay used Cohere Transcribe 2 Nano Q4_K_M with one FLEURS
recording per language (1677). Each run opened fresh handles. The library
verified the installed model files before the run. The engines also perform
their own integrity checks when loading the models. The same JVM and OS
file cache were reused.

**After speech** starts when the recognizer emits the first final line and
ends when the translator returns its text. **From start** includes local file
processing and recognition from pipeline start. Neither metric includes
microphone capture, display or playback. Each cell gives the median of
three runs in milliseconds. The baseline delays model preparation until
the first final line. The new path starts preparation during recognition.

| Pair | Translator | After speech, baseline | After speech, early | From start, baseline | From start, early |
| --- | --- | ---: | ---: | ---: | ---: |
| en → ar | QuickMT | 2948 | 868 | 5529 | 3422 |
| en → ar | Jisr 50M INT8 | 410 | 71 | 2301 | 2063 |
| ar → en | QuickMT | 3261 | 608 | 5520 | 2906 |
| ar → en | Jisr 50M INT8 | 417 | 111 | 2717 | 2440 |

All six runs for each pair and translator returned the same transcript
and translation. This checks the effect of scheduling. A single clip per
language cannot establish general recognition quality.

## Earlier translator comparison before the QuickMT change

The warm replay uses the Android CTranslate2 session with the macOS JNI
library, greedy decoding and two CPU threads. Each direction uses six
FLEURS reference lines and eight fixed reading samples. The reverse
direction uses Arabic inputs with English references. The two models
alternate order. One warm-up pass is excluded. The four measured passes
use 56 translations per model per direction. Each call goes through
inference without the caption cache.

| Pair | Translator | Median ms | p95 ms | Mean sentence chrF++ |
| --- | --- | ---: | ---: | ---: |
| en → ar | QuickMT | 212.77 | 469.53 | 65.43 |
| en → ar | Jisr 50M INT8 | 56.69 | 110.38 | 61.27 |
| ar → en | QuickMT | 198.77 | 340.05 | 80.54 |
| ar → en | Jisr 50M INT8 | 56.19 | 132.18 | 64.2 |

chrF++ measures overlap with a single reference. Higher scores indicate
closer wording. The score is separate from speech recognition and cannot
be interpreted as percent accuracy. These 14 examples include short UI
labels, instructions and longer sentences. The new presets use QuickMT in
both directions. Jisr is still selectable for existing installations.
For example, Jisr repeated a word in the Arabic translation of “Try again”
and mistranslated the English verb for folding wings in the reverse direction.

## Reproduce offline

Use catalog-verified model directories named by model ID under
`$models`. The speech directory contains the Nano GGUF. Extract the two
Jisr runtime archives into their respective directories. Use a Mac with
the desktop native libraries built. The replay makes no downloads.

```sh
HEARTH_CAPTION_FIXTURES="$models" \
HEARTH_CAPTION_AUDIO="$PWD/app/src/main/assets/benchmark/audio" \
./gradlew --offline -PhearthDesktopOnly=true :desktopApp:desktopTest \
  --tests '*DesktopCaptionReplayTest*' --rerun --info
```

For the [warm replay](../../scripts/benchmark/run_ct2_reading_replay.py),
set `ct2_host_library` to the desktop CTranslate2 dynamic library and
`ct2_classpath` to the Android common-jni and hearth-core class JARs plus
Kotlin stdlib and coroutines.

```sh
for pair in en-ar ar-en; do
  python3 scripts/benchmark/run_ct2_reading_replay.py --pair "$pair" --passes 4 \
    --engine-library "$ct2_host_library" --classpath "$ct2_classpath" \
    --quickmt "$models/ct2-quickmt-$pair" --jisr "$models/ct2-jisr-50m-$pair-int8"
done
```

To repeat the precision comparison, run the commands above with the rebuilt
CT2 library and replace the `--jisr` argument and path with `--precision`.
The [precision harness](../../scripts/benchmark/ct2-host/QuickMtPrecisionReplay.java)
checks the same package before loading it in both compute modes.

## Live screen subtitles

The [host harness](../../scripts/benchmark/ct2-host/AndroidSubtitleReplay.java)
ran the Android reader policy, CPU Paddle JNI and CT2 adapter on the same Mac.
These initial screen readings used the earlier FP32 QuickMT runtime.
Six synthetic 1280 × 320 subtitle frames per language used three font sizes,
shadows and varying backgrounds. One warm-up pass preceded four measured
passes in shuffled order, giving 24 samples per row. Capture, scheduling,
overlay drawing and caching are excluded. Times are in milliseconds. The
combined median comes from per-frame totals.

| Source | Detector, reader and translation | OCR median | Translation median | Combined median | Combined p95 |
| --- | --- | ---: | ---: | ---: | ---: |
| English | v5 Latin at 960 + QuickMT | 112.2 | 143.4 | 256.9 | 463.8 |
| English | v6 Tiny + QuickMT | 31.7 | 114.9 | 166.9 | 348.3 |
| English | v6 Tiny + Jisr | 35.8 | 32.2 | 67.1 | 151.7 |
| Arabic | v5 Arabic at 960 + QuickMT | 97.8 | 157.4 | 258.6 | 580.8 |
| Arabic | v6 Tiny detector, v5 Arabic + QuickMT | 67.0 | 160.7 | 235.5 | 517.6 |
| Arabic | v6 Tiny detector, v5 Arabic + Jisr | 65.3 | 63.9 | 131.0 | 249.9 |

The fast detector ran at 640 on 16 of 24 English frames and 19 of 24 Arabic
frames per new configuration. Both new paths read all 24 source strings per
language exactly on this small set. The older Arabic path dropped 9:30 in all
four repetitions of one line. The new reader recovered the clock. Both
translators added an unsupported evening designation, and Jisr repeated the
time. Keep the original visible when numbers matter. Real video with moving
backgrounds, compression and small text needs separate tests.

### RC4 with QuickMT INT8

A second run used INT8 QuickMT on both paths. It repeated the same 24
measurements per language and configuration during an Android build.
Compare rows within this run. Load varied between runs.

| Source | Reader | OCR median | Translation median | Combined median | Combined p95 |
| --- | --- | ---: | ---: | ---: | ---: |
| English | Original v5 Latin at 960 | 119.4 | 97.1 | 223.2 | 333.5 |
| English | v6 Tiny | 47.8 | 85.7 | 145.9 | 431.3 |
| Arabic | Original v5 Arabic at 960 | 172.2 | 145.9 | 322.2 | 940.6 |
| Arabic | Tiny detector and v5 Arabic | 81.1 | 121.9 | 204.2 | 779.7 |

Both new readers reproduced the source text on all 24 frames per language.
Median total time fell by 35% and 37%. The slower English frames still
matter for video. The English p95 rose from 334 to 431 ms. In the Arabic
clock example the new reader recovered 9:30, but QuickMT added “p.m.”
to the English translation.

To repeat, compile the Java harness with JDK 21, the FOSS debug app classes,
the warm replay classpath and org.json. Pass the CPU Paddle JNI library,
model root, `common-jni/src/main/assets/ocr` and pass count in that order.
Place the catalog-pinned ONNX files at the model root under their installed
filenames and each CT2 model in its own model-ID directory. Put the CT2 JNI
library on the Java library path. The CPU replay used two ONNX Runtime threads.
