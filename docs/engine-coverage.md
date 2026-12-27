# What Hearth can run

Development branch, 21 December 2026. This page describes selectable paths in source.
Downloadable releases have their own version notes. A preset means the app knows
how to construct a request. It cannot verify an account, language, device or model
until that combination is exercised.

## Choose each stage separately

For example, on Quest+ select **Hearth · Vosk** and **SMaLL-100** to keep a
conversation on the headset. Choose **OpenRouter** for speech and keep SMaLL-100
to send short audio clips for transcription. To send only completed lines, keep
Vosk and select a **Text service**. Reading voice is independent and Live stays
silent. Ask everyone nearby before enabling capture or sharing.

| Build | Speech to text | Translation | Voice output |
| --- | --- | --- | --- |
| Android phone, Play | Local models including [TinyASR](models/tinyasr.md), Vosk and Whisper. OpenAI batch and live, OpenRouter batch, ElevenLabs Scribe streaming. Other streaming adapters include Soniox, Deepgram and AssemblyAI. | Local models including CT2, Google Cloud Translation, Azure, DeepL or LibreTranslate | Installed and local voices. OpenAI, OpenRouter, ElevenLabs, Google Gemini and compatible endpoints |
| Android phone, FOSS | Local, imported models including [TinyASR ZIPs](models/tinyasr.md#offline-android-import) | Local models | Local or installed offline voices |
| Android TV | Local model loading is blocked. Play has network recognition. | Network on Play | Installed voices |
| Quest 3 / 3S offline | Bundled English Vosk in Live builds, optional Meta recognizer where available | SMaLL-100 in Live builds. English to Spanish, Mandarin Chinese, Russian or Arabic | Installed offline voices, subject to headset availability |
| Quest+ | Same, plus OpenAI and OpenRouter clips, or continuous ElevenLabs Scribe | Same, plus the four phone text services | Same, plus OpenAI, OpenRouter Gemini and ElevenLabs for pronunciation and Pip |
| Windows x64 / macOS Apple silicon | Local helpers, including [TinyASR](models/tinyasr.md), Whisper, Vosk and Nemotron where packaged. OpenAI-compatible, OpenRouter and ElevenLabs Scribe use audio windows | Local helpers, OpenAI-compatible or OpenRouter chat completions | Local models, system voices, self-hosted Ming, OpenAI-compatible, OpenRouter Gemini WAV and ElevenLabs |

The Intel Mac build also includes the TinyASR speech backend. Select an explicit
spoken language for TinyASR. A multilingual pack can serve several sessions in
different languages.

Android FOSS and Quest offline lack Internet permission. A cloud connection is
specific to the selected stage. The Android and Quest clients share Scribe
streaming. Desktop accepts live audio but batches it for remote recognition.
ElevenLabs supplies speech and voices here. The translation stage needs another
engine. Quest's chat endpoint is for the tutor. The four Android text APIs have
no dedicated desktop controls.

**Time-sensitive models.** [OpenAI's shutdown schedule](https://developers.openai.com/api/docs/deprecations)
lists January 6, 2027 for the REST speech models used here. Their Realtime
successor needs a different transport. Existing saved chat model IDs stay
unchanged. Check older `gpt-4.1-mini` connections before January 14, 2027.
New desktop translation presets use [GPT-6 Luna](https://developers.openai.com/api/docs/models/gpt-6-luna)
or [its OpenRouter route](https://openrouter.ai/openai/gpt-6-luna). Check account
access, cost and response quality before using a provider.

## What still needs proof or implementation

- A face gives Quest a position for a caption. Face follow does not identify a
  relative or prove who spoke. Multiple-speaker attribution and PC-to-Quest live
  inference remain separate work. The [simulator](../quest/showcase/README.md)
  uses sample data.
- A paired Cohere and Nemotron profile declares up to eight anonymous speaker
  labels. [Windows lacks the required adapter](handoff/quest-3/network-audit.md).
  Quest excludes the optional speech plugins. Nemotron ASR alone supplies no
  speaker labels. The Kotlin/JNI probe checks linkage before opening any weights.
- Platform integration here covers Android and the desktop JVM. There is no
  iOS or browser inference client. Desktop packages native helpers separately.
  A macOS installer, Windows installer, headset tracking, latency, translation
  quality and paid provider calls all need their own checks.
- Host tests use deterministic adapters, loopback HTTP, native fixtures and
  rendered Compose panels. A successful compile cannot establish device support.
  See the [native probe guide](../common-jni/README.md) for the checks at each step.

## Add one engine in a fork

The [Kotlin registry](../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/EngineRegistry.kt)
accepts one recognizer, translator or synthesizer at a time. Here is a complete
offline translator for one word. In an existing host, add `include(runtime)`
inside the builder to retain its other stages.

```kotlin
import com.sal7one.hearth.core.*

val glossary = EngineDescriptor("room.words", "Room glossary",
    PipelineStage.TRANSLATION, EngineKind.LOCAL)

val engines = engineRegistry {
    translate(glossary) { text, _, source, target ->
        require(source == "en" && text == "table")
        mapOf("es" to "mesa", "zh" to "桌子", "ru" to "стол").getValue(target)
    }
}

suspend fun example(): String =
    engines.translate("table", EngineSelection("room.words"), "en", "es")
```

Run the [working session examples](../hearth-core/src/commonTest/kotlin/com/sal7one/hearth/core/EngineRegistryTest.kt)
with `./gradlew -PhearthDesktopOnly=true :hearth-core:desktopTest --tests '*EngineRegistryTest'`.
They combine a local microphone fixture, a fake remote translator and a system
voice, then check cancellation and disabled routes.

1. Pick a stable ID for the stage. Use `recognize`, `translate` or `synthesize`
   with a matching descriptor. The registry rejects duplicate IDs within a
   stage and never substitutes a different engine. Use `available = false`
   and provide `unavailableReason` when a dependency is missing.
2. Use `EngineKind.CLOUD` for remote work. The builder defaults to cloud off.
   Pass `allowCloud = true` only after checking the host edition and the user's
   choice. Keep secrets behind a `CredentialResolver`. Pass only a reference
   in `EngineSelection`. The policy checks declared kinds. It cannot sandbox
   arbitrary code, system services or a falsely labelled plugin.
3. Pass the resulting `PipelineEngines` to `HearthPipeline` with a coroutine
   scope. Rebuild after changing the model or connection policy. Stop and join
   sessions before closing owned resources. A recognition adapter receives
   mono 16 kHz PCM16 or a file, emits revisions with stable IDs and finalizes
   each segment once. Preserve cancellation and surface errors.
4. Add the control to the target host. These are source-level extensions.
   No downloaded code loads automatically. A handler alone does not add
   settings, model installation, playback or credentials to every app.

| To change | Start here |
| --- | --- |
| Shared provider presets and formats | [CloudProvider](../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/providers/CloudProvider.kt) and [SpeechWire](../hearth-core/src/jvmSharedMain/kotlin/com/sal7one/hearth/core/providers/SpeechWire.kt) |
| Phone and Quest+ Android transport | [Shared Android sources](../android-shared/src/main/kotlin/com/sal7one/transiber). Phone compiles these behind its build policy. Quest includes them only in the connected source set. |
| Phone local or remote translator | [TranslationAdapter](../common-jni/src/main/java/com/sal7one/common_jni/translation/TranslationAdapter.kt) and [typed text controller](../app/src/main/java/com/sal7one/transiber/translation/TypedTranslationController.kt). Implement `NetworkCaptionTranslator` for remote work. |
| Quest sensor input, captions or services | [HandsFree](../quest/src/main/java/com/sal7one/hearth/quest/HandsFree.kt), [Plugins](../quest/src/main/java/com/sal7one/hearth/quest/Plugins.kt) and [connected adapters](../quest/src/connected/java/com/sal7one/hearth/quest) |
| Desktop settings, model list or native runtime | [Cloud routes](../desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopCloudRoutes.kt), [desktop engines](../desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopEngines.kt) and [Connections](../desktopApp/README.md) |
| Android NDK and C++ speech backend | [ABI, registry and tests](../common-jni/README.md). Kotlin owns the session. C++ checks the selected device, exported table and pinned revision. |
