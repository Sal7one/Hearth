# Sources and installation by model group

Updated 2026-12-27. This page lists selected model sources and installation
paths. The in-app Models catalog lists the complete selection for your device.
On Android, Play supports model downloads and FOSS supports offline imports.
Local models are unavailable on Android TV. For macOS and Windows support by
engine, see [desktop setup](../desktopApp/README.md).

## Speech on this phone

| Choice | Publisher / files | Installation |
| --- | --- | --- |
| Telegram TinyASR | [Model card](https://huggingface.co/TelegramMessenger/TinyASR) · [38 pinned packs and Silero VAD](models/tinyasr.json) | Desktop 1.1.0 and Android 0.31.0 source builds. Install one pack, then select a spoken language. [Offline ZIP and setup guide](models/tinyasr.md). |
| Parakeet 110M, Unified English and Cohere Transcribe 2 Nano Q8 | [Verified files and model terms](models/gguf-speech.md#verified-files) · [Shared checksums](../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/models/GgufSpeechCatalog.kt) | [Install on Android, Windows, Apple silicon or Quest](models/gguf-speech.md#install-and-select-a-model). These are optional downloads. |
| Nemotron 3.5 0.6B | [NVIDIA card](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b), [pinned Q8 GGUF](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b/resolve/1c8deaecc64b91f034d73e08dd8b64625eb3395d/nemotron-3.5-asr-streaming-0.6b.q8_0.gguf) | Download & install in the app; the pinned GGUF is verified and installed automatically. |
| Qwen3-ASR 0.6B | [Qwen card](https://huggingface.co/Qwen/Qwen3-ASR-0.6B), [sherpa INT8 files](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2) | Download & install automatically; archive extraction happens on the phone. |
| Omnilingual CTC 300M v2 INT8, experimental | [Meta model](https://huggingface.co/facebook/omniASR-CTC-300M), [sherpa archive](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-v2-int8-2026-02-05.tar.bz2) | 278.8 MiB verified archive; shared C++ speech ABI and on-phone installer. Uses utterance windows; the picker exposes English, Arabic, Russian and Chinese as declared source languages. This CTC export has no force-language control. [Native validation](native-speech-omnilingual-2026-09-23.md). |
| Qwen3-ASR 1.7B | [Qwen card/files](https://huggingface.co/Qwen/Qwen3-ASR-1.7B) | Compatible custom package only; no verified ready-made download in this app. |
| Phonon 2 (English, parakeet-tdt) | [Fermion weights](https://huggingface.co/FermionResearch/Phonon-2), [converted INT8 archive](https://github.com/Sal7one/Hearth/releases/download/v0.23.0/phonon-2-hearth-int8.tar.bz2) | Download & install automatically: 324.0 MiB verified archive converted from Fermion's pinned five-value artifact by `scripts/speech/phonon-2-export.py`. English utterance windows; CC-BY-4.0 weights. [Native validation](native-speech-phonon-2026-09-30.md). |
| Phonon 2.5 (25 European languages) | [Fermion model card](https://huggingface.co/FermionResearch/Phonon-2.5), [Hearth download and offline import](https://github.com/Sal7one/Hearth/releases/tag/v0.30.0-models.1) | The converted INT8 package runs on Android and Apple silicon. For translation, choose the spoken language so Hearth can pass it to the translator. See [language coverage and setup](models/phonon-2.5.md). |
| Moonshine Tiny English | [Moonshine](https://github.com/moonshine-ai/moonshine), [sherpa Tiny files](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-tiny-en-quantized-2026-02-27.tar.bz2) | 28.5 MiB publisher archive; automatic on-phone installation. |
| Moonshine Base English | [sherpa Base files](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-en-quantized-2026-02-27.tar.bz2) | 106.1 MiB publisher archive; automatic on-phone installation; inference not phone-tested here. |
| Whisper | [pinned whisper.cpp artifacts](https://huggingface.co/ggerganov/whisper.cpp/tree/5359861c739e955e79d9a303bcbc70fb988958b1) | The app now offers 27 verified `.bin` downloads: tiny, base, small, medium and large-v3-turbo; English-only variants where published; Q5, Q8 and F16 choices where available. Select family → checkpoint → quant in Models → Speech. |
| Vosk | [publisher language catalog](https://alphacephei.com/vosk/models) | Play offers seven pinned packages for automatic installation, including Arabic. You can also import an extracted compatible model folder. |

Catalogued downloads install automatically, including tar.bz2 extraction, raw
Nemotron GGUF packaging and Whisper GGML `.bin` files. Existing prepared ZIPs
remain importable. `Downloads/Hearth` is the default download location on Android
10 and later. Choose a writable folder on Android 9. Verified models install into
app-managed storage. Large downloads support pause and resume when the storage
provider supports seeking and the server validates the saved range. The app checks
transfer and install space first. See [model setup](models.md) for custom packages.
Archive size measures the download. Installed files and peak memory can be larger.

## Translation on this phone

| Choice | Source | Installation |
| --- | --- | --- |
| ML Kit | [Google translation guide](https://developers.google.com/ml-kit/language/translation/android), [terms/privacy](https://developers.google.com/ml-kit/terms) | Explicit Wi-Fi language-pack download inside Models; SDK-managed storage. Play only. |
| QuickMT English ↔ Arabic | [English → Arabic](https://huggingface.co/quickmt/quickmt-en-ar), [Arabic → English](https://huggingface.co/quickmt/quickmt-ar-en) | Choose the directional CTranslate2 package in Models → Translation. |
| QuickMT v2 Japanese → English | [Yokii2 model card](https://huggingface.co/Yokii2/quickmt-ja-en-v2), [pinned files](https://huggingface.co/Yokii2/quickmt-ja-en-v2/tree/3eeaf22dcd0a0ee7331aa4fa824d0cf33e6ea088) | 211.30 MB across six pinned runtime files, CC BY 4.0. Choose the local translator in Models → Translation on Android ARM64 or Apple silicon macOS. |
| Jisr 50M English ↔ Arabic dialects | [English → Arabic dialects](https://huggingface.co/oddadmix/Jisr-MT-50M-AllDialects), [Arabic dialects → English](https://huggingface.co/oddadmix/Jisr-MT-50M-Dialects2En), [Hearth packages](https://github.com/Sal7one/Hearth/releases/tag/v0.27.3) | Choose the direction and INT8 or FP32 package. Both are pinned CTranslate2 imports and Play downloads. |
| HY-MT1.5 Q4/Q6/Q8 | [Tencent GGUF files/card](https://huggingface.co/tencent/HY-MT1.5-1.8B-GGUF) | Choose size/quant, download and install, or import exact pinned GGUF. |
| Hy-MT2 Q2/Q3/Q4/Q6/Q8 | [Tencent GGUF files/card](https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF), [pinned community Q2/Q3 conversions](https://huggingface.co/mradermacher/Hy-MT2-1.8B-GGUF/tree/d760e9708bbded7cee9aa135b4f1dedb42ed2fc4) | Five verified quant choices appear together by file size. Q2 is about 777 MB and Q3 about 951 MB; they reduce download/storage cost, but have not been proven more accurate or faster on every phone. |
| TranslateGemma 4B Q4 | [Google original](https://huggingface.co/google/translategemma-4b-it), [supported conversion](https://huggingface.co/mradermacher/translategemma-4b-it-GGUF) | Download/install the catalog’s pinned 2.49 GB conversion. |
| Marian English → Arabic | [original](https://huggingface.co/Helsinki-NLP/opus-mt-en-ar), [ONNX conversion](https://huggingface.co/onnx-community/opus-mt-en-ar/tree/d0118f36228ba00fb7ec2306ab5824fcd81e5c03) | 235.5 MiB across four pinned files; one-tap download, verification and install. Native phone smoke and in-app download verified; wording quality needs bilingual review. |
| Marian Russian → English | [ONNX conversion](https://huggingface.co/onnx-community/opus-mt-ru-en/tree/92ef0d550ca96ebd9cd5d13aab6ad41854d99a3d) | 235.4 MiB across four pinned files; the same one-tap installer. Nemotron forced-Russian captions reached English in the live overlay on the Samsung; phrase-end delay and adequacy remain unmeasured. |
| Marian Chinese → English | [ONNX conversion](https://huggingface.co/onnx-community/opus-mt-zh-en/tree/8e3032ebeebbacda779fe95efa64c03b962f83f3) | 241.6 MiB across four pinned files; the same one-tap installer. Nemotron and Qwen forced-Chinese captions reached English in the live overlay; phrase-end delay and adequacy remain unmeasured. |
| Marian Russian → Arabic via English | [Russian → English](https://huggingface.co/onnx-community/opus-mt-ru-en/tree/92ef0d550ca96ebd9cd5d13aab6ad41854d99a3d), [English → Arabic](https://huggingface.co/onnx-community/opus-mt-en-ar/tree/d0118f36228ba00fb7ec2306ab5824fcd81e5c03) | Optional two-model native ONNX cascade. Both pinned packages must be installed; the S22 six-sentence warm pass was 4.20 s total with chrF++ 35.17. |
| Marian Chinese → Arabic via English | [Chinese → English](https://huggingface.co/onnx-community/opus-mt-zh-en/tree/8e3032ebeebbacda779fe95efa64c03b962f83f3), [English → Arabic](https://huggingface.co/onnx-community/opus-mt-en-ar/tree/d0118f36228ba00fb7ec2306ab5824fcd81e5c03) | Optional two-model native ONNX cascade. Both pinned packages must be installed; the S22 six-sentence warm pass was 3.78 s total with chrF++ 39.02. Scores are reference similarity, not adequacy. |

The catalog pins exact GGUF and Marian ONNX URLs, revisions, byte sizes and hashes; changing a file
name does not make an unsupported architecture compatible. The smaller Q2/Q3
Hy-MT2 artifacts are ordinary GGUF quantizations supported by the current
runtime. They are distinct from Tencent's special 1.25-bit STQ file, which still
needs a different kernel and is not an installable Hearth option. See
[local translation](local-translation.md) for terms, supported routes and limits.
The unsupported HY 2-bit SEQ artifact and unimplemented Gemma 4 runtime are not
presented as installable choices. Phone speed/quality evidence is in the
[local translation measurements](local-translation-benchmark-2026-09-13.md);
the [Mac host smoke report](benchmark-host-smoke-2026-09-23.md) records newer
Q2/Q4 and Whisper comparisons. Mac and phone results must keep their
backend/device labels.

For a QuickMT v2 offline Android import, put `model.bin`, `config.json`,
`source_vocabulary.json`, `target_vocabulary.json`, `src.spm.model`, and
`tgt.spm.model` at the ZIP root alongside `hearth-translation.json` containing
`{"schemaVersion":1,"modelId":"ct2-quickmt-ja-en-v2"}`. On macOS, import the
folder containing those six files directly. Hearth verifies each component
against the publisher revision before using it.

## Cloud providers

Cloud models need a provider account/key, not a local weight download.

- [Soniox v6](https://docs.soniox.com/api-reference/stt/websocket-api): original captions and integrated translation.
- Phone and Quest + use [ElevenLabs Scribe v3 Live or v2 Realtime](https://elevenlabs.io/docs/api-reference/speech-to-text/v-1-speech-to-text-realtime) for streaming speech recognition. Desktop sends short sections to [Scribe v3 or v2](https://elevenlabs.io/docs/api-reference/speech-to-text/convert). Translation and [read-aloud](cloud-tts.md) are separate choices.
- [OpenAI realtime](https://platform.openai.com/docs/guides/realtime): existing live speech/translation routes.
- [Deepgram](https://developers.deepgram.com/docs/models-languages-overview): existing streaming recognition.
- [AssemblyAI](https://www.assemblyai.com/docs/api-reference/overview): existing streaming recognition.
- [OpenAI-compatible batch audio](https://platform.openai.com/docs/guides/speech-to-text): configurable endpoint/model; browse speech models using the account’s endpoint.

The cloud screen shows the selected provider’s key and documentation. Optional
batch/voice endpoint settings are collapsed for streaming connections. Soniox and
Scribe live-account verification remains pending, as recorded in validation-v11.md.


Catalogued native downloads now use `SpeechDownloads` for exact lengths, SHA-256
pins and roles. `PublisherSpeechPackage` creates the existing verified internal
manifest after bounded extraction. No user needs to create it or run a script.

The Moonshine assets used here were uploaded on 27 February 2026, as shown by the
GitHub release assets API. The `asr-models` release is a long-lived collection;
its creation date is not the model date. These are short-segment sherpa adapters,
not an assertion of support for the latest persistent Moonshine streaming decoder.

## Cloud text translation

Conversation and Face to face additionally support Google Cloud, Microsoft Azure,
DeepL and LibreTranslate. See [connections, official sources and setup](conversation-cloud-translation.md).
These services translate text; they are separate from the speech model catalog.

## Camera OCR

Version 0.12.0 adds experimental Japanese reading adapters:
[Manga OCR ONNX](https://huggingface.co/onnx-community/manga-ocr-base-ONNX),
[Meiki detector](https://huggingface.co/rtr46/meiki.text.detect.v0) and
[Meiki readers](https://huggingface.co/rtr46/meiki.txt.recognition.v0).
Use the exact pinned variants listed in [adapter setup](manga-ocr-adapters.md);
other quantizations are not interchangeable. Model cards in the app include
complete-package installation and copyable revision-specific file links.

PaddleOCR uses a separate image adapter with pinned detector/reader files, bundled
dictionaries, and model-aware language selection. See [camera models, downloads
and extension contracts](camera-ocr.md). Speech packages do not change.

## Read aloud

Models → Voices or Setup → Voices & read aloud shows Android system voices,
compatible local voice packages and self-hosted model sources. See [voice setup](voices.md)
and the [TTS SDK engine table](tts-sdk.md) for runtime and language coverage.
