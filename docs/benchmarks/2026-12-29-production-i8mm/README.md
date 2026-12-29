# What the Q8 speedup means in Hearth

Samsung Galaxy S22 Ultra (SM-S908E) · 29 December 2026 · Android 0.34.0 and Quest 0.7.0 shared speech code

**The app loader selected packed I8MM for both official models.** On this
phone, replay through Hearth's Kotlin and native code took 28% less time
for Cohere Nano and 27% less time for Nemotron. One Nemotron word got worse.
The [earlier 2.11× and 2.20× figures](../2026-12-29-android-speech/README.md#same-weights-faster-cpu-code)
compare two builds of speech.cpp. Hearth already had a faster dot-product
baseline, uses its own model exports and has additional work per audio frame.
For example, speech.cpp's Cohere went from 7.14 to 3.38 seconds. Hearth's
native test went from 5.25 to 3.44 seconds on the same set of recordings.

## What an app session does

The isolated Android test APK opens the same verified model package with
`SpeechRuntime.open` and checks the actual CPU path. Control disables packing
inside the test only. The automatic session must report **ARM I8MM packed Q8**.
It checks silent audio, reset, final transcript positions and close. Both
configurations decode the same 55.96 seconds of English audio in 20 ms frames.
The table includes Kotlin calls through `accept` and `finish`. Model opening
is timed separately. Times are in seconds, listed as previous CPU → automatic.

| App engine and raw records | Replay | Throughput ratio | Open | Peak process MiB | Word errors / 140 |
|---|---:|---:|---:|---:|---:|
| [Cohere Transcribe 2 Nano Q8](data/jni-cohere.jsonl) | 9.93 → 7.17 | 1.38× | 0.73 → 1.03 | 705 → 707 | 14 → 14 |
| [Nemotron 3.5 ASR 0.6B Q8](data/jni-nemo.jsonl) | 28.61 → 21.00 | 1.36× | 0.96 → 1.76 | 1,042 → 1,046 | 25 → 26 |

Cohere returned identical text on all 14 paired decodes. On both passes of
`fleurs-en-1897`, Nemotron changed “the Sahel” to “the Sahil”. Its word error
rate rose from 17.86% to 18.57%. The table reports the observed time ratio.
The scorer withholds a speedup label when there are more errors. A single
proper name in seven recordings gives little evidence about general accuracy.

## CPU library comparison

This second test replays 100 ms chunks directly through Hearth's C++ speech
session, using the Android libraries and four requested threads. It checks
the selected implementation, records the binary hashes and excludes the
first warm-up clip. The four-second rows use the normal Android window.
The 12-second rows keep more context and match the window of the app session
test above. Both use a 600 ms silence threshold. Quest normally uses 480 ms.

| Model and language | Window | Previous CPU | Packed Q8 | Time ratio | Errors before → after |
|---|---:|---:|---:|---:|---:|
| [Cohere English](data/nano-en-4000.jsonl) | 4 s | 7.18 s | 4.29 s | 1.67× | 19 → 19 |
| [Nemotron English](data/nemo-en-4000.jsonl) | 4 s | 21.97 s | 13.72 s | 1.60× | 31 → 32 |
| [Cohere English](data/nano-en-12000.jsonl) | 12 s | 5.25 s | 3.44 s | 1.52× | 14 → 14 |
| [Cohere Spanish](data/nano-es-12000.jsonl) | 12 s | 5.35 s | 3.48 s | 1.54× | 3 → 3 |
| [Cohere Arabic](data/nano-ar-12000.jsonl) | 12 s | 6.19 s | 3.80 s | 1.63× | 11 → 11 |
| [Cohere Mandarin](data/nano-zh-12000.jsonl) | 12 s | 5.64 s | 3.41 s | 1.66× | 12 → 12 |
| [Nemotron English](data/nemo-en-12000.jsonl) | 12 s | 19.11 s | 11.55 s | 1.66× | 25 → 26 |

Errors count words except in Mandarin, where they count characters.
The eight-clip pilots are separate from the seven English clips. Compare
within a row. The phone warmed up across the runs. The runner waits at
Android thermal status 2 and rejects severe overheating. The final Samsung
instrumentation run ended at level 2 with a battery temperature of 38.1 °C.

Packing puts more work into model opening. Nemotron now allocates its
encoder there so it can fall back if initialization fails. Including open
and [the first clip](data/first-clip.tsv), the 12-second native run averaged
1.11 → 0.93 seconds for Cohere and 4.31 → 3.01 for Nemotron. These are two
process starts with different first clips and a potentially warm file cache.
Peak RSS includes file-backed pages and does not isolate private allocations.

## Reproduce and check

[Run the device tests](../../../scripts/speech/i8mm/README.md) or rescore
the checked-in observations from the repository root. No phone is needed
for rescoring. Each pair uses the same weights, reverses clip and engine
order for pass two, and sums per-clip median wall times. Error counts use
pass one and were stable on pass two. The JSON lines include the model
digest, settings, texts and per-clip timings. See the
[recording sources, references and hashes](../2026-12-29-android-speech/data/README.md).

```sh
refs=docs/benchmarks/2026-12-29-android-speech/data
data=docs/benchmarks/2026-12-29-production-i8mm/data
python scripts/speech/alternatives/score.py "$refs/bench-en.tsv" "$data/jni-cohere.jsonl" --baseline cohere-control --runs 2
python scripts/speech/alternatives/score.py "$refs/bench-en.tsv" "$data/jni-nemo.jsonl" --baseline nemo-control --runs 2
python scripts/speech/alternatives/score.py "$refs/pilot-es.tsv" "$data/nano-es-12000.jsonl" --baseline control-nano-t4-w12000 --runs 2
```

This is a single phone, a debug instrumentation APK and prerecorded audio.
The tests do not cover headset speed, microphone-to-subtitle delay,
translation, battery life or sustained sessions. The two Quest APKs use
the same optimized ARM64 libraries. A headset run is still needed.
