# Hearth desktop

Compose Multiplatform desktop UI, sharing the `hearth-core` pipeline with separate
desktop runtime, persistence and loopback-integration adapters. Android remains an
independent application target.

```sh
./gradlew -PhearthDesktopOnly=true :desktopApp:desktopTest :desktopApp:run
./gradlew -PhearthDesktopOnly=true :desktopApp:packageDmg             # macOS host
./gradlew -PhearthDesktopOnly=true :desktopApp:packageMsi :desktopApp:packageExe  # Windows host
```

Use JDK 17 (the pinned Gradle wrapper supports this build toolchain). Installer tasks run on their matching operating system;
configuring Windows formats on macOS does not build or validate Windows packages.
Packaging uses the full JDK 17 toolchain, independently of Android Studio's Gradle
daemon runtime. Override it with `-PhearthDesktopJavaHome=/path/to/full-jdk` if needed.
`-PhearthDesktopVersion=1.0.0` supplies the three-part installer version. Desktop
installer versions are independent of Android; macOS requires a nonzero major.
Signing/notarization and Windows signing require the owner's separate identities.
The macOS native bundle requires macOS 13.3 or later and a matching CPU architecture.

The app reads PCM16 WAV directly and other audio/video through the platform media
adapter (AVFoundation on macOS, Media Foundation on Windows); missing adapters or
unsupported codecs produce visible errors. It supports explicit microphone recording,
typed text, independent recognition/translation/voice selections, final transcript
export, generated-WAV playback and a floating caption window. Runtime errors and
unavailable native adapters remain visible. Models and credentials are separate
from installers; importing a model does not silently activate a pipeline stage.
An explicit setup import reconnects matching, fully verified installed catalog models;
missing models and provider credentials still require configuration.

## ElevenLabs speech and voices

1. In **Connections**, choose **ElevenLabs Scribe** for transcription,
   **ElevenLabs speech** for reading aloud, or both. Choose a model and
   credential source for each stage, then save. **Secure store** gives each
   stage its own key slot. Use **Save key** for each, or choose
   `env:ELEVENLABS_API_KEY` if the app already has that environment variable.
   The endpoint is fixed to `api.elevenlabs.io`. Reconnect after importing a setup.
2. [Scribe](https://elevenlabs.io/docs/api-reference/speech-to-text/convert)
   uses `scribe_v3` by default and also supports `scribe_v2`. It sends short
   microphone clips or successive file sections for transcription. Each
   response produces a completed line. Choose English explicitly when
   translating locally into Spanish. Translation remains a separate stage.
3. For [speech synthesis](https://elevenlabs.io/docs/api-reference/text-to-speech/convert),
   open **Voices**. Paste the ID of a voice available to your account from
   **My Voices**, then choose **Save voice** and select original or translated
   text. Hearth requests a 24 kHz WAV. The default model is `eleven_flash_v2_5`.
   The other choices are `eleven_v4`, `eleven_v3` and `eleven_multilingual_v2`.

Audio clips may include nearby voices. Get everyone’s consent before starting.
Read aloud sends text to ElevenLabs. Provider charges and retention policies apply.

The local integration server starts only after the user chooses Start. Its OBS
URL has a read-only overlay capability, separate from the explicitly copied API
bearer token. Neither reveals provider credentials.

Packaging follows the [official Compose desktop distribution guide](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html).

Native build instructions, platform coverage and module ownership: [desktop guide](../docs/desktop.md).
