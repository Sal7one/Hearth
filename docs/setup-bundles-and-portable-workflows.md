# Bundles, Advanced mode and portable setups

Hearth keeps its existing appearance and its independent speech → optional text
translation → optional voice pipeline. Basic mode uses a small bundle gallery;
Advanced exposes the full catalogs, engine controls and tuning. Changing the UI
mode does not replace a model or reset other settings. The same persisted mode
applies to the main app and its setup screens, including the full TV interface.

## Basic setup

Open **Presets** from Home and choose captions or translation, then set the
spoken or source language. Hearth shows the exact checkpoints for that choice.
Caption choices include language-specific Moonshine, multilingual Phonon,
streaming Nemotron and [TinyASR](models/tinyasr.md) from Android 0.31.0.
Translation-only setup leaves speech alone. Local presets are unavailable on
Android TV.

For English on ARM64 Android, **Recommended · Speed and accuracy** pairs
Parakeet 110M with Patient timing. **Faster captions · Standard** uses the
same 135 MB file. A 600 ms pause ends a line in either mode. During
continuous speech the limit is 12 seconds for Patient and four seconds
for Standard. Applying the preset saves that model's timing. A portable
setup file leaves your timing preferences intact.

For English speech and Spanish subtitles, choose translation, select those
languages and review the separate speech and translation downloads. **More
presets** includes Unified English and Cohere Nano Q8. [Compare the models](models/gguf-speech.md).

For spoken English ↔ Arabic on ARM64 Android or Apple silicon, you can use
**Balanced captions**. Cohere Transcribe 2 Nano recognizes speech, then QuickMT
translates each finished caption. **Up to 8 speakers** adds NVIDIA Nemotron 3
diarization on Android ARM64. It adds delay, so choose it when you need
speaker numbers. Both use the same QuickMT model for a given direction.
Android uses INT8 computation for those two directions with the existing
verified files. Windows x64 uses Nemotron 3.5 streaming speech and QuickMT.
Choosing a preset leaves the saved setup unchanged until you apply it.

Japanese → English uses QuickMT v2. For other supported pairs without QuickMT,
Android offers **Multilingual translation** with SMaLL-100 INT8. Speech support
is checked separately. For example, Russian → Arabic uses Nemotron and SMaLL-100
on both Android and desktop. Advanced mode still offers manual combinations.

The [caption replay](benchmarks/2026-12-14-caption-translation.md) separates
the delay after speech recognition from the time to recognize the audio.
The Android overlay can start preparing the selected local CTranslate2 model
while the local speech engine loads. For group conversations, import the
[English → Arabic](examples/hearth-speakers-en-ar.json) or
[Arabic → English](examples/hearth-speakers-ar-en.json) speaker setup.
These add [Nemotron diarization](models/cohere-nemotron.md) to Nano and QuickMT.
The two-file speech model takes more compute and adds context delay. Use
Nano alone when speaker numbers are unnecessary.

Desktop can prepare a local CTranslate2 translator while recognizing speech
when the spoken language is explicit. Each final line still goes through
the normal language and model checks.

The preview resolves actual installed models and verifies their identity. It
shows missing assets before downloading or applying anything. Play downloads
reuse the pinned catalog and existing queue; FOSS provides document/folder import
without network or system-download delegation. Downloads continue if you leave
the preview. Select **Apply** when all required models are ready. Portable JSON
imports also require an explicit Apply. Active speech/reading/benchmark work
must stop first.

**Measured speed** in Models separates reference tests from Benchmark lab
results saved on the phone. The reference filter respects the current language
and exact checkpoint. Phone results compare completed runs on the same input
and timing protocol in the latest eligible batch. The Mac library and starters
show CPU timings with the test workload, including the
[same-clip Moonshine and Phonon replay](benchmarks/2026-11-10-m4-pro-speech-replay.json).
Native replay measures compute after the audio is available. Capture, caption
windowing and display add separate delays.

Advanced retains model family/checkpoint/quant choices, custom imports, GPU
backend controls and utterance-window tuning. Typed text keeps language, input,
translation and playback direct; detailed provider selection and raw runtime
diagnostics belong to Advanced. Engine errors and explicit CPU retry remain
visible in either mode.

## TinyASR presets

