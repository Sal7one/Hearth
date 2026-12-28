# Installing Hearth on Android

[Download stable Hearth 0.30.6 for Android](https://github.com/Sal7one/Hearth/releases/tag/v0.30.6).
Build 126 updates 0.30.5 and the 0.30.6 preview (build 125) in place.
Android may block a downgrade to an earlier build.

**Looking for the new presets?** [Android 0.32.0](releases/0.32.0.md) (build 128)
includes Parakeet, Cohere Nano Q8 and TinyASR. An in-place update needs
Hearth’s existing QA key. The stable 0.30.6 APK predates these presets.
Keep your current installation so you can update it in place.

Choose **Play ARM64 APK** for most recent phones, including the Galaxy S25 Ultra and
S22 Ultra. Choose the Play universal APK from **Assets** for a supported TV or if
you are unsure which CPU your device uses. For a fully offline phone installation,
choose the corresponding **FOSS** APK and import models from local files.

Play enables model downloads and cloud or self-hosted providers. FOSS has no
network permissions. TVs use cloud speech and translation with installed system
voices, so FOSS cannot provide cloud speech or translation on a TV.

These are release-optimized QA builds for sideloading, signed with Hearth's
existing QA debug certificate. They require Android 9 or later. Device audio
capture requires Android 10 or later.

## Update an existing installation

Open the downloaded APK and follow Android's installation prompt. If prompted,
allow the browser or file manager you are using to install unknown apps.

Keep the existing app installed and install the new APK over it. The GitHub QA
builds share package `com.sal7one.transiber.qa`. Play and FOSS replace each other.
A compatible update preserves app-private history, settings and model files. An
APK from a different signing key cannot update the QA build. Check the signer
and package before uninstalling, since that removes app-private data.

## Set up TinyASR on a phone with 0.31.0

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

The published QA signing certificate SHA-256 is
`7a9256582e2627e5b715ef2648373e52d62c512127f40b2aff3ccbcc787d5792`.
