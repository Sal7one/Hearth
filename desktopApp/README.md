# Hearth desktop

For Windows x64, Apple silicon and Intel Macs, see the
[installation and first caption guide](../docs/desktop.md#try-local-captions).
Desktop 1.1.0 adds [Telegram TinyASR](../docs/models/tinyasr.md) and the
**Spanish captions** preset. Choose one spoken language per session.

Compose Multiplatform desktop UI, sharing the `hearth-core` pipeline with separate
desktop runtime, persistence and loopback-integration adapters. Android remains an
independent application target.

```sh
./gradlew -PhearthDesktopOnly=true :desktopApp:desktopTest :desktopApp:run
./gradlew -PhearthDesktopOnly=true :desktopApp:packageDmg             # macOS host
./gradlew -PhearthDesktopOnly=true :desktopApp:packageMsi :desktopApp:packageExe  # Windows host
```

Use JDK 17 for compilation and a full JDK 21 for packaging. Run installer tasks
on a host matching the target operating system and CPU architecture.
The packaging JDK is selected independently of Android Studio's Gradle
daemon runtime. Override it with `-PhearthDesktopJavaHome=/path/to/full-jdk` if needed.
`-PhearthDesktopVersion=1.1.0` supplies the three-part installer version. Desktop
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

## OpenRouter and OpenAI-compatible connections

Choose recognition, translation and read aloud independently in **Connections**.
For example, choose **OpenRouter transcription**, **OpenRouter translation**,
English input and Spanish output. Leave read aloud off for silent captions.
Microphone audio goes to the selected transcription service in short clips.
Translation sends text and read aloud sends the selected original or translated
lines. Get consent for nearby voices and review provider costs and retention.

* OpenRouter uses fixed URLs at `openrouter.ai`. Choose **Secure store** and
  save a key per stage, or select `env:OPENROUTER_API_KEY` for each stage that
  should use it. Save the connection. An unset or invalid key stops the request.
  Reconnect after importing a setup. A saved reference alone does not verify a key.
* [Transcription](https://openrouter.ai/docs/guides/overview/multimodal/stt)
  defaults to `openai/whisper-large-v3-turbo` and sends 16 kHz mono WAV.
  [Translation](https://openrouter.ai/docs/api/reference/chat-completion)
  accepts a chat model ID and defaults to [`openai/gpt-6-luna`](https://openrouter.ai/openai/gpt-6-luna).
  OpenAI uses [`gpt-6-luna`](https://developers.openai.com/api/docs/models/gpt-6-luna).
  Check saved connections before [older models retire](https://developers.openai.com/api/docs/deprecations).
  The REST OpenAI voice choices retire January 6, 2027. Use a local voice
  or choose another provider after that date.
* [OpenRouter read aloud](https://openrouter.ai/docs/guides/overview/multimodal/tts)
  offers Gemini TTS because desktop playback requires WAV. It defaults to
  `google/gemini-3.8-flash-lite-tts` and Kore. Change the voice in **Voices**.
* The OpenAI-compatible entries accept a custom HTTPS service or loopback
  server. Use a dedicated credential name for each server. The environment
  reference `env:OPENAI_API_KEY` is reserved for the OpenAI host. Choose a
  built-in OpenAI voice or supply your server's voice ID in **Voices**.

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
