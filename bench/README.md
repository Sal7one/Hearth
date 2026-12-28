# Hearth Bench

Compare speech and translation engines on your Android phone. Bench is a separate app
(`com.sal7one.hearth.bench`). Your Hearth installation and settings stay unchanged.

## On a Samsung phone

Phonon 2.5 processed 55.96 seconds of recorded English in **5.05 seconds**
with a **16.4% word error rate**. Cohere Transcribe 2 Nano took **8.74 seconds**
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

## A first run

1. In **Models**, start with Cohere Transcribe 2 Nano (335 MB), or Moonshine Tiny EN (30 MB) for a small download. Bench verifies every package before use. Leave extra space for the expanded files. Once installed, local tests work offline.
2. In **Home**, choose **Quick** and start. Keep the phone unlocked with Bench visible. Bench waits between settings while the phone cools. On Android 10 and later, it checks every five seconds during a run and stops at severe thermal status or higher. Completed models stay saved. Leaving the app makes Bench repeat the interrupted measurement.
3. In **Results**, compare time and text quality together. Bench keeps the latest complete test for each model. Stopping mid-model preserves its previous result. Older reports still load, even when their date and mode are unknown.

| Mode | What runs |
| --- | --- |
| Quick | Standard and one CPU alternative when available. Parakeet, TinyASR and ONNX engines compare four threads with two. Vosk has one configuration. |
| CPU | All supported CPU builds and thread counts for the engine. |
| Full | The CPU sweep plus experimental Vulkan or OpenCL where available. Driver failures can interrupt a test. |

## Engine coverage

The 22 speech checkpoints below exercise 16 Android speech paths, counting the two
Cohere backends separately. [Choosing speech engines](../docs/benchmarks/2026-12-26-speech-engines.md)
covers language fit and streaming candidates.

| Runtime | Models in Bench | What varies |
| --- | --- | --- |
| Parakeet | TDT-CTC 110M Q8, Unified English 0.6B Q8 | CPU thread counts using the same English recognizer as Hearth. |
| transcribe.cpp | Cohere Transcribe 2 Nano Q4 and Q8, Cohere Transcribe Arabic, Fun-ASR MLT Nano, Voxtral Mini Realtime | Compare CPU builds, thread counts and optional Vulkan. The two Nano downloads share a backend and save separate results. |
| NeMo GGML | Nemotron 3.5 ASR 0.6B | CPU builds. The engine controls threads. |
| Dedicated native backends | TranscribePsy 250M, Audar V1 Flash, OWSM v4 Base | CPU builds and threads. TranscribePsy also has GPU paths. |
| Sherpa / ONNX Runtime | Phonon 2, Phonon 2.5, Moonshine Tiny EN, Qwen3-ASR 0.6B, Omnilingual CTC 300M v2 | Threads. The runtime selects CPU kernels internally. |
| Vosk | Small US English 0.15 | One CPU result through Hearth’s batch recognizer. |
| TinyASR | INT4 English / Spanish / Italian / Portuguese and English / Russian / Ukrainian | CPU threads with the publisher’s Silero VAD and the streaming decoder. Both use English for this suite. |
| whisper.cpp | Tiny Q5_1, Small Q5_1, Large v3 Turbo Q5_0 | CPU builds, thread counts and optional Vulkan. |

Bench also includes five translation checkpoints. Pick speech IDs explicitly to run
only recognition. All speech tests here use English, including the bilingual Arabic
model. The [sample license](../app/src/main/assets/benchmark/LICENSE.txt) credits
Conneau et al. and describes the selection and audio conversion.

## Read the results

Tap a result to see individual settings, including failures. Expand a setting to inspect
peak memory, the range across passes and any text differences from the standard build.
The **Results** share button offers a short summary or a full JSON report. Save the full
report before rerunning a model if you want to keep a copy of its previous measurements.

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

For a direct comparison on the same clips, run each checkpoint separately.
Compare the processing time and word error rate across models. The speed-up
column compares settings within the same model.

```sh
python bench/run_on_phone.py --mode quick --each parakeet-tdt-ctc-110m parakeet-unified-en-0.6b cohere-transcribe-2.0-nano cohere-transcribe-2.0-nano-q8 whisper-small-q5_1
```

For an offline run, supply a model file or folder with `--models`. Repeat the flag for more paths.
The runner copies only requested files from the installed Bench catalog. Keep the original filenames.

```sh
python bench/run_on_phone.py --mode quick --models C:/models --each cohere-transcribe-2.0-nano nemotron-3.5-asr-0.6b phonon-2.5
python bench/run_on_phone.py --mode cpu --models C:/models/ggml-tiny-q5_1.bin whisper-tiny-q5_1
```

For Phonon, Qwen3, Moonshine and Omnilingual, supply the publisher `.tar.bz2` from
[SpeechDownloads.kt](../app/src/main/java/com/sal7one/transiber/models/SpeechDownloads.kt).
For Vosk supply the pinned ZIP. Keep archives intact. Bench stages them through
the same bounded installers as the app. Audar needs both GGUF files.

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
