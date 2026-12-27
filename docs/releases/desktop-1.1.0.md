# Hearth Desktop 1.1.0 · Live captions with Telegram TinyASR

Watch words appear as someone speaks. TinyASR runs on your CPU and keeps
listening between phrases. Pick one of 38 language packs. After the download,
local captions work offline without a speech API key.

## Download

| Computer | Installer |
| --- | --- |
| Windows 10 or 11, x64 | [MSI](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/hearth-1.1.0-windows-x64.msi) or [EXE](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/hearth-1.1.0-windows-x64.exe) |
| Mac with Apple silicon, macOS 13.3+ | [ARM64 DMG](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/hearth-1.1.0-macos-arm64.dmg) |
| Mac with Intel processor, macOS 13.3+ | [x64 DMG](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/hearth-1.1.0-macos-x64.dmg) |

Quit Hearth before updating. On Windows, install either the MSI or EXE. Both contain
the same app. On Mac, check **About This Mac** for your chip, then drag Hearth to
Applications. These Windows installers are unsigned and the Mac apps are not
notarized. Check the [SHA-256 hashes](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/SHA256SUMS)
before opening a download. Model weights are separate.

## Your first conversation

1. To caption **spoken Spanish**, open **Presets → Spanish captions**.
   Install the English, Spanish, Italian and Portuguese pack (32.6 MiB including
   speech detection). For another language, search **Models** for **TinyASR**,
   install a pack and select **Use**.
2. Choose the spoken language. Try Russian, Arabic with a dialect choice, or
   Chinese with Simplified or Traditional output. The 94 choices include
   scripts and dialects. Select one language per session.
3. In **Captions**, choose your microphone or the audio playing on your
   computer. Start listening. Drafts update until the line is final.

To **read Spanish while someone speaks English**, set speech to English and
add a translator with Spanish output. A local translator keeps text on the
computer. An online translator sends the completed text to that provider.
Read-aloud is optional. TinyASR does not assign speaker names or numbers.

## What we checked

The [desktop build and test run](https://github.com/Sal7one/Hearth/actions/runs/52122632524)
passed on Windows and both Mac architectures. All three packaged launchers
loaded TinyASR. The Mac checks ran without speech models. The Windows
installers were built locally from the same commit to include Nemotron CUDA.

The Windows runtime opened all 100 pack and language combinations. Four tests
used real English, Russian, Arabic and Simplified Chinese recordings. Live and
file transcription produced matching final text for each clip. The other 96
checked session handling with silence. These checks establish neither recognition
accuracy across languages nor a speed advantage on your hardware.

In a separate Nemotron 3.5 test on an RTX 5070, CPU and GPU produced
the same transcript for a ten-second English clip.
The first GPU run took longer while the driver prepared the kernels.

The download includes a [build record](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/DESKTOP-BUILD-PROVENANCE.json)
and [TinyASR plugin source with locked dependencies](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/tinyasr-corresponding-source.zip).
See the [model guide](https://github.com/Sal7one/Hearth/blob/desktop-v1.1.0/docs/models/tinyasr.md),
[third-party notices](https://github.com/Sal7one/Hearth/blob/desktop-v1.1.0/THIRD_PARTY_NOTICES.md)
and [privacy policy](https://github.com/Sal7one/Hearth/blob/desktop-v1.1.0/PRIVACY.md).

[Android downloads](https://github.com/Sal7one/Hearth/releases/tag/v0.30.6)
and [Quest downloads](https://github.com/Sal7one/Hearth/releases/tag/quest-v0.6.0)
remain separate. Neither of those versions includes TinyASR.
