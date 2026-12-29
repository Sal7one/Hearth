# Samsung speech engine comparison · 29 December 2026

**For English, try Parakeet 110M Q8 under tstt for speed.** Keep the existing
Parakeet for slightly lower error on this sample. For Spanish, Mandarin
and Arabic, the new Cohere Nano ran fastest in the small pilot. The bigger
English test did not cover these three languages.

These are experimental choices in ARM64 Android source builds. In advanced
speech settings select **tstt (experimental)** and a model. Play can
download a verified file. In FOSS import the original
[.tstt file](../../../scripts/speech/alternatives/tstt/README.md#models).
These models return text after a phrase. The Easy setup recommendations,
desktop and Quest runtimes are unchanged.

## Same weights, faster CPU code

The [speech.cpp port](../../../scripts/speech/alternatives/speechcpp/README.md)
repacked Q8 encoder weights at load time to use the phone's ARM integer
matrix instructions (I8MM). Each pair used exactly the same model file,
four threads and seven English clips totaling 55.96 seconds. The order
reversed on pass two. The optimized version finished sooner on both
passes for both models. These ratios compare two standalone speech.cpp builds.
Hearth adapted the packing technique to its own model files and CPU libraries.
See the [production checks for Android and Quest](../2026-12-29-production-i8mm/README.md)
for the comparison against Hearth’s existing CPU path.

| Model | Stock decode | I8MM decode | Speed ratio | Word edits per pass | Stock → I8MM load |
| --- | ---: | ---: | ---: | ---: | ---: |
| [Cohere Nano Q8](data/i8nano.jsonl) | 7.14 s | 3.38 s | 2.11× | 11 → 11 | 341 → 476 ms |
| [Nemotron 3.5 Q8](data/i8nemo.jsonl) | 23.08 s | 10.51 s | 2.20× | 22 → 22 | 386 → 697 ms |

All 14 paired Cohere transcripts matched exactly. On both Nemotron passes,
`fleurs-en-1738` differed in a sentence break and capitalization. The
normalized words were identical. Peak memory moved by less than 1 MiB.
The stock Nemotron runs ended at Android thermal level 2. The runner
waited for cooling before starting the next test. These short runs cover
one CPU and do not establish sustained gains. [Runtime logs](speechcpp-runtime.txt)
confirm 312 packed Cohere tensors and 288 for Nemotron.

### What to test next

- **TranscribePsy 250M.** [Earlier Samsung results](../2026-12-26-samsung-speech.md)
  measured 6.04 s with dot product and 2.81 s with experimental I8MM repacking
  in Bench. Repeat the comparison through Hearth’s loader before recommending it.
- **Cohere Nano Q4.** Android’s Balanced translation preset uses Q4. The Q8
  optimization skips it. Test Q4 separately with the same checkpoint on both
  sides and report word errors, load time, decode time and peak memory.

## 100 unseen English clips

The phone processed 838.50 seconds of US English, with 2,116 reference words.
Two passes gave identical text for every model, including in reverse order.
Decode is the sum of per-clip median warm times. Peak memory covers the
whole native process.

| Android configuration | Decode | Word errors | Word error rate | Peak memory |
| --- | ---: | ---: | ---: | ---: |
| Existing Parakeet 110M Q8 | 56.04 s | 154 | 7.28% | 299.5 MiB |
| tstt Parakeet 110M Q8 | 9.15 s | 158 | 7.47% | 128.2 MiB |
| tstt Conformer Small Q8 | 4.76 s | 261 | 12.33% | 27.9 MiB |

The new Parakeet decoded **6.12× as fast** on this phone, at a cost of
four additional word edits. The Q8 exports have different hashes, so this
compares the complete setups. Conformer is the smallest option at 13.94 MB.
Its higher error rate matters for captions.

## When the text arrives

A separate [paced replay](../../../scripts/speech/alternatives/paced/README.md)
sent 20 ms frames on a clock, repeated the first clip for warm-up and
appended 800 ms of silence per clip. Both engines produced eight nonempty
final events over seven recordings. The longest clip crossed a 12-second window.

| Parakeet 110M | Median lag of the last final per clip | Frames submitted ≥20 ms late | Worst frame delay |
| --- | ---: | ---: | ---: |
| [Existing](pace-standard.jsonl) | 501 ms | 119 | 780 ms |
| [tstt](pace-tstt.jsonl) | 97 ms | 30 | 122 ms |

Lag starts at the audio boundary reported by the native engine. This boundary
can include the pause that closes a phrase. Late frames were delivered in
order. One run per configuration, existing first, battery 37.6 to 36.4 °C.
The JSONL keeps the warm-up at index 1. Exclude it when scoring.
The timer stops before translation or rendering. We still need microphone
and on-screen tests before changing a live preset.

## Other languages

Each row covers one pass of eight public recordings. Counts are total word
edits, except Mandarin, which uses character edits. The time is warm decode
for the whole set. One or two errors can change the ranking.

| Language | Current Cohere Q8 | tstt Cohere Q8 | speech.cpp Cohere Q8 | Other trials |
| --- | --- | --- | --- | --- |
| Spanish · 124 words | 6.78 s / 3 | **2.30 s / 3** | 8.10 s / 2 | Canary 180M Flash 4.57 s / 3 |
| Mandarin · 167 characters | 5.67 s / 12 | **2.05 s / 12** | 7.08 s / 12 | CrispASR X-ASR 9.94 s / 8 |
| Arabic · 92 words | 6.29 s / 11 | **2.27 s / 11** | 7.24 s / 13 | — |
| Russian · 85 words | Unsupported | Unsupported | Unsupported | GigaAM v3 CTC 6.27 s / 4, RNN-T 9.51 s / 3 |

The Russian comparison covers two new benchmark ports. The unsupported
cells refer only to these Cohere configurations. The new Cohere loader
spent about 0.57 s on initialization in these trials, including model
verification. Reuse a loaded model across phrases.

## Seven-clip English comparison

The original 55.96 s Hearth set has 140 words. Each pair below ran six
times in alternating order. Every transcript was stable across all six passes.

| Configuration | Existing | tstt |
| --- | --- | --- |
| Parakeet 110M Q8 | 3.67 s / 13 edits | 0.60 s / 14 edits |
| Cohere Nano Q8 | 6.90 s / 14 edits | 2.28 s / 15 edits |

The [15-way pilot](data/summary.csv) also includes the other Android ports.
Direct whole-clip tstt Cohere Q4 made the fewest edits in that pilot
(10 in 2.09 s). It used a different input path and remains outside the app.
CrispASR Phonon 2 made 12 edits in 14.02 s. For Nemotron 3.5,
speech.cpp took 21.55 s with 22 edits and the existing path took 19.73 s
with 25. Different chunking, windows, weights and decoder settings can
change both timing and text.

## Marmalade on the same phone

The [isolated Marmalade service](../../../scripts/speech/alternatives/marmalade/README.md)
replayed the same seven clips twice. It uses ONNX Runtime and splits audio
before starting the decode timer. The exports and preprocessing differ
from the Hearth tests. This makes an engine-only speed ratio misleading.

| Marmalade configuration | Warm decode | Word edits on each pass | Peak process memory |
| --- | ---: | ---: | ---: |
| Parakeet 110M INT8 | 1.17 s | 16 | 672 MiB |
| Cohere Nano mixed precision | 13.14 s | 13 | 1,028 MiB |
| Nemotron 3.5 INT8, 1,120 ms | 40.29 s | 22 | 1,818 MiB |

[Per-clip data](marmalade.jsonl) uses the [same references](data/bench-en.tsv).
Re-score from the repository root with

```sh
r=docs/benchmarks/2026-12-29-android-speech
python -B scripts/speech/alternatives/score.py "$r/data/bench-en.tsv" "$r/marmalade.jsonl" --runs 2 --baseline marmalade-cohere-transcribe-2-nano-onnx-t4
```

## Integration checks

- All three opt-in models passed [Android instrumentation](../../../common-jni/src/androidTest/java/com/sal7one/common_jni/speech/TsttSpeechDeviceTest.kt)
  through the production Kotlin and JNI session. This checks a public
  English clip, silence, pause, finish, reset, close and corrupt input.
- The [GigaAM and Canary adapter](../../../scripts/speech/alternatives/gigaam/README.md)
  [passed a separate native test](gigacanary.txt) on this phone with Russian CTC and RNN-T
  and Spanish Canary. The timing rows above used the earlier standalone
  CLI. These models are still outside the Android catalog.
- All ten Play and FOSS QA variants passed package verification. The
  ARM64 library was present in ARM64 and universal app builds and in Bench.
  Both Quest debug variants excluded it. No headset tests were run.

## How to check the results

- [Downloadable measurements and reference manifests](data/README.md)
  include public FLEURS transcripts, clip timings, model hashes, device
  temperatures and normalization rules. See the [native library and paced runner digests](native-inputs.sha256).
- [Reproduce on an Android phone](../../../scripts/speech/alternatives/README.md)
  or check the public scores offline with
  `python -B scripts/speech/alternatives/export.py --check`.
- The Galaxy S22 Ultra (SM-S908E) used CPU inference and four requested
  threads. Some engines, including Hearth Nemotron, manage their own workers.
  The Hearth session used a 12-second window. Direct CLIs use the input
  policy described in each recipe. One warm-up per process was excluded.
  There was no microphone capture, network inference or GPU comparison.
- The pilot, Parakeet pairs, held-out English and paced test used an early
  comparator with benchmark-only registration of the same tstt library.
  Later tests used the standard registry with a model digest check.
  Early load times omit that check. The decode timer starts after loading.
- [Windows check](../../../scripts/speech/alternatives/openwhisper/README.md)
  used identical weight files in Hearth and OpenWhisper. Text matched in
  all 28 pairs. OpenWhisper finished first on both Cohere runs. Parakeet
  split the wins. A background build makes the timing exploratory.
- The [comparison plan](../speech-engine-comparison-plan.md) lists remaining
  checks, including sustained heat, battery and rendered subtitle timing.
