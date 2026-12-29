# Installing Hearth on Android

[Download Hearth 0.34.0 for Android](https://github.com/Sal7one/Hearth/releases/tag/v0.34.0) ·
[Build 130 release notes](releases/0.34.0.md)

**Updating from GitHub 0.33.0?** Install 0.34.0 over your current app.
Both versions use the same QA signing certificate. Keep your existing
installation to preserve your history, settings, keys and models.

> **Coming from 0.30.6?** The new release requires a fresh install.
> The old and new APKs use different signing certificates and the same
> package ID. Android blocks an in-place upgrade and a second copy in
> the same profile. Removing the existing installation deletes private
> history, settings, keys and downloaded models.

Keep the old installation if you need data you cannot export. Before
switching, save the exports you need outside the app, retain your model
files and make sure you can retrieve your provider keys. A portable setup
file saves a recipe for configuring the pipeline. It cannot restore the
entire app. [Learn what a setup contains](setup-bundles-and-portable-workflows.md).
If you decide to switch, remove the old app only after saving what you need,
then install 0.34.0 and set up your models and keys again.

Choose **Play ARM64 APK** for most recent phones, including the Galaxy S25 Ultra and
S22 Ultra. Choose the Play universal APK from **Assets** for a supported TV or if
you are unsure which CPU your device uses. For a fully offline phone installation,
choose the corresponding **FOSS** APK and import models from local files.

Play enables model downloads and cloud or self-hosted providers. FOSS has no
network permissions. TVs use cloud speech and translation with installed system
voices, so FOSS cannot provide cloud speech or translation on a TV.

These are release-optimized QA builds for sideloading, signed with a
QA debug certificate. They require Android 9 or later. Device audio
capture requires Android 10 or later.

## Install a fresh copy or a compatible update

Open the downloaded APK and follow Android's installation prompt. If prompted,
allow the browser or file manager you are using to install unknown apps.

The GitHub QA builds share package `com.sal7one.transiber.qa`. Play and FOSS
replace each other. Choose the same edition to keep the same features.

## Use faster local speech on ARM64

In advanced speech settings, choose **Cohere Transcribe 2 (local)** with
**Cohere Transcribe 2.0 Nano Q8**, or **Nemotron 3.5 (local)** with
**Nemotron 3.5 ASR 0.6B**. Use CPU processing. Existing downloads of
these models work with build 130.

Hearth automatically uses the faster CPU instructions (I8MM) when the
phone supports them and enough memory is available. Otherwise it uses
the standard CPU engine. You can keep an existing Vulkan selection for
Cohere. The separate **tstt (experimental)** model uses its own engine.

## Set up TinyASR on a phone

1. Open **Presets → Captions**. Choose the language you will speak and
   select **TinyASR live captions**. TinyASR listens for one language at a time.
2. On **Play**, download the suggested pack. On **FOSS**, follow the
   [offline ZIP instructions](models/tinyasr.md#offline-android-import) to
   import the speech pack and its voice activity detector together.
3. Apply the preset when the model is ready, then start microphone captions.
   Recognition runs on the phone’s CPU and needs no API key.

For English speech with Spanish subtitles, keep **English** as the spoken
language. Use the [English → Spanish setup](setup-bundles-and-portable-workflows.md#tinyasr-presets)
on an ARM64 phone to add local translation. The same guide has Russian,
Chinese and Arabic setups.

## Verify the download

Download `SHA256SUMS` from the same release. Compare the hash of the downloaded
APK against the row for its exact filename using `sha256sum <file.apk>` on Linux,
`shasum -a 256 <file.apk>` on macOS or `Get-FileHash <file.apk> -Algorithm SHA256`
in PowerShell.

Versions 0.33.0 and 0.34.0 share the QA certificate with SHA-256 fingerprint
`c05b62733c0efb7bc0d30808b571674f7f9d964be712a1350256f70e7621c91c`.
The previous 0.30.6 release used
`7a9256582e2627e5b715ef2648373e52d62c512127f40b2aff3ccbcc787d5792`.
