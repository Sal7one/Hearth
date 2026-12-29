# Hearth Bench

Compare speech and translation engines on your Android phone. Bench is a separate app
(`com.sal7one.hearth.bench`). Your Hearth installation and settings stay unchanged.

[Download Bench 2.2 for ARM64](https://github.com/Sal7one/Hearth/releases/download/bench-v2.2/hearth-bench-2.2-arm64-v8a.apk) ·
[Checksums and notes](https://github.com/Sal7one/Hearth/releases/tag/bench-v2.2)

## On a Samsung phone

[December 29 results](../docs/benchmarks/2026-12-29-android-speech/README.md)
cover 100 English clips and shorter Spanish, Arabic, Mandarin and Russian
tests. The three **tstt** options are available in current ARM64 source builds.
Use the same model file when comparing thread counts.

Phonon 2.5 processed 55.96 seconds of recorded English in **5.05 seconds**
with a **16.4% word error rate**. Cohere Transcribe 2 Nano Q4 took **8.74 seconds**
with **13.6%**. That’s four fewer word errors for about 3.7 seconds of extra
processing across seven clips on a Samsung SM-S908E.

<table>
  <tr><th>Home</th><th>Models</th><th>Results</th></tr>
  <tr>
    <td><a href="../docs/screenshots/bench/home.png"><img src="../docs/screenshots/bench/home.png" width="220" alt="Hearth Bench showing a measured speedup and the Quick, CPU and Full modes" /></a></td>
    <td><a href="../docs/screenshots/bench/models.png"><img src="../docs/screenshots/bench/models.png" width="220" alt="Speech model picker showing download sizes and installed models" /></a></td>
    <td><a href="../docs/screenshots/bench/results.png"><img src="../docs/screenshots/bench/results.png" width="220" alt="Processing times and word error rates measured on the Samsung phone" /></a></td>
  </tr>
</table>

[See the chart and method](../docs/benchmarks/2026-12-26-samsung-speech.md) ·
[Download all settings as CSV](../docs/benchmarks/2026-12-26-samsung-speech.csv) ·
[Screenshot details](../docs/screenshots/README.md#hearth-bench-21)

[Compare the new Android engines](../docs/benchmarks/2026-12-28-hex/data/production-android.md)
on the same seven clips. The native runner measures how utterance length changes
Parakeet's final text and how a shorter encoder window affects Whisper Small.

The [Android-first comparison plan](../docs/benchmarks/speech-engine-comparison-plan.md)
describes how to test other runtimes on the same phone and measure live subtitle delay.

## A first run

1. In **Models**, choose **Cohere Transcribe 2 Nano Q4** (335 MB). For a small first test, filter by **tstt** and select **Conformer Small Q8** (14 MB). Check the selection count before starting. Filters preserve earlier selections. Bench verifies every package before use. Leave extra space for expanded files. Once installed, local tests work offline.
2. In **Home**, choose **Quick** and start. Keep the phone unlocked with Bench visible. Bench waits between settings while the phone cools. On Android 10 and later, it checks every five seconds during a run and stops at severe thermal status or higher. Completed models stay saved. Leaving the app makes Bench repeat the interrupted measurement.
3. In **Results**, compare time and text quality together. Bench keeps the latest complete test for each model. Stopping mid-model preserves its previous result. Older reports still load, even when their date and mode are unknown.

| Mode | What runs |
| --- | --- |
| Quick | Standard and one CPU alternative when available. tstt, Parakeet, TinyASR and ONNX engines compare four threads with two. Vosk has one configuration. |
| CPU | All CPU builds and thread counts in the Bench plan for the engine. |
| Full | The CPU sweep plus experimental Vulkan or OpenCL where available. Driver failures can interrupt a test. |

### Check what Hearth actually runs

The separate Bench APK [opens each speech library explicitly](src/main/cpp/bench_jni.cpp).
Its `_i8mm_repack` experiment and Quick comparisons skip Hearth’s automatic
CPU selection. To check that selection, run **Hearth’s built-in local benchmark**
on CPU with Cohere Nano Q8 (GGUF) or Nemotron 3.5 Q8. Look for
`ARM I8MM packed Q8` under [Runtime evidence](../app/src/main/java/com/sal7one/transiber/benchmark/BenchmarkResultsTable.kt).
`ARMv8.2 dot product` indicates a fallback. See the
[Android and Quest production checks](../docs/benchmarks/2026-12-29-production-i8mm/README.md)
for the paired test with automatic selection enabled and disabled.

## Engine coverage

Bench lists **25 speech entries across 17 Android speech paths** and **5 translation
entries**. Different file formats, precisions and engines have separate results.
The 17 paths include two Cohere backends and one shared tstt backend.
[Choosing speech engines](../docs/benchmarks/2026-12-26-speech-engines.md) covers
language fit and streaming candidates.

| Runtime | Models in Bench | What varies |
| --- | --- | --- |
| tstt (experimental) | Conformer Small Q8, Parakeet 110M Q8, Cohere Transcribe 2 Nano Q8 | CPU threads on ARM64. Each uses its own `.tstt` file. |
| Parakeet | TDT-CTC 110M Q8, Unified English 0.6B Q8 | CPU thread counts using the same English recognizer as Hearth. |
| transcribe.cpp | Cohere Transcribe 2 Nano Q4 and Q8, Cohere Transcribe Arabic, Fun-ASR MLT Nano, Voxtral Mini Realtime | Compare CPU builds, thread counts and optional Vulkan. The two Nano downloads share a backend and save separate results. |
| NeMo GGML | Nemotron 3.5 ASR 0.6B | CPU builds. The engine controls threads. |
| Dedicated native backends | TranscribePsy 250M, Audar V1 Flash, OWSM v4 Base | CPU builds and threads. TranscribePsy also has GPU paths. |
| Sherpa / ONNX Runtime | Phonon 2, Phonon 2.5, Moonshine Tiny EN, Qwen3-ASR 0.6B, Omnilingual CTC 300M v2 | Threads. The runtime selects CPU kernels internally. |
| Vosk | Small US English 0.15 | One CPU result through Hearth’s batch recognizer. |
| TinyASR | INT4 English / Spanish / Italian / Portuguese and English / Russian / Ukrainian | CPU threads with the publisher’s Silero VAD and the streaming decoder. Both use English for this suite. |
| whisper.cpp | Tiny Q5_1, Small Q5_1, Large v3 Turbo Q5_0 | CPU builds, thread counts and optional Vulkan. |

Pick speech IDs explicitly to run only recognition. All speech tests here use
English, including the bilingual Arabic model. The
[sample license](../app/src/main/assets/benchmark/LICENSE.txt) credits
Conneau et al. and describes the selection and audio conversion.

### Compare tstt with GGUF

In **Models → tstt**, select Parakeet 110M or Cohere Nano Q8. Switch the
filter to **Speech** and select the corresponding entry without the tstt prefix.
Use **Quick** to compare both on the same seven English recordings.
In **Results**, compare the four-thread standard times, word error rates
and peak memory. A difference between these files can come from the model
conversion, the runtime, or both. The speedup shown on each card compares
settings for that one export only.

| tstt entry | USB model ID | Original file | Download |
| --- | --- | --- | ---: |
| Conformer Small Q8 | `tstt-conformer-small` | `tiny.q8.tstt` | 14 MB |
| Parakeet 110M Q8 | `tstt-parakeet-110m` | `accurate.q8.tstt` | 117 MB |
| Cohere Transcribe 2 Nano Q8 | `tstt-cohere-nano-q8` | `cohere_nano.q8.tstt` | 446 MB |

For offline use, keep each [tstt v0.5.0 file](https://github.com/spelabs-ai/tstt/releases/tag/v0.5.0)
intact. The [tstt catalog](../common-jni/src/main/java/com/sal7one/common_jni/speech/TsttCatalog.kt)
lists expected sizes and SHA-256 hashes. The [GGUF files](../docs/models/gguf-speech.md#verified-files)
are separate downloads.

## Read the results

Tap a result to see individual settings, including failures. Expand a setting to inspect
peak memory, the range across passes and any text differences from the standard build.
The **Results** share button offers a short summary or a full JSON report. Save the full
report before rerunning a model if you want to keep a copy of its previous measurements.

New JSON reports include the engine implementation and SHA-256 for each model
file. The offline tools accept older reports that lack both fields. Keep the
same implementation and file hashes across every pass of a model. Mixing
identified and older passes for a single model invalidates the comparison.

The home screen highlights the fastest repeatable comparison with stable output and
no increase in word error rate for speech, or identical text for translation. It shows
no speedup until at least two passes and a faster qualifying result are available.
Hearth Bench does not change the settings used by Hearth.

- **Speed-up** compares the same model to its reference configuration on this phone. A 1.25× result means 20% less processing time. Model loading and warm-up are excluded. Each test runs in a fresh process. The default two passes reverse the order on the second pass.
- **Same text** counts exact matches with the reference build. Even punctuation can change this count. For speech, **word error rate** compares against the published transcripts. Lower is better. Translation text matches alone cannot establish quality.
- The sample is small, with seven English clips and four English-to-Arabic sentences from Hearth’s benchmark suite (FLEURS, CC BY 4.0). Repeat close results on a cool phone. Emulator timings and failed configurations cannot establish a speed gain.

## Run over USB

Use Python 3.11+, Git, `ANDROID_HOME`, Android platform tools, NDK 27.0.12077973, CMake and Ninja.
The build applies [the prompt cache experiment](src/main/cpp/prompt-cache.patch) to a copy
of the translation wrapper and its tests under `build/bench/translation`. Production libraries
continue to use the pinned source in `common-jni`.
Enable USB debugging and authorize the computer on the phone. From the repository root, build
and launch a small test with automatic download of the selected model.

```sh
python bench/build_libraries.py
./gradlew -PhearthBench=true -PhearthAbis=arm64-v8a :bench:assembleRelease
python bench/run_on_phone.py --mode quick cohere-transcribe-2.0-nano
```

For a direct comparison on the same clips, run each entry separately.
Compare the processing time and word error rate across models. The speed-up
column compares settings within the same model.

```sh
python bench/run_on_phone.py --mode quick --each tstt-parakeet-110m parakeet-tdt-ctc-110m
python bench/run_on_phone.py --mode quick --each tstt-cohere-nano-q8 cohere-transcribe-2.0-nano-q8
python bench/run_on_phone.py --mode quick --each parakeet-tdt-ctc-110m parakeet-unified-en-0.6b cohere-transcribe-2.0-nano cohere-transcribe-2.0-nano-q8 whisper-small-q5_1
```

For an offline run, supply a model file or folder with `--models`. Repeat the flag for more paths.
The runner copies only requested files from the installed Bench catalog. Keep the original filenames.

```sh
python bench/run_on_phone.py --mode quick --models C:/models/tiny.q8.tstt tstt-conformer-small
python bench/run_on_phone.py --mode quick --models C:/models --each cohere-transcribe-2.0-nano nemotron-3.5-asr-0.6b phonon-2.5
python bench/run_on_phone.py --mode cpu --models C:/models/ggml-tiny-q5_1.bin whisper-tiny-q5_1
```

For Phonon, Qwen3, Moonshine and Omnilingual, supply the publisher `.tar.bz2` from
[SpeechDownloads.kt](../app/src/main/java/com/sal7one/transiber/models/SpeechDownloads.kt).
For Vosk supply the pinned ZIP. Keep archives intact. Bench stages them through
the same bounded installers as the app. Audar needs both GGUF files.
For TinyASR, supply the original `en-es-it-pt.tzf.gz` or `en-ru-uk.tzf.gz`
alongside `silero_vad.onnx.gz` from the [TinyASR catalog](../docs/models/tinyasr.json).
Leave both files compressed.

To test archive installation on the host without a phone, set
`HEARTH_BENCH_ARCHIVES` to the directory of original ZIP and TAR files. Then run
`./gradlew -PhearthBench=true -PhearthAbis=arm64-v8a :bench:testReleaseUnitTest --rerun-tasks`.
The optional package test checks all recognized archives in that directory and reopens
the installed files for a second integrity check. The test skips when the variable is unset.

- `--each` accepts explicit model IDs. It saves each successful result before starting the next and returns a nonzero exit code if any model failed. Pressing Stop, losing the device or exceeding the cooling timeout ends the queue.
- The CLI retains `--mode full` and `--passes 2` as defaults. Choose `quick`, `cpu` or `full` and one to five passes. Use `--serial SERIAL` with multiple devices.
- Omitting IDs selects `all`. Without `--models` this can download many gigabytes. With `--models`, Bench uses available models only.
- Each successful command saves newly measured models in `build/bench/results/`. Use `python bench/run_on_phone.py --show path/to/results.json` to read a saved report without a phone.
- `--uninstall` removes Bench and all its on-device models and reports after saving the run.

## Contribute phone results

Keep private JSON exports outside Git. They can contain transcripts, build identifiers
and error messages. Use the offline report generator with one comparison per model
from one physical phone and the same suite revision.

```sh
python bench/speech_report.py first.json second.json --csv settings.csv --markdown summary.md
python bench/speech_chart.py settings.csv chart.svg --device "Phone model"
python -B -m unittest discover -s bench -p "test_*.py"
```

The chart expects two passes on the seven English clips. It shows the recommended
setting or the standard build when a comparison is unavailable. Review the
generated metrics, then include phone model, chipset, Android version,
Bench revision, language, test mode and failures with your contribution. The CSV
contains per-setting aggregates, pass totals, peak resident memory, thermal status
and fixed error categories. Leave weights, audio, transcripts, keys and serial
numbers out of the contribution.