Want captions in **both English and Arabic** on the same device? Current source
builds offer a [two-pack setup](models/tinyasr.md#english--arabic) in the app.
The JSON files below each select a single spoken language and an optional translator.

These Android recipes require **0.31.0 or later**. [Check the Android release
status](installing-qa.md) before importing. Pick a file based on what you hear
and what you want to read. For example, if someone speaks English and you
want Spanish subtitles, choose **English → Spanish**.

| Language | Same-language captions | Read in English | Hear English |
| --- | --- | --- | --- |
| Spanish | [Spanish](examples/hearth-tinyasr-es.json) | [Spanish → English](examples/hearth-tinyasr-es-en.json) | [English → Spanish](examples/hearth-tinyasr-en-es.json) |
| Russian | [Russian](examples/hearth-tinyasr-ru.json) | [Russian → English](examples/hearth-tinyasr-ru-en.json) | [English → Russian](examples/hearth-tinyasr-en-ru.json) |
| Chinese | [Simplified Chinese](examples/hearth-tinyasr-zh-hans.json) | [Chinese → English](examples/hearth-tinyasr-zh-hans-en.json) | [English → Chinese](examples/hearth-tinyasr-en-zh.json) |
| Arabic | [Arabic](examples/hearth-tinyasr-ar.json) | [Arabic → English](examples/hearth-tinyasr-ar-en.json) | [English → Arabic](examples/hearth-tinyasr-en-ar.json) |

1. Download the raw JSON file. If you have the presets ZIP, extract it first.
2. In **Models**, open **⋮ → Import or export setup → Import setup** and
   select one JSON. Review the spoken and translation languages.
3. In Play, choose **Download missing models**. In FOSS, import them from
   local storage. A [TinyASR model ZIP](models/tinyasr.md#offline-android-import)
   goes in **Speech models** and contains the speech pack and detector.
   The JSON contains only settings.
4. Choose **Check again**, then **Apply this setup** when ready.

The translated presets require a 64-bit ARM Android app. They use QuickMT
for Arabic and SMaLL-100 INT8 for Spanish, Russian and Chinese. Translation
runs locally as each caption becomes final. Same-language presets turn off
caption translation. All twelve leave your voice settings alone.

The Chinese speech presets select Simplified Chinese. For Traditional Chinese,
choose `zh-hant` in the spoken language picker. Both use the same speech pack.

## Sharing a setup

The setup card can import a JSON recipe or capture the current configuration.
Choose which stages to include, review the concrete stages and required models,
then save or apply. People can assemble a custom configuration in Advanced and
export it. This is a versioned data recipe with three existing pipeline stages,
not a general executable graph or a new inference engine.

Importable examples: [English → Arabic captions](examples/hearth-en-ar-setup.json)
and [French → English text only](examples/hearth-fr-en-text-setup.json). The
second leaves speech and voice preferences alone. Both reuse pinned catalog
references. The caption example is:

```json
{
  "schemaVersion": 1,
  "name": "English to Arabic captions",
  "speech": {
    "model": {"family": "whisper", "catalogId": "whisper-base-q5_1"},
    "sourceLanguage": "en"
  },
  "translation": {
    "modelId": "marian-en-ar",
    "sourceLanguage": "en",
    "targetLanguage": "ar",
    "enabled": true
  },
  "voice": {"enabled": false, "choice": "SYSTEM", "gender": "ANY", "volume": 100}
}
```

Custom speech references identify a model family and SHA-256 file/tree digest,
plus the profile required by packaged speech engines. They do not depend on
another phone's random installation ID. Missing custom bytes must be located or
imported on the receiving device. Catalog references resolve against Hearth's
existing pins, never a URL supplied in JSON.

Files are bounded to 16 KiB, versioned and limited to the declared shallow schema.
Unknown fields, unsupported types and invalid model/language references fail
visibly. Model files, provider credentials, endpoints, device paths and GPU
preferences are excluded. References to cloud stages require a separately saved
connection on the receiving device and remain subject to the FOSS policy.

A speech recipe without enabled translation selects captions and disables the
caption text-translation stage. A translation-only recipe leaves STT alone. An
omitted voice stage preserves the existing voice preference. Preview notes make
these effects explicit before Apply.

## Preferences and model locations

Appearance/navigation, conversation, typed text, reading, camera, voice,
translation, connection and encrypted-key settings migrate to DataStore without
changing the existing Keystore encryption. The download-folder choice migrates
too; download jobs, the model index and diagnostics remain operational records.
Existing caption geometry/configuration and speech tuning already use DataStore.
The compatibility adapter preserves immediate reads/listeners and durable
`commit` acknowledgements, coalesces slider drafts, and surfaces disk errors.

Imports keep immutable app-private copies for native inference. Hearth records
the chosen document URI and retains its access grant when the provider permits
it. The Application starts one shared asynchronous audit for each process,
including shortcut, reading and service entry points. Launch checks discover existing model copies, check local file metadata and
saved grants off the UI thread, and show missing/changed files with repair
actions. They do not hash every gigabyte or contact document providers on launch.
The ordinary pinned/full integrity checks still run before model use.

Advanced model sources distinguishes three facts: private-copy availability,
retained source permission, and an explicit check that opens the original
document. A retained grant alone does not claim that the original file exists.
Losing the original does not invalidate an intact verified private copy. Moving
or replacing files is recovered through the ordinary verified import flow.

## Validation

Production consumers have host tests for bundle language/size/stage isolation,
portable schema and resolution, typed DataStore migration, durable writes and
failure/retry, concurrent edits and coalescing, and model-path containment,
missing/changed files and symlink rejection. Android GPU and end-to-end UX
measurements belong to the owner; no device is driven by these host checks.

Final host/build gate (19 October 2026): `test`, both QA Kotlin compilations,
`common-jni:externalNativeBuildDebug` and both QA APK assemblies passed in
2 minutes 14 seconds. Each QA distribution passed 566 app tests. Common/speech
ASan/UBSan suites and translation/loader host checks also passed. The final APK
verifier passed all ten splits/universal artifacts, including native source and
binary hashes, exact private exports, optional OpenCL declaration, process
Application, alignment and FOSS permissions. ARM64 artifacts are 82.8 MiB Play
and 75.0 MiB FOSS, debug-signed, with model weights downloaded/imported separately.
