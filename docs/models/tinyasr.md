# Telegram TinyASR in Hearth

TinyASR turns speech into live draft captions and finalized text on the CPU.
After installing a pack, you can use it offline without an API key. Pick the
**language being spoken**. To hear English and see Spanish, select English
here and add an English → Spanish translator in Hearth. A network translator
will send text to the service you select.

## English + Arabic

Current Android and desktop source builds offer **TinyASR · English + Arabic**.
Both packs together use about 64 MiB. Hearth skips packs you already have.

- **Android Play** · In Basic mode, open **Models → Captions**. Set the spoken
  language to English or Arabic, pick **TinyASR · English + Arabic**, and choose
  which language to start with. Tap **Download both packs**, then **Use this setup**.
- **Desktop** · Open **Presets → TinyASR · English + Arabic**. Download the
  missing packs, then choose **English** or **Arabic** on the preset.
- **Switch languages offline** · Stop captions and pick the spoken language in
  **Live captions** on Android or **Home** on desktop. Start captions again.
  To choose a dialect on Android, select Arabic first and open the spoken
  language list.

The English pack also covers Spanish, Italian and Portuguese. The Arabic
pack includes Gulf Arabic and other dialects. TinyASR listens for one
language at a time. For English speech with Arabic subtitles, select English
and add an English → Arabic translator.

