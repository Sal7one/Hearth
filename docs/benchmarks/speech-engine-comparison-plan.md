# Android-first speech engine comparison plan

**In progress · 29 December 2026 · Hearth baseline [59e6b2f4](https://github.com/Sal7one/Hearth/commit/59e6b2f4)**

[First Samsung results](2026-12-29-android-speech/README.md) and
[replay tools](../../scripts/speech/alternatives/README.md) cover five languages.
The native event test ends before translation and rendering. The sustained
and visible-caption checks below still apply before changing Easy setup.

Start on the Galaxy S22 Ultra. Can a different implementation of Cohere Nano or
Nemotron put accurate subtitles on screen sooner without overheating the phone?
Every portable engine gets an Android build check, even if its publisher ships
only desktop binaries. A result applies to the tested device and language.

## 1. Get the first Samsung comparison working

- [ ] Reproduce Hearth's [seven English clips](2026-12-28-hex/data/production-android.md)
  with the [ARM64 runner](../../scripts/speech/hex-compare/android/README.md).
  Record the exact APK, library and model hashes. Keep the 4 s and 12 s
  windows separate. On the earlier test Parakeet 110M made 24 and 13 word
  errors respectively, so changing the window can change the result.
- [x] Pin [speech.cpp](https://github.com/nyosegawa/speech.cpp) and its ggml
  revision. Try building only the [C library](https://github.com/nyosegawa/speech.cpp/blob/main/docs/c-api.md)
  with the Android NDK for ARM64 CPU. Load it in a separate test process.
  Decode one WAV with Cohere Transcribe 2 Nano Q8, reset and repeat. Then
  exercise Nemotron 3.5 ASR 0.6B streaming. Record any build, model format
  or runtime blocker with a minimal reproduction. [Both models ran on ARM64](../../scripts/speech/alternatives/speechcpp/README.md).
- [x] Run [Marmalade's phone benchmark](https://github.com/maxwhipw/marmalade-stt-android/tree/main/tools/speed-bench)
  on the same WAV and reference files. Start with Cohere Nano through ONNX,
  then Parakeet 110M and Nemotron. This gives us an Android comparison even
  if speech.cpp needs porting work.
- [ ] Publish the first paired report with transcripts, timing, peak memory,
  temperatures, failures and reproduction commands. Keep the installed Hearth
  app and its settings intact. Use public recordings or consented test audio.

## 2. Let Hearth Bench compare implementations

Reuse [Hearth Bench](../../bench/README.md), its separate Android package,
process isolation, thermal stop and [existing scorer](../../scripts/speech/hex-compare/score.py).

- [ ] Separate the model ID from the implementation ID in
  [Plan.kt](../../bench/src/main/kotlin/com/sal7one/hearth/bench/Plan.kt) and
  [Runner.kt](../../bench/src/main/kotlin/com/sal7one/hearth/bench/Runner.kt).
  Preserve old reports. Save each run with source revision, actual backend,
  model hashes, language, thread count, window and device information.
- [ ] Wrap portable candidates behind the [speech backend ABI](../../common-jni/src/main/cpp/speech/backend_abi.h).
  Keep experimental libraries in Bench. Import other apps' results separately.
  Verify CPU execution first, then try supported instruction sets and Vulkan.
  Record any CPU fallback explicitly. Never score a fallback as a GPU run.
- [ ] Add a real-time replay mode. Feed audio at recording speed, timestamp
  first text, final text and subtitle display separately, and record late or
  dropped audio. Mark unavailable measurements as missing. A file decoder
  cannot establish on-screen latency.

## 3. Expand the comparisons

| Priority | Hardware | Candidates and purpose |
| --- | --- | --- |
| First | Samsung S22 Ultra | Hearth, speech.cpp and Marmalade. Compare Cohere Nano and Nemotron, then the English Parakeet baseline. |
| First | Ryzen 7800X3D and RTX 5070 | [OpenWhisper](https://github.com/Knuckles92/OpenWhisper/blob/main/services/local_asr/models.json) for matching weights. [DivineVoice](https://github.com/layer07/DivineVoice/blob/main/src/race.rs) for independent Windows timings. Run speech.cpp on CPU and Vulkan too. |
| Next | Samsung and Windows | Try [CrispASR](https://github.com/CrispStrobe/CrispASR) for Phonon 2 and Cohere. Compare [official Phonon 2.5](https://github.com/fermionresearch/phonon) with Hearth on Windows. Check ARM64 portability separately. |
| Next | Samsung and desktop CPU | Try [tstt](https://github.com/spelabs-ai/tstt) for Parakeet 110M TDT and Cohere Nano, then [parakeet.cpp](https://github.com/mudler/parakeet.cpp). Label WSL results separately. Test Android builds before claiming mobile support. |
| Device required | Apple silicon | Compare Hearth CPU, speech.cpp Metal and [MacParakeet Core ML](https://github.com/moona3k/macparakeet/tree/main/benchmarks/asr) on the same Mac. Record Intel availability separately. |
| Device required | Quest 3 | Replay while rendering subtitles. Compare on-headset recognition with PC-assisted recognition, including network time. Track frame drops, battery, heat and caption delay over 20 minutes. |

## 4. Make the results comparable

**Same weights.** Match file hashes, decoder head, language hint, audio,
silence detection, text cleanup and window. The Hearth and OpenWhisper
catalogs match for Parakeet 110M, Unified English, Cohere Nano Q8 and
Nemotron 3.5 Q8. Recheck the actual files, especially Nemotron, since the
[old Hex run](2026-12-28-hex/README.md) used another export.

**Different exports or settings.** Report the full configuration as a
separate comparison. For example, ONNX INT8 and GGUF Q8 may produce
different text. Keep app defaults in a separate table from matched settings.

| Test | Proposed protocol |
| --- | --- |
| Accuracy | Use the seven clips for smoke tests. Reserve at least 100 unseen FLEURS clips per supported language for decisions. Score English, Spanish, Arabic and Russian by word error rate and Mandarin by character error rate. Publish normalization rules and score languages separately. |
| Difficult audio | Include names, noise, silence, interruptions and overlapping speakers. Count invented words during silence. Score speaker assignment separately on labeled conversations. |
| Compute | Use identical mono 16 kHz PCM16. Measure cold load separately. Exclude one warm-up, alternate runner order for six paired passes and report median time and spread. Start at four CPU threads where configurable, then sweep supported settings. |
| Live captions | Report median and 95th-percentile delay from speech onset to first visible text and from speech end to final text. Count corrections, duplicate finals and missing lines. Time English-to-Spanish display separately using the same translator. |
| Sustained use | Run finalists for 20 minutes from comparable temperatures. Record peak resident memory, thermal status, battery change and first versus last five minutes. Stop at severe thermal status and retain incomplete runs. |

## 5. Decide what ships

Proposed thresholds for a faster **Easy setup** recommendation on a tested
device and language:

- [ ] At least 10% lower 95th-percentile final caption delay on two separate
  cool starts, with no increase in held-out word or character error rate.
  Report accuracy wins separately if they cost extra time. Keep the existing
  recommendation when results are inconclusive.
- [ ] No crashes, dropped audio, duplicate finals or severe thermal stops.
  Check cancellation, reset, corrupt files, offline use and CPU fallback.
  Review memory and battery tradeoffs before changing a preset.
- [ ] Verify licenses for code and weights, pinned downloads, native packaging
  and platform tests. Preserve manual selections and FOSS offline imports.
  Require device evidence before changing a Quest preset.
- [ ] Publish per-clip JSONL, summary CSV, commands, source pins and a short
  results page under a dated directory in [benchmarks](./). Include losses
  and unsupported combinations. Keep private audio and model weights out of Git.
