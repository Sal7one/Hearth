# Hearth speech benchmarks · December 2026

[View all five charts as a PDF](Hearth-speech-benchmarks.pdf) · [Measurements](measurements.csv) · [Full engine coverage](coverage.csv) · [Windows CPU replay](windows/README.md) · [Tested Hearth revision](https://github.com/Sal7one/Hearth/tree/256169939d5c7c7dd634b770d6e6616f0f0571ad)

For the interactive report, open [index.html](index.html) on GitHub, choose **Download raw file**, then open the saved HTML in a browser. The charts, filters and CSV downloads work offline.

The comparison covers all **17 Android ARM64 speech families** and **11 Windows x64 speech families** in Hearth. It includes at least one timed configuration per family except Voxtral on the phone. The Samsung stopped that test because of heat. The chart leaves Voxtral unscored.

The Android results come from December 26–29 on the Galaxy S22 Ultra (SM-S908E, Android 16). Windows combines December 28 CPU and RTX 5070 results with fresh December 31 CPU runs on the same Ryzen 7 7800X3D. Other applications were active on this machine. Compare large differences first.

The Windows timings use three warm passes except for **Whisper Large v3 Turbo**. Under heavy load its first complete CPU pass took about 316 seconds for 56 seconds of audio. We stopped the repeats and discarded the incomplete pass. Treat that point as a diagnostic. It should be measured again on an idle machine before drawing general conclusions about the model.

| Chart | What it covers |
| --- | --- |
| [01 · Android speed and accuracy](01-android-speed-accuracy.png) | 22 measured configurations, including TinyASR, two Parakeet models, Cohere Nano Q4 and packed Q8, Nemotron, Whisper Small and all three experimental tstt options. The circle area represents download size. |
| [02 · Windows CPU and GPU](02-windows-cpu-gpu.png) | CPU performance for 20 packages across all 11 families. The right panel compares four of them with RTX 5070 results. The five TinyASR packs all used English. |
| [03 · Android model costs](03-android-model-costs.png) | Download size, peak memory, processing time and word error for all 22 measured configurations. |
| [04 · Android optimizations](04-android-upgrades.png) | The 100-clip held-out test is separate from the seven-clip comparisons. Packed Q8 in the app, standalone speech.cpp, experimental TranscribePsy, the shorter Whisper window and paced final-caption delay use their own controls. |
| [05 · Five languages](05-multilingual-captions.png) | Speech error by language and first translation timing. The latter has one recorded sentence per language. |

![Android speed and word error on the Galaxy S22 Ultra](01-android-speed-accuracy.png)

![Windows speech recognition on the Ryzen 7 7800X3D and RTX 5070](02-windows-cpu-gpu.png)

## Find any engine

Open `index.html` locally, then choose **All engines**. Search for a model name or package ID. Filter by platform and measurement status. The table pairs identical package IDs, mapping the different Vosk prefixes to the same checkpoint. Each speed is relative to playback on its own device. Input chunking and decoder settings differ between devices. A missing measurement never counts as zero.

The Android list contains 102 pinned downloads and one named import-only Qwen3-ASR option. Windows offers 90 package options. Multiple quantizations, language packs and optional engines explain the difference between packages and families. Cloud provider availability appears separately because these replays measure local inference only. No cloud requests or API keys were used for transcription.

The CSV contains the display selection in `selected` and the contributing run in `source`. One row can appear in multiple charts. Supporting rows include earlier controls and language pilots. The separate coverage CSV also tracks unmeasured packages with their exact identifiers. Source paths are relative to the [benchmark directory](https://github.com/Sal7one/Hearth/tree/256169939d5c7c7dd634b770d6e6616f0f0571ad/docs/benchmarks). New local records in [windows/](windows/) are included alongside the chart generator.

## Which results are shown

The Android overview uses seven English recordings, 55.96 seconds of audio and 140 reference words. The points come from several dated runs on that same phone. Settings, pass counts and thermals differ. Read each point as a measured configuration. Hover, tap or focus to see the underlying figures.

- **December 29** · Cohere Nano Q8 and Nemotron 3.5 use Hearth’s packed ARM I8MM native session, four requested threads, 100 ms input blocks and a 12 s ceiling. The app's 20 ms Kotlin and JNI replay appears separately on chart 04. The experimental Parakeet and Cohere tstt rows each use six passes. The one-pass Conformer pilot is labeled. The 100-clip results give a better measure of its speed and accuracy.
- **December 28** · Parakeet 110M and Unified use the final production native sessions at 12 s. This is an explicit test setting. Hearth’s automatic defaults vary by model. The corresponding four-second runs remain in the CSV. Whisper Small uses its shorter English encoder window. TinyASR, Whisper Tiny, Cohere Nano Q4 and Phonon 2.5 use one warm standalone pass each.
- **December 26** · The remaining models use the two-pass Bench CPU sweep. TranscribePsy uses dot product for its main result. Chart 04 separates its faster experimental repack. Vosk produced two different error rates, both shown on the static charts. The catalog table uses pass one.
- **Windows** · Each package uses the matching local file decoder. The latest native-library digests match the saved December 28 runs. The new CPU replays include all remaining Windows speech families, two Moonshine sizes, the Whisper variants and additional English-capable TinyASR packs. See the [per-clip data](windows/results.json) and [TinyASR observations](windows/tiny-packs.jsonl).

## How to read the results

- **Speed** divides recording length by warm decoding time. For repeated passes, sum the median time per recording. Model loading, microphone capture, translation and screen rendering are separate. A 100× speed figure alone cannot predict when a subtitle will appear.
- **Word error rate** divides insertions, substitutions and deletions by the reference word count. In the seven-clip English test, one edit changes the result by 0.71 percentage points. Mandarin uses character edits. Compare models within a language and test group. The language pilot uses only one pass, and a dash indicates no observation for that pair.
- **Downloads** use decimal MB. **Peak memory** uses MiB of resident process memory, including mapped files. It is a different measure from the size of the installed model or the memory of the entire phone. TinyASR includes the compressed English language group and voice activity detector.
- **Caption timing** uses two different clocks. Chart 04 measures the last final event relative to the audio boundary reported by the speech engine, which can include silence. Chart 05 measures the first nonempty text event from the start of the recording. A translated draft may change later.

## Measurement sources

1. [Samsung sweep](https://github.com/Sal7one/Hearth/blob/256169939d5c7c7dd634b770d6e6616f0f0571ad/docs/benchmarks/2026-12-26-samsung-speech.md) and companion CSV. The cross-run selection above supersedes the original 14-model sweep for packages with newer observations.
2. [Windows and Android runs](https://github.com/Sal7one/Hearth/tree/256169939d5c7c7dd634b770d6e6616f0f0571ad/docs/benchmarks/2026-12-28-hex/data). Chart 02 uses the three production models in `production-windows.json` and additional Hearth stock runs with the benchmark plugin disabled. GPU results use Vulkan for Parakeet and Cohere, CUDA for Nemotron. All four GPU tests requested four CPU threads. Chart 03 uses the production Parakeet final-window blocks and a separate group of four standalone Hearth runs. The package sizes come from the two weight manifests.
3. [Packed Q8 comparisons](https://github.com/Sal7one/Hearth/tree/256169939d5c7c7dd634b770d6e6616f0f0571ad/docs/benchmarks/2026-12-29-production-i8mm). Chart 03 uses the automatic CPU path with 100 ms frames. Chart 04 uses the app's Kotlin and native calls with 20 ms frames. This includes extra work. The Nemotron replay changed the spelling of one name.
4. [Android speech experiments](https://github.com/Sal7one/Hearth/tree/256169939d5c7c7dd634b770d6e6616f0f0571ad/docs/benchmarks/2026-12-29-android-speech). Chart 04 uses the held-out English set and separate paced replays with the warm-up removed. The Parakeet Q8 exports have different hashes. Chart 05 uses the English pilot and the four other language pilots. Its first three rows compare Cohere Nano Q8 runtimes. The speech.cpp, Canary, CrispASR and GigaAM results cover research ports. The tstt integration is experimental.
5. [Multilingual Android overlay](https://github.com/Sal7one/Hearth/blob/256169939d5c7c7dd634b770d6e6616f0f0571ad/docs/benchmarks/2026-12-29-android-overlay/multilingual.md). Chart 05 compares the Auto session that waited for a language tag with the update that can show a translation earlier. The recognition error grid above it comes from separate recordings. Neither the pilot nor the timing test establishes general translation quality.

## Regenerate

Use a Hearth checkout containing this report, Python 3.11 or later and Node. Run `npm ci` in `quest/showcase` to install the renderer dependencies. The renderer uses local Chrome, Chromium or Edge. Set `CHROME_PATH` if necessary. From the root of Hearth run

```sh
python -B scripts/speech/alternatives/export.py --check
python -B docs/benchmarks/2026-12-31-hearth-charts/charts.py
node docs/benchmarks/2026-12-31-hearth-charts/render.cjs
python -B docs/benchmarks/2026-12-31-hearth-charts/verify.py
```

PNG, HTML, CSV and the verified five-page PDF appear in this folder. The renderer also writes SVG artwork, preview images and a ZIP under `build/hearth-charts`. All charts use the included results. To reproduce the report against the tested revision, extract the ZIP into `docs/benchmarks/2026-12-31-hearth-charts` in that checkout.

To add Windows timings, follow [the replay instructions](windows/README.md). To repeat the four extra TinyASR runs, stage the compressed packages and detector under `build/tinyasr/models`, then run `python -B docs/benchmarks/2026-12-31-hearth-charts/windows/tiny_packs.py`. No weights or recordings are included.

The recordings are from [FLEURS by Conneau et al. (2022)](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd) under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). The charts aggregate measurements and normalized edit counts. No audio or model files are included. The Hearth app mark comes from this repository. DM Sans by the DM Sans Project Authors is embedded under the SIL Open Font License 1.1, with the full license in the HTML and SVG source.