On Android FOSS, [import two separate ZIPs](#offline-android-import). Each
contains the original `silero_vad.onnx.gz` plus one speech file. Use
`en-es-it-pt.tzf.gz` for English and `ar.tzf.gz` for Arabic. If you already have
one pack, import only the other. To prepare both from the same Downloads folder,
run these commands in the repository root.

```sh
python scripts/tinyasr/offline_zip.py en-es-it-pt --models ~/Downloads
python scripts/tinyasr/offline_zip.py ar --models ~/Downloads
```

## Try it

[Desktop 1.1.0 downloads](https://github.com/Sal7one/Hearth/releases/tag/desktop-v1.1.0)
include TinyASR. [Android 0.33.0](../installing-qa.md) includes these
[Android presets](../setup-bundles-and-portable-workflows.md#tinyasr-presets).

- **Android Play** · Open basic setup, choose **Captions → TinyASR live captions**,
  select the spoken language and install the suggested pack. Use Models for the
  full list, including script and dialect choices.
- **Android FOSS** · [Import a ZIP](#offline-android-import), then select the
  pack and spoken language. The app has no Internet permission.
- **Desktop** · Try **Presets → Spanish captions**, or search Models for
  **TinyASR** and install a pack. Choose a source language before starting
  microphone or desktop audio capture. File transcription uses the same model
  and returns final text only.

The source builds cover Android phones (arm64-v8a, armeabi-v7a, x86 and
x86_64), Windows x64, and Apple silicon and Intel Macs. Android TV blocks
local models. The separate Quest app excludes these speech plugins.

| Speech you want to caption | Pack | Selection | Download including VAD |
| --- | --- | --- | ---: |
| English, Spanish, Italian or Portuguese | `en-es-it-pt.tzf.gz` | `en`, `es`, `it`, `pt` | 32.6 MiB |
| English, Russian or Ukrainian | `en-ru-uk.tzf.gz` | `en`, `ru`, `uk` | 33.7 MiB |
| Arabic | `ar.tzf.gz` | `ar` or a dialect such as `ar-gulf` | 31.7 MiB |
| Chinese | `zh.tzf.gz` | Simplified `zh-hans` or Traditional `zh-hant` | 37.4 MiB |

[All 38 packs, files, sizes and checksums](tinyasr.json) cover 94 distinct
recognition tags. That count includes writing systems and dialects. The tags
come from the models' language tables. Choose one per session. There is no
automatic language switching, speaker separation or bundled translation.
The separately published language identification and text cleanup models
are outside this adapter.

## Offline Android import

1. From [Telegram’s pinned model directory](https://huggingface.co/TelegramMessenger/TinyASR/tree/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models),
   download one `.tzf.gz` file and `silero_vad.onnx.gz`. Keep both names and
   the gzip compression. Silero detects speech boundaries.
2. Put just these two files at the root of one ZIP. Skip the containing folder.
   For example, with Python 3.11+ and the two files in Downloads, run the
   following from the repository root. Replace `en-es-it-pt` with the filename
   before `.tzf.gz` for another pack.

   ```sh
   python scripts/tinyasr/offline_zip.py en-es-it-pt --models ~/Downloads
   ```

3. Copy `build/tinyasr/tinyasr-en-es-it-pt.zip` to the phone and import it as a
   local speech model in **Models**. Hearth verifies both file sizes and SHA-256
   hashes before installing. A checksum failure usually means a partial
   download, an unpacked file or a different publisher revision.

## Build and verify

The [desktop source ZIP](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/tinyasr-corresponding-source.zip)
includes the Rust adapter, pinned upstream source and vendored crates. Extract
it and follow the top-level README to compile and test without network access.
From a full checkout, run `python scripts/package-tinyasr-source.py --output build/tinyasr-source.zip`
after building the plugin to create the same distribution.

The [shared Kotlin catalog](../../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/models/TinyAsrCatalog.kt)
and desktop model cards derive from [one manifest](tinyasr.json). These
checks run without weights.

```sh
python scripts/tinyasr/catalog.py --check
python scripts/desktop/generate-catalog.py --check
```

The [Rust adapter](../../scripts/tinyasr/runtime) runs a single recognition
session per handle. It accepts 16 kHz mono float PCM, bounds decompression,
coalesces pending drafts and sends committed words through Hearth's speech ABI.
The normal desktop native build stages the plugin. For a standalone build,
install Git and stable Rust with the native host compiler, then run the command
below. On macOS use `libhearth_tinyasr.dylib` as the output name.

```sh
python scripts/tinyasr/build.py --desktop --output build/tinyasr/hearth_tinyasr.dll
cargo test --locked --manifest-path scripts/tinyasr/runtime/Cargo.toml --target-dir build/tinyasr/target
```

Android builds use the checked-in libraries. To refresh all four, set
`ANDROID_NDK_HOME` to NDK 27.0.12077973. The staging command checks the
ABI, exports, dependencies and 16 KiB alignment before updating the native
libraries, provenance record and checksums. Neither build downloads weights.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
python scripts/tinyasr/build.py --android --stage
```

For all-pack verification, place the original 38 speech packs and Silero under
`build/tinyasr/models/`. Save the [pinned file metadata](https://huggingface.co/api/models/TelegramMessenger/TinyASR/revision/7a22af6ecb5b28aab96afb92be6b528b079a4d7d?blobs=true)
as `build/tinyasr/meta.json`, then run the following.

```sh
python scripts/tinyasr/catalog.py --publisher build/tinyasr --check
python scripts/tinyasr/smoke.py --library build/tinyasr/hearth_tinyasr.dll
```

The Windows x64 smoke run opened all 100 pack and tag combinations. Four
used real FLEURS recordings in English, Russian, Arabic and Simplified Chinese.
Each emitted drafts and one final transcript. The other 96 checked session
handling with silence. The Windows desktop integration tests also compared
file and streamed finals for those four clips. These are functional checks.
The [Android and Windows performance charts](../benchmarks/2026-12-31-hearth-charts/README.md)
measure TinyASR on English speech. The dedicated Arabic pack passed the
Windows transcription check, but we have no Arabic speed or word error score
for it yet. [Hearth Bench](../../bench/README.md) in current source covers
the five English-capable TinyASR packs using English recordings.

## Sources and licensing

[TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR)
lists GPL-3.0. The [pinned Rust runtime](https://github.com/dkaraush/tinyasr/tree/39021c5372df3d311c9968583c60331e03ab097b)
and adapter use GPL-3.0-or-later. See the [notices and Android build record](../../common-jni/src/main/assets/licenses/tinyasr)
for Silero VAD, dependencies and source hashes. Model weights stay outside Git.
