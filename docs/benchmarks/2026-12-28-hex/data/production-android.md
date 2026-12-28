# Samsung checks with Hearth's Android engines

[Main Hex comparison](../README.md) · [Run the same commands](../../../../scripts/speech/hex-compare/android/README.md#samsung-production-checks) · [FLEURS observations](production-android-fleurs.jsonl) · [JFK observations](production-android-jfk.jsonl)

These tests used Hearth's native Android libraries on a Samsung SM-S908E.
All rows below cover [the same seven English clips](fleurs.tsv), **55.96 seconds
of speech and 140 reference words**. A separate [JFK clip](jfk.tsv) checks
a familiar phrase. We score it separately.
No microphone, translation, UI or network service was involved.

## Android app runtime

The [instrumentation test](../../../../common-jni/src/androidTest/java/com/sal7one/common_jni/speech/GgufSpeechDeviceTest.kt)
also exercised the installed Android library through Kotlin and JNI on the same
phone. All three models received the 8.64-second `fleurs-en-1994` clip in
20 ms frames. We finished one pass explicitly, reset the loaded session
and let trailing silence finish the second. All six passes returned exactly
one English final and all 18 reference words after normalization.
Capitalization and punctuation varied. Both Parakeet models used the CPU.
Cohere reported ARM dot-product instructions. An additional same-length
file with the correct GGUF header and incorrect contents failed the
SHA-256 check before native inference.

The [device instructions](../../../../scripts/speech/parakeet/README.md#android-session-smoke-test)
use a separate test APK. We removed it and the temporary model copies
afterward. These functional checks are separate from the timed native runs.

## Standard and Patient

Hearth feeds 100 ms audio blocks to its native speech session and joins final
events. Silence of 600 ms at −45 dB can end an utterance early. The window
sets the longest continuous passage before Hearth asks for a final.
A longer window can preserve a word across a boundary, but people speaking
without pauses can wait longer for their subtitles. Bench keeps the 4 s
setting for cross-engine tests.

| Model | Ceiling | Pass 1 s | Pass 2 s | Mean s | Errors | WER | Peak MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Parakeet 110M | 4 s | 3.810 | 3.777 | 3.794 | 24 | 17.14% | 262.7 |
| Parakeet 110M | 12 s | 3.703 | 3.719 | 3.711 | 13 | 9.29% | 290.4 |
| Parakeet Unified | 4 s | 16.111 | 16.120 | 16.116 | 21 | 15.00% | 1093.9 |
| Parakeet Unified | 12 s | 16.051 | 16.082 | 16.067 | 14 | 10.00% | 1129.2 |
| Cohere Nano Q8 | 4 s | 6.023 | — | 6.023 | 19 | 13.57% | 533.9 |
| Cohere Nano Q8 | 12 s | 6.911 | 6.951 | 6.931 | 14 | 10.00% | 585.6 |

At 12 s, **Parakeet 110M** processed the set in 3.711 s and made
11 fewer word errors than at 4 s. The larger Parakeet made seven fewer errors,
and Cohere Nano made five fewer. All three returned the 22-word JFK passage
without a word error on both 12 s passes. Repeats gave identical final text
within each configuration.

All four Parakeet processes in this table started at thermal status 1. Both Unified
runs ended at status 2. The 4 s Cohere pass ran earlier on a cooler phone
(status 0), and its 12 s pass started at status 1. Treat the small timing
differences between presets cautiously.

## Whisper Small Q5_1

The shorter encoder window took **52.839 s** versus **113.201 s** with
the original context, a **2.14×** speedup here. Both pairs went from 15
word errors to 14. Four of seven output strings changed between settings,
and repeats within each setting produced identical strings.

| Order | Encoder | Decode seconds | Errors | Thermal status | Battery °C |
| ---: | --- | ---: | ---: | --- | --- |
| 1 | Original | 109.306 | 15 | 0 → 1 | 34.3 → 35.7 |
| 2 | Shorter | 52.798 | 14 | 1 → 1 | 35.7 → 36.2 |
| 3 | Shorter | 52.880 | 14 | 1 → 1 | 36.2 → 36.7 |
| 4 | Original | 117.096 | 15 | 1 → 1 | 36.7 → 37.5 |

Each row starts a fresh process and excludes one warm-up.
Both configurations used four CPU threads and the same ARM dot-product library,
greedy decoding and English language setting. The [encoder rule](../../../../common-jni/src/main/cpp/whisper/whisper_context_window.h)
checks the pinned model digest and duration. It applies to English CPU
recognition for 2–16 s clips. The measured files span 3.60–15.64 s.
The benchmark invokes the native library directly with this rule.
The paired comparison excludes an earlier unpaired pilot. The final rule raised
the minimum duration from 1 to 2 s after the run. The calculation is unchanged
for every clip measured here.

## Earlier Parakeet window sweep

This first production build used Hearth's registered `parakeet` backend,
with the same pinned transcribe.cpp revision as the final library.
The whole-clip Hex comparison plugin was absent from the test directory.
Keep this sweep separate from the final build's preset check above.

| Model | Ceiling | Pass 1 s | Pass 2 s | Mean s | Errors | WER | Peak MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Parakeet 110M | 4 s | 2.761 | 3.026 | 2.893 | 24 | 17.14% | 261.9 |
| Parakeet 110M | 6 s | 3.734 | 3.752 | 3.743 | 14 | 10.00% | 271.9 |
| Parakeet 110M | 8 s | 3.677 | 3.673 | 3.675 | 17 | 12.14% | 281.5 |
| Parakeet 110M | 15 s | 3.701 | 3.696 | 3.699 | 13 | 9.29% | 290.2 |
| Parakeet Unified | 4 s | 13.847 | 14.285 | 14.066 | 21 | 15.00% | 1094.9 |
| Parakeet Unified | 6 s | 16.093 | 16.085 | 16.089 | 15 | 10.71% | 1106.5 |
| Parakeet Unified | 8 s | 16.061 | 16.010 | 16.036 | 13 | 9.29% | 1115.6 |
| Parakeet Unified | 15 s | 16.052 | 16.054 | 16.053 | 14 | 10.00% | 1129.4 |

Both builds returned identical 4 s final text across all 32 measured
observations including JFK and both models. The earlier 4 s measurements ran with thermal status 0. The remaining windows ran
later, starting at status 1. Avoid ranking small timing differences across
these blocks. This sample also shows why a longer window can still have
more word errors. The exact location of a split matters.

## What was timed

- Four requested CPU threads. Each process warmed up on `fleurs-en-1994`.
  Two-pass blocks reversed the full clip order on pass two. Whisper reversed
  the order of the processes instead. The Nano 4 s check has one measured pass.
- Decode covers speech processing, final text collection and session reset.
  File reads, conversion, verification and model load are outside the timer.
  Reported time sums per-clip medians. With two passes it equals the mean of
  the two totals. RSS is the maximum process high-water mark observed on
  the seven clips. The raw files include each clip's wall time, CPU time,
  model load, memory and transcript.
- Word error rate uses [Hearth's scorer](../../../../scripts/speech/hex-compare/score.py).
  Android thermal status and battery temperature are process endpoints.
  Status 0 means none, 1 light and 2 moderate. The harness waits before
  starting another process at status 2 or higher, or at 40 °C. Battery
  temperature does not measure CPU temperature.
- A single phone and seven short English recordings cannot establish
  accuracy across speakers or languages. These times measure offline
  decoding. They do not estimate time to first subtitle.

## Device file checks

The model and recording hashes matched [the model list](hex-weights.json)
and both manifests. We checked the binaries on the device.
The two runners used Android NDK 27.0.12077973.

| File | SHA-256 |
| --- | --- |
| Final `libhearth_parakeet.so` | `4ef38c2c10deea40c1713ba5341e87fe47ad79227bf4269f9b78ebc42396c42c` |
| First `libhearth_parakeet.so` | `10a2ccc11ff6ee1bda5a074e57e709fc9542d978ac7bdbcd04dcee29160735d5` |
| `libhearth_transcribe_cpp_dotprod.so` | `f40681ee1c925fcda9da0c06fd52996be5ecc59b22c01911bf8a4e963c3b6d17` |
| `libhearth_whisper_dotprod.so` | `72c23d5c656fd5776214f66663bd8588312ede5d629fc7c77d528cd05cf9242a` |
| `hearthbench` for final preset blocks | `e6c8f615c82f8a29b250192cbdb3ac5d5b17f896024d6ecac152d644e89045b3` |
| `hearthbench` for earlier blocks | `22b4cd9893e6d53eb6d30c40674f3d7b5d2b2b7166a3d1b8be3d5d6e0b84a61c` |
