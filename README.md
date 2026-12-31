# Hearth

<img src="app/src/main/res/drawable-nodpi/hearth_mascot.png" alt="Hearth speech bubbles" width="80" />

**Live captions. Screen translation. Conversations across languages.**

Hearth captions speech, translates text on screen and reads text aloud.
The available engines depend on your platform, edition and installed models.

Explore the [interactive architecture map](docs/hearth-architecture.html) by
opening the downloaded file in a browser. It works offline. See
[what each build supports and how to add an engine](docs/engine-coverage.md).
The [Hearth Quest 0.7.0 prerelease](https://github.com/Sal7one/Hearth/releases/tag/quest-v0.7.0)
brings live subtitles and language practice to Quest 3 and 3S. It now opens into
[a dream island](quest/README.md#the-dream) where every word you learn becomes a lantern.
Building from source? [Quest Live setup](quest/README.md#live-presets) includes a
no-key headset preset, continuous ElevenLabs speech and short clips with OpenAI
or Nemotron on OpenRouter. [See the native panels](docs/screenshots/README.md#hearth-quest).

**[Desktop 1.1.0](https://github.com/Sal7one/Hearth/releases/tag/desktop-v1.1.0)**
brings [Telegram TinyASR](docs/models/tinyasr.md) to Windows and Mac. Choose a
spoken language and one of 38 packs. Local captions work offline without an API key.
Try **Presets → Spanish captions** or [follow the setup guide](docs/desktop.md#try-local-captions).

**English + Arabic captions in current source** · [TinyASR setup](docs/models/tinyasr.md#english--arabic)
lets you install both languages together on Android and desktop. Choose the
spoken language before starting captions. Both packs work offline.

**[Android 0.34.0 · build 130](docs/releases/0.34.0.md)** and **Quest 0.7.0**
can speed up local **Cohere Nano Q8** and **Nemotron 3.5 Q8** on ARM64 devices
that support I8MM. Select the regular model and CPU. Hearth checks the
model, processor and available memory before choosing a kernel. Existing
downloads work. [See the Samsung timings and transcript changes](docs/benchmarks/2026-12-29-production-i8mm/README.md).
If you have Android 0.30.6, read the [fresh-install notice](#download) before switching.

**Android overlay in current source** · Choose **Live English translation**
for Parakeet or **Live translation · multilingual** for English, Spanish,
Arabic, Russian and Chinese with one local speech model and one translator.
Both show revisable subtitles while speech continues. See the
[setup and timing guide](docs/android-overlay-timing.md) and
[Samsung comparison](docs/benchmarks/2026-12-29-android-overlay/multilingual.md).
These changes came after the 0.34.0 APK.

**Local speech** · [Parakeet and Cohere Nano Q8](docs/models/gguf-speech.md)
run in Android 0.34.0 on ARM64 phones and in Quest 0.7.0.
Source builds also support Windows x64 and Apple silicon.
Start with **Parakeet 110M** for English. The [Samsung speech tests](docs/benchmarks/2026-12-28-hex/data/production-android.md)
show how splitting a phrase can change the words the model hears.
For Spanish or Chinese speech on a phone or computer, try **Cohere Nano Q8**.
Quest accepts English speech and can translate it into Spanish, Mandarin,
Russian or Arabic. The desktop download below predates these model choices.

**Experimental Android engines** · In 0.34.0 on an ARM64 phone,
open advanced speech settings and select **tstt (experimental)**. Try
**Parakeet 110M Q8** for English, **Conformer Small Q8** for a 14 MB download
or **Cohere Transcribe 2 Nano Q8** for multilingual speech. These engines
return complete phrases. Play can download the models. For FOSS, import the
[original files](scripts/speech/alternatives/tstt/README.md#models) by name.
On a [Samsung S22 Ultra](docs/benchmarks/2026-12-29-android-speech/README.md)
the new Parakeet decoded 100 English clips in 9.15 s vs 56.04 s for the
existing option. Word error rose from 7.28% to 7.47%. Easy setup stays unchanged.
In separate [speech.cpp tests](docs/benchmarks/2026-12-29-android-speech/README.md#same-weights-faster-cpu-code),
ARM matrix instructions more than doubled warm decode throughput for
Cohere Nano and Nemotron 3.5 within that experiment. The [app comparison](docs/benchmarks/2026-12-29-production-i8mm/README.md) uses Hearth’s own CPU engines as the baseline.

[Download](#download) · [Android 0.34.0](#android-0340) · [Quest 0.7.0](quest/README.md#download-for-quest-3-and-3s) · [Screenshots](#screenshots) · [Guides](#guides) · [Build](#build)

## Download

> **Upgrading from 0.33.0?** Install the matching APK over your current version.
>
> **Android 0.34.0 requires a fresh install if you have the 0.30.6 GitHub APK.**
> The signing certificate changed. Android cannot update 0.30.6 or keep both
> installs in one profile. Removing the old app deletes its private history,
> models, settings and keys. [Read the installation guide](docs/installing-qa.md)
> before switching.

Choose **Play** for model downloads or **FOSS** for offline imports.
Cohere, Nemotron and QuickMT require ARM64.

| Edition | Download |
| --- | --- |
| **Android · most phones** | **[Play ARM64 · 0.34.0](https://github.com/Sal7one/Hearth/releases/download/v0.34.0/hearth-0.34.0-play-arm64-v8a-qa.apk)** |
| Android · offline | [FOSS ARM64 QA · no network permission](https://github.com/Sal7one/Hearth/releases/download/v0.34.0/hearth-0.34.0-foss-arm64-v8a-qa.apk) |
| Android · other CPUs / TV | [All ten APKs and checksums](https://github.com/Sal7one/Hearth/releases/tag/v0.34.0) |
| **Quest 3 / 3S · Quest +** | **[Quest + APK · 0.7.0 prerelease](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/hearth-quest-0.7.0-connected-debug.apk)** · local and optional cloud services |
| Quest 3 / 3S · Offline | [Offline APK · 0.7.0 prerelease](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/hearth-quest-0.7.0-offline-debug.apk) · no internet permission |
| **Windows · x64** | **[Desktop 1.1.0 MSI](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/hearth-1.1.0-windows-x64.msi)** · [EXE](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/hearth-1.1.0-windows-x64.exe) |
| **Mac · Apple silicon** | **[Desktop 1.1.0 ARM64 DMG](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/hearth-1.1.0-macos-arm64.dmg)** |
| **Mac · Intel** | **[Desktop 1.1.0 x64 DMG](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/hearth-1.1.0-macos-x64.dmg)** |
| Browser companion | [Website text extension](https://github.com/Sal7one/Hearth/releases/download/v0.30.0-rc.8/hearth-browser-extension-0.1.0.zip) · [setup](integrations/browser-extension/README.md) |

- **Android** 9+. Device audio capture needs Android 10+. The APKs are debug-signed QA builds for
  sideloading. Play and FOSS share `com.sal7one.transiber.qa`, so either replaces the other.
  Only builds with matching signing certificates can update in place. Model weights download
  separately. [Choosing, installing and checking an APK](docs/installing-qa.md).
- **Android TV** uses cloud speech and translation with the TV's installed voices. Local
  models are blocked on TVs. FOSS stays offline there.
- **Quest 3 and 3S** builds include English speech recognition and local translation.
  Both are debug-signed for sideloading and await headset testing.
  [Install on Quest](quest/README.md#usb-testing-on-windows) · [SHA-256 checksums](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/SHA256SUMS)
- **Mac** requires macOS 13.3 or later. Check **About This Mac** to choose the right download. The app is not notarized.
- **Windows** requires Windows 10 or 11 on x64. Choose one installer. Both are unsigned.
  Hearth captions audio from your PC or microphone. Nemotron can also use
  an NVIDIA RTX 30-series or newer GPU with only the driver installed.
  [See what we tested](docs/desktop-native-verification.md).

[Desktop release notes](docs/releases/desktop-1.1.0.md) ·
[Desktop SHA-256 checksums](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/SHA256SUMS) ·
[TinyASR source and dependencies](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/tinyasr-corresponding-source.zip)

## Android 0.34.0

For English speech and Spanish subtitles, choose **Easy setup → Local**,
set English as the spoken language and Spanish as the translation target.
For the faster CPU path, select **Cohere Nano Q8** or **Nemotron 3.5 Q8** in
local speech settings. Easy setup still recommends Parakeet for English.
Balanced uses a smaller Cohere Q4 model. Vulkan, speaker labeling and
**tstt (experimental)** use separate engines.

**Use sentence context** starts on for supported local speech and translation
setups. When English or Arabic speech breaks mid-sentence, Hearth can update
the first caption with a translation of the whole phrase. For example, “Can
you give me” and “a hand with these boxes?” can appear as one translated
question. The feature uses your existing models.

To turn it off during capture, open the overlay settings and choose **CC &
translation → Use sentence context**. Hearth skips changes in speaker number
or language. Without speaker labels, it can join two different voices.
[How sentence context affects read-aloud and saved captions](docs/caption-history.md#sentence-context-on-android).

If you use Cohere, check **Spoken language (CC)** before you start. Hearth
keeps a supported language when you switch models and replaces a saved
**Auto** setting with an explicit language. You can change it in the overlay.

| What you want to do | Where to start |
| --- | --- |
| Translate English ↔ Arabic speech | Open **Presets**, choose the languages and select **Balanced captions**. This pairs Cohere Transcribe 2 Nano with QuickMT INT8. |
| Follow a group conversation | Select **Up to 8 speakers**. NVIDIA Nemotron 3 adds numbered labels. **Both** keeps the original and translated captions visible together. |
| Translate subtitles in a video | Open **Screen translation → Websites & apps → Live subtitles**. Draw a narrow area around one or two lines. Try **PP-OCRv6 Tiny** for English or Chinese and **Arabic subtitles** for Arabic. |

Speaker numbers reset each session. To see tentative names from spoken
introductions, enable **Suggest speaker names** in the overlay's **Appearance**
settings. This optional feature uses English or Arabic text and starts off.

In an [earlier Mac replay of the Android translator](docs/benchmarks/2026-12-14-caption-translation.md),
median translation time fell from 254 to 89 ms for English → Arabic and from
222 to 93 ms for Arabic → English. Phone performance still needs testing.
In the eight-speaker replay, one mixed-script caption reached the translation
limit. Keep the original visible when wording, numbers or times matter.

[Release notes](docs/releases/0.34.0.md) ·
[Download 31 presets](https://github.com/Sal7one/Hearth/releases/download/v0.34.0/hearth-0.34.0-presets.zip) ·
[SHA-256 checksums](https://github.com/Sal7one/Hearth/releases/download/v0.34.0/SHA256SUMS) ·
[Speaker models](docs/models/cohere-nemotron.md) ·
[Live subtitle setup](docs/screen-reading.md#save-a-live-subtitle-area)

## Screenshots

### Android

<table>
  <tr><th>Home</th><th>Captions over other apps</th><th>Quick access</th></tr>
  <tr>
    <td><a href="docs/screenshots/home.png"><img src="docs/screenshots/home.png" width="230" alt="Hearth Android home with illustrated feature cards" /></a></td>
    <td><a href="docs/screenshots/translation-overlay-transparent.jpg"><img src="docs/screenshots/translation-overlay-transparent.jpg" width="230" alt="Arabic translated captions over a video" /></a></td>
    <td><a href="docs/screenshots/quick-settings.jpg"><img src="docs/screenshots/quick-settings.jpg" width="230" alt="Android Quick Settings tiles for live captions and screen translation" /></a></td>
  </tr>
</table>

[More Android captures and credits](docs/screenshots/README.md). These show earlier releases.

### Speech benchmarks

[Five charts and test notes](docs/benchmarks/2026-12-31-hearth-charts/README.md) ·
[Five-page PDF](docs/benchmarks/2026-12-31-hearth-charts/Hearth-speech-benchmarks.pdf) ·
[All model options and test coverage](docs/benchmarks/2026-12-31-hearth-charts/coverage.csv)

Compare 22 Galaxy S22 Ultra configurations and 20 Windows packages on the same
seven English clips. The charts cover speed, word error, memory and download
size. A separate [five-language pilot](docs/benchmarks/2026-12-31-hearth-charts/05-multilingual-captions.png)
shows how soon translated words appeared on the phone.

[![Android speech recognition speed and word error on a Galaxy S22 Ultra](docs/benchmarks/2026-12-31-hearth-charts/01-android-speed-accuracy.png)](docs/benchmarks/2026-12-31-hearth-charts/README.md)

### Hearth Bench

**[Download Hearth Bench 2.2 for ARM64](https://github.com/Sal7one/Hearth/releases/download/bench-v2.2/hearth-bench-2.2-arm64-v8a.apk)** ·
[Release notes and checksums](https://github.com/Sal7one/Hearth/releases/tag/bench-v2.2)

Bench installs separately from Hearth. It includes 25 speech options across
17 backends. Download just the models you want to measure. The shortest
download among the new tstt options is Conformer Small at 14 MB.

Compare speech engines on your own Android phone. On a Samsung SM-S908E,
Cohere Transcribe 2 Nano processed **55.96 seconds of English audio in 8.74 seconds**
with ARM dot-product instructions, down from 13.88 seconds. All seven transcripts
matched the standard build. This measures processing after warm-up. Live captions
also depend on when the engine starts and finishes each phrase.

<table>
  <tr><th>Home</th><th>Models</th><th>Results</th></tr>
  <tr>
    <td><a href="docs/screenshots/bench/home.png"><img src="docs/screenshots/bench/home.png" width="230" alt="Hearth Bench showing a measured speedup and the Quick, CPU and Full modes" /></a></td>
    <td><a href="docs/screenshots/bench/models.png"><img src="docs/screenshots/bench/models.png" width="230" alt="Speech model picker showing download sizes and installed models" /></a></td>
    <td><a href="docs/screenshots/bench/results.png"><img src="docs/screenshots/bench/results.png" width="230" alt="Processing times and word error rates measured on the Samsung phone" /></a></td>
  </tr>
</table>

[Original Samsung sweep](docs/benchmarks/2026-12-26-samsung-speech.md) ·
[Run Hearth Bench](bench/README.md) ·
[Choose a speech engine](docs/benchmarks/2026-12-26-speech-engines.md)

### Desktop

<table>
  <tr><th>Home</th><th>Typed translation</th></tr>
  <tr>
    <td valign="top"><a href="docs/screenshots/desktop/home.png"><img src="docs/screenshots/desktop/home.png" width="440" alt="Hearth desktop home UI preview" /></a></td>
    <td valign="top"><a href="docs/screenshots/desktop/translate.png"><img src="docs/screenshots/desktop/translate.png" width="440" alt="Hearth desktop typed translation UI preview" /></a></td>
  </tr>
</table>

Desktop UI previews with example state. [Rendering details](docs/screenshots/desktop/README.md).

### Android TV

Actual owner captures from a TCL Smart TV Pro, running Hearth 0.23.10 in Arabic.
[Capture details](docs/screenshots/tv/README.md).

<table>
  <tr><th>Home</th><th>Speech setup</th><th>Overlay editor</th></tr>
  <tr>
    <td><a href="docs/screenshots/tv/tv-home-tcl-0.23.10.png"><img src="docs/screenshots/tv/tv-home-tcl-0.23.10.png" width="290" alt="Hearth Arabic TV dashboard on the owner's TCL" /></a></td>
    <td><a href="docs/screenshots/tv/tv-setup-tcl-0.23.10.png"><img src="docs/screenshots/tv/tv-setup-tcl-0.23.10.png" width="290" alt="Hearth speech, language and voice setup on TCL" /></a></td>
    <td><a href="docs/screenshots/tv/tv-editor-tcl-0.23.10.png"><img src="docs/screenshots/tv/tv-editor-tcl-0.23.10.png" width="290" alt="Hearth caption appearance and placement editor on TCL" /></a></td>
  </tr>
</table>

## Guides

Start with **Easy setup**, choose your speech and translation languages, then open a
feature. Translation and read-aloud are optional. Advanced settings keep engine tuning separate.

| Use Hearth for | Guide |
| --- | --- |
| Local speech on phones, desktop and Quest | [Choose and install Parakeet or Cohere Nano Q8](docs/models/gguf-speech.md) · [Samsung and Windows results](docs/models/gguf-speech.md#what-we-measured) |
| Local transcription and up to eight numbered speakers | [Cohere Transcribe 2 and Nemotron 3](docs/models/cohere-nemotron.md) · Android ARM64 and Apple silicon source builds |
| Live captions, overlays and saved text | [Easy setup](docs/easy-setup.md) · [Quick access](docs/quick-settings.md) · [Caption history](docs/caption-history.md) |
| Websites, apps, images and manga | [Screen translation](docs/screen-reading.md) · [Camera OCR](docs/camera-ocr.md) |
| Local models and cloud / self-hosted services | [Models and sources](docs/model-sources.md) · [Translation choices](docs/translation-choices.md) · [Voices](docs/voices.md) |
| Compare speech models | [Android and Windows charts](docs/benchmarks/2026-12-31-hearth-charts/README.md) · [In-app Model Lab](docs/local-benchmark.md) · [Hearth Bench](bench/README.md) |
| Desktop, OBS and external apps | [Desktop](docs/desktop.md) · [OBS setup](docs/obs-setup.md) · [NVIDIA GPUs](docs/desktop-cuda.md) · [Service for other apps](docs/service-api.md) |
| Android TV | [TV setup and controls](docs/android-abi-support.md) |
| Quest subtitles and language practice | [Live translation](quest/README.md#live-english-to-spanish) · [Room labels and daily practice](quest/README.md#try-a-session) · [Café simulator](quest/showcase/README.md) |

## Build

JDK 17 (JDK 21 for Android 16 tests), Android SDK 36, NDK 27.0.12077973 and CMake 3.22.1.

```sh
./gradlew test :app:compilePlayQaKotlin :app:compileFossQaKotlin
./gradlew :common-jni:externalNativeBuildDebug :app:assemblePlayQa :app:assembleFossQa
python3 scripts/verify-release.py
```

[Android build guide](docs/android-abi-support.md) · [Desktop build guide](docs/desktop.md) ·
[Release guide](docs/releasing.md) · [Contributor instructions](AGENTS.md) ·
[Report a bug](https://github.com/Sal7one/Hearth/issues) · [Changelog](CHANGELOG.md)

Local models run on your device. Cloud stages send input to your chosen provider.
[Privacy](PRIVACY.md) · [Security](SECURITY.md).

Hearth application code uses **Apache-2.0**. The TinyASR speech plugin uses
**GPL-3.0-or-later**. Models, runtimes and screenshot content have their own
terms. See [third-party notices](THIRD_PARTY_NOTICES.md) and the gallery credits.
