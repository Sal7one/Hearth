# Local speech with Parakeet and Cohere Nano Q8

**Start with Parakeet 110M for English.** The 135 MB download was the fastest
of these three on both test devices. Choose **Cohere Nano Q8** for Spanish or
Chinese speech on a phone or computer. Try **Parakeet Unified English** when
you can spare more memory and want to compare difficult English phrases.

These options are in [Android 0.34.0](../installing-qa.md), [Quest 0.7.0](../../quest/README.md)
and desktop source builds. The Desktop 1.1.0 installers predate this selection.
Android and Quest automatically try faster ARM matrix instructions for the
official **Cohere Nano Q8** and **Nemotron 3.5 Q8** models on compatible CPUs.
Opening the models can take longer, and individual words can change.
[See measured startup, speed and word errors](../benchmarks/2026-12-29-production-i8mm/README.md).
[Build for Android](../../README.md#build) · [Build for desktop](../desktop.md#build-and-run) ·
[Build for Quest](../../quest/README.md#build-and-verify)

## Pick the language you hear

For **English speech with Spanish subtitles**, set speech to English and
translation to Spanish. Recognition runs locally without an API key. Install a
local translator to keep the whole conversation on the device. A cloud
translator receives the text you ask it to translate.

| Model | Download | Speech on Android and desktop | When to try it |
| --- | ---: | --- | --- |
| Parakeet TDT-CTC 110M Q8 | 135 MB | English | Short phrases, smaller download and lower measured memory use. |
| Parakeet Unified English 0.6B Q8 | 731 MB | English | Two fewer word errors than 110M in the English sample. Allow more processing time. |
| Cohere Transcribe 2 Nano Q8 | 528 MB | 14 languages | Multilingual use and names. Select the spoken language before starting. |

Cohere accepts Arabic, Chinese, Dutch, English, French, German, Greek, Italian,
Japanese, Korean, Polish, Portuguese, Spanish and Vietnamese. For spoken
Russian, see [TinyASR](tinyasr.md) on Android or desktop. On Quest these three
models accept **English speech only**. Russian, Mandarin, Spanish and Arabic
are translation targets there.

All three return a finished line after a pause or when a speech window closes.
Current Android source builds can also preview words with either NVIDIA
Parakeet model. For streaming drafts, try [TinyASR](tinyasr.md) on Android
or desktop, or the bundled Vosk Small on Quest. For numbered speakers see
the separate [Cohere Nano and Nemotron package](cohere-nemotron.md).

## Install and select a model

### Android phones

Use an ARM64 build on an ARM64 phone. Android TV blocks local models.

On an ARM64 phone, open **Easy Setup → Captions** and choose English.
For English speech with Spanish subtitles, use the translation setup and
select English as the spoken language and Spanish as the translation.

- **Current source builds** offer **Recommended · Auto timing** for
  Parakeet 110M and **Parakeet Unified · Auto** for the larger model.
  The maximum phrase lengths are six and eight seconds respectively.
  **Shorter phrases · 4 s** uses the same 110M download. If a card shows
  **Saved timing**, select the Auto card explicitly to replace the override.
- **Android 0.34.0** offers **Recommended · Speed and accuracy** for
  Parakeet 110M with Patient timing and **Faster captions · Standard**
  for shorter phrases. These APKs show completed Parakeet phrases only.

To pick the files yourself, use the model browser.

1. Open **Models → Speech**. Choose **NVIDIA Parakeet** and the model size,
   or **Cohere Transcribe 2 → Cohere Transcribe 2 Nano → Q8_0**. Check the
   precision if you already have Nano Q4 installed. The two files are
   separate, and Hearth can keep both.
2. In **Play**, download the model in the app. In **FOSS**, transfer the
   [original GGUF file](#verified-files) to the phone and select
   **Import model files** in local speech setup. Play also accepts imports.
3. Select the installed model, check **Spoken language (CC)** and start
   captions. Parakeet uses the CPU. Cohere uses the existing Transcribe 2
   engine, which can also offer Vulkan on supported devices.
4. Start with **Auto** where available. If names or sentences get cut in
   two, try **Patient** under caption delivery. It allows up to 12 seconds of
   uninterrupted speech. Standard allows four seconds. Both request a
   600 ms pause to finish a line early. See the [Android overlay timing
   guide](../android-overlay-timing.md) for the limits on early drafts.

### Windows x64 and Apple silicon

Try **Presets → English · Fast** for Parakeet 110M or **English · Accuracy**
for Cohere Nano Q8. To choose a model directly, follow these steps.

1. Open **Models**, search for **Parakeet** or **Cohere**, and select
   the Q8 entry. Download it or choose **Import existing…** on its row for
   the [original GGUF](#verified-files). Choose **Use** after verification.
2. In **Settings → Speech recognition**, check **Language**. In **Captions**,
   choose your microphone, **PC audio** or **Mac audio** and start.
3. On Windows, **Advanced → Compute** offers CPU and, where available,
   Vulkan. If Vulkan fails, Hearth can retry the current window once on CPU
   and use CPU for the rest of the session. Choosing CPU explicitly keeps
   recognition on the processor.

Apple silicon runs all three on CPU. For Intel Macs, choose
[TinyASR](tinyasr.md) instead. On Windows, the optional GPU plugin
requires a compatible Vulkan driver. For a source build, set `VULKAN_SDK`
before running the [desktop native build](../../scripts/desktop/build-native.py)
to include the Vulkan plugin alongside the CPU version.

### Quest 3 and 3S

1. Open **Listen → Presets → On headset → Choose speech**. Pick
   **Parakeet 110M**, **Unified 0.6B**, **Cohere Nano** or
   [**Nemotron 3.5**](../../quest/README.md#live-presets).
2. In the connected edition, choose **Download**. Both editions also offer
   **Import GGUF**. For offline use, copy the [original GGUF](#verified-files)
   to the headset and select it in the file picker. The [USB import instructions](../../quest/README.md#live-presets)
   also work on headsets without a file picker.
3. After verification, choose **Use model → Apply preset**. Select a
   translation language and choose **Start live**. Allow microphone access.
   The headset runs recognition and SMaLL-100 translation locally. Face
   follow also needs camera permission.

Vosk Small remains the bundled default. Return to it for live English drafts
or to start without downloading a model. See [Quest Live setup](../../quest/README.md#live-presets).

## What we measured

In the [production Android tests](../benchmarks/2026-12-28-hex/data/production-android.md),
**Parakeet 110M → Patient** made 13 word errors in 140 reference words,
down from 24 on Standard. It processed 55.96 seconds of recorded speech in
3.71 seconds. That measurement predates live previews and excludes the
time a listener spends waiting for a caption.

On the [Windows build with Vulkan](../benchmarks/2026-12-28-hex/README.md#checks-after-integration),
110M processed those recordings in 0.284 seconds on an RTX 5070. Cohere
Nano Q8 took 0.619 seconds with the fewest word errors on this Windows
test. These timings exclude loading the model and the first warmup.

### First comparison with Hex

The [28 December comparison](../benchmarks/2026-12-28-hex/README.md) tested
Hearth’s native paths on seven English FLEURS recordings totaling 55.96 seconds
and 140 reference words. These timings use the CPU with four threads and
models already loaded. Each time sums per-clip medians. Errors count word
insertions, deletions and substitutions in the first measured pass.

| Hearth model | Samsung time | Samsung errors | Peak memory on phone | Windows time | Windows errors |
| --- | ---: | ---: | ---: | ---: | ---: |
| Parakeet 110M Q8 | 3.21 s | 14 | 309 MiB | 1.04 s | 14 |
| Parakeet Unified English Q8 | 16.43 s | 12 | 1,149 MiB | 4.26 s | 12 |
| Cohere Nano Q8 | 5.97 s | 19 | 539 MiB | 3.15 s | 11 |

- [Samsung SM-S908E](../benchmarks/2026-12-28-hex/data/fleurs-android.json)
  used an SM8450 with Android 16. Parakeet 110M ran six passes. Unified and
  Cohere ran one each. The smaller Cohere Nano Q4 file made the same 19
  errors in 7.29 s with 355 MiB peak process memory on one pass.
- [Windows](../benchmarks/2026-12-28-hex/data/fleurs-windows.json) used a
  Ryzen 7 7800X3D with three passes for each model. The GPU service timings
  in the comparison belong to Hex. The table above uses Hearth CPU results.
- In a separate [66-clip synthetic vocabulary test](../benchmarks/2026-12-28-hex/data/proper-names.json)
  on the phone, Cohere Nano Q8 recovered 45 of 48 names. Parakeet 110M
  recovered 40. The recording set and scoring differ from FLEURS.

These tests used a prototype before the app selectors were added. Seven clips
cannot establish general accuracy. The tests exclude startup, microphone and
subtitle delay, translation and sustained use. There are no headset, Mac or
Hearth Vulkan performance measurements in this comparison.
[Reproduce the native tests](../../scripts/speech/hex-compare/README.md)

## Verified files

Choose one file. Keep its original name and `.gguf` extension. Hearth checks
the expected length and SHA-256. If verification fails, check for a partial
download, a renamed file, a different precision or a different revision.
The download links point to the exact Handy conversions used by the app.

| Original model | Download | Bytes | Weight license on the conversion card |
| --- | --- | ---: | --- |
| [NVIDIA Parakeet TDT-CTC 110M](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m) | [parakeet-tdt_ctc-110m-Q8_0.gguf](https://huggingface.co/handy-computer/parakeet-tdt_ctc-110m-gguf/resolve/1c3f0d5378fdd358905cc410a93ed9e64f52d170/parakeet-tdt_ctc-110m-Q8_0.gguf) | 135,373,280 | [CC BY 4.0](https://huggingface.co/handy-computer/parakeet-tdt_ctc-110m-gguf) |
| [NVIDIA Parakeet Unified English 0.6B](https://huggingface.co/nvidia/parakeet-unified-en-0.6b) | [parakeet-unified-en-0.6b-Q8_0.gguf](https://huggingface.co/handy-computer/parakeet-unified-en-0.6b-gguf/resolve/7e948f21b7bdbac698d3318db9d350f1096f3b6c/parakeet-unified-en-0.6b-Q8_0.gguf) | 731,357,568 | [NVIDIA Open Model License](https://huggingface.co/handy-computer/parakeet-unified-en-0.6b-gguf) |
| [Cohere Transcribe 2 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) | [cohere-transcribe-2.0-nano-Q8_0.gguf](https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf/resolve/e964315c3683c5c767418452ccce0819f455ac11/cohere-transcribe-2.0-nano-Q8_0.gguf) | 527,797,280 | [Apache 2.0](https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf) |

```text
7dd44c74a331d788a4e5f8b16913b3feb29ced22cf5613aad0e0f6cd30516296  parakeet-tdt_ctc-110m-Q8_0.gguf
4b50b6dd862bf6e346929aaf4f5eaacec003bfa3f56462d6c874b41ef2f38795  parakeet-unified-en-0.6b-Q8_0.gguf
2afb16bce03e75f2c25aefc3dbc0eaba8734a98a6ddb3bba50147d6b6fcbcd89  cohere-transcribe-2.0-nano-Q8_0.gguf
```

The [shared catalog](../../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/models/GgufSpeechCatalog.kt)
records the revisions, file sizes, digests and languages. The
[desktop catalog](../../desktop-data/src/main/resources/desktop-models.json)
uses the same identities. The weights download separately from the software.
[Android native notices](../../common-jni/src/main/assets/licenses/parakeet/README.txt)
and [adapter revisions](../../common-jni/src/main/cpp/speech/parakeet/versions.h)
cover the Parakeet implementation. Windows also uses this plugin for Cohere
Nano Q8. Android and Apple silicon use their existing Cohere implementation.
