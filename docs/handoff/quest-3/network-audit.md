# Six-part review of Hearth's network paths

[Windows handover](../../HANDOVER-WINDOWS-2026-12-21.md) · [Session design](live-protocol.md) · [Quest brief](meta.md)

The source observations below refer to [199ba5e](https://github.com/Sal7one/Hearth/tree/199ba5e182c7fd32a63a021a40c4458548ab0f06).
The changes in the first table are on this branch only. Line numbers in
the review use the release baseline. Android paths start under
[transiber](../../../app/src/main/java/com/sal7one/transiber).
The release APKs do not contain this work.

## What changed on the Mac

| Area | Implementation on this branch | Check first on Windows |
| --- | --- | --- |
| Speech setup | [SpeechEndpoint](../../../app/src/main/java/com/sal7one/transiber/byok/SpeechEndpoint.kt) validates an HTTPS root and scopes encrypted credentials by provider and root. OpenAI live uses its own destination. Save custom server edits explicitly. Public OpenRouter discovery omits credentials. Catalog reads are cancellable and limited to 4 MiB and 15 s. | Change provider, port and path independently. Return to the original server. Confirm no stale request, key reuse across scopes or authenticated redirect. |
| Batch speech | [OpenAiAudioClient](../../../app/src/main/java/com/sal7one/transiber/byok/OpenAiAudioClient.kt) streams multipart bytes from the original WAV into a pooled HTTP client. Redirects and automatic connection retries are disabled. Closing the session cancels active requests. | Check multipart fields, request count, cancellation, non-JSON errors and server keep-alive. This still sends completed clips. |
| Desktop events | [IntegrationJson](../../../desktop-integration/src/main/kotlin/com/sal7one/hearth/integration/IntegrationJson.kt) passes through the optional speaker number without changing the original display text. | Confirm legacy clients show one badge and unlabelled segments omit the field. |
| Streaming speech | [PcmStreamingClient](../../../app/src/main/java/com/sal7one/transiber/byok/PcmStreamingClient.kt) checks Deepgram and AssemblyAI sends, unexpected peer close and a one-second PCM socket backlog. Deliver accepted finals before an error from the same snapshot. | Reject a write and close normally before finish. Exercise final plus error together. |
| Translation | [CaptionTranslationBridge](../../../common-jni/src/main/java/com/sal7one/common_jni/translation/CaptionTranslationBridge.kt) counts queue time against a four-second cloud caption budget and cancels active HTTP on reset. [CloudTextTranslator](../../../app/src/main/java/com/sal7one/transiber/translation/CloudTextTranslator.kt) avoids building every language pair upfront. Responses are decoded once. Provider error bodies stay out of saved conversation errors. | Delay an old result, reset and send a new line. Confirm original captions stay readable on timeout. Typed, OCR and conversation calls retain the 30 s HTTP limit. |
| Voice | [VoicePlayer](../../../app/src/main/java/com/sal7one/transiber/voice/VoicePlayer.kt) binds the selected backend and server to queued speech. The custom client shares a connection pool, decodes off the main thread and starts audio focus at playout. OpenRouter's provider-default choice suppresses voice overrides. | Switch servers with queued lines, stop during download and playback, and check the selected provider's actual audio output. |

**Upgrade note.** Earlier shared speech credentials lack a verifiable
destination. The app keeps the old record until the user removes it. Enter
a key once for each approved speech connection. Existing separately saved
voices retain their own settings. New voice connections require explicit
configuration. The TV setup still offers an explicit combined OpenAI setup.
Custom keyless speech is available only for a selected compatible batch
server. Keep FOSS offline, including discovery and indirect downloads.

## 1. Microphone to subtitles

```mermaid
flowchart TD
    M["Android capture · PCM16 mono at 16 kHz"] --> Q["CaptionAudioQueue"]
    Q --> D{"Speech connection"}
    D -->|Streaming adapter| S["WebSocket · interim and final events"]
    D -->|OpenRouter or custom batch| B["UtteranceBuffer · silence or window limit"]
    B --> R["WAV upload · one response"]
    R --> F["Completed caption"]
    S -->|Final| F
    S -->|Interim| P["Replace current partial"]
    F --> X{"Selected route"}
    X -->|Text translator| T["Translate a completed turn"]
    X -->|Original or integrated| L["Update caption"]
    T --> L
    L --> V["Optional read aloud"]
```

- `caption/CaptionCaptureService.kt:146–165,227–245` reads 800 samples
  per 50 ms. `CaptionAudioQueue.kt:11–36` bounds pending samples to
  one second. `CaptionEngineController.kt:406–418,819–866` can discard
  input during engine startup. Signal ready before recording for Quest.
- `CaptionEngineController.kt:638–746` selects Soniox, ElevenLabs,
  Deepgram, OpenAI or AssemblyAI stream adapters. The cloud result loop
  polled at roughly 100 ms. This branch wakes on changes for both
  streaming and batch cloud speech. Only wakeups coalesce. A one-second
  refresh also covers interrupted waits during reset.
- `byok/RemoteWhisperEngine.kt:50–94,108–138,168–174` and
  `UtteranceBuffer.kt:19,48–51` use 650 ms silence or a 4 s window, a
  two-slot queue and serialized WAV requests. Batch has no partials.
  Overload discards queued audio with a notice. A flush enqueues the
  tail without awaiting its response. Retain privacy Stop and add a
  separate, bounded Finish that acknowledges the final accepted sample.
- `byok/OpenAiAudioClient.kt:27–38,58–99` uses multipart transcription
  or English audio translation. `caption/CaptionTranslationRoute.kt:15–30`
  can select a direct English task or an English pivot for Arabic.
  This branch refuses that task for OpenRouter, Ming and incompatible
  official OpenAI models before dispatch. Select an explicit text translator
  and supported spoken language. Other custom servers still require
  capability verification for direct audio translation.

## 2. Text, OCR and conversation translation

`translation/CloudTranslationProtocol.kt:14–24,79–138` implements Google,
Azure, DeepL and LibreTranslate. Self-hosted LibreTranslate uses
`GET /languages` and `POST /translate`, with directed pairs and one text
per request. Other adapters can send up to eight texts within the contract's
5,000-character bound. Preserve order, empty-result errors and exact pair
validation. Android has no OpenRouter text adapter in this branch.

`CaptionTranslationBridge.kt:59–110` processes finals serially. Keep the
native worker lifetime separate from an individual cloud request. Compare
preparation, queue and inference durations separately. A four-second budget
can produce more untranslated lines on slow links. Measure before tuning.

`translation/TypedTranslationController.kt:36–73` suppresses stale output.
Cancel obsolete calls promptly on edits. `ocr/CameraOcrController.kt:114–182,313–316`
already guards crop and translation revisions. Use its invalidation pattern
for one selection at a time. `conversation/ConversationController.kt:169–205`
waits for turn end and recognition shutdown. Preserve turn-taking semantics
while moving reusable connection setup outside that wait.

## 3. Read-aloud and local voice servers

`caption/CaptionEngineController.kt:1279–1319` calls
`caption/CaptionSpeaker.kt:25–40`. Track the two destinations separately.

- **Cloud voice.** `byok/CloudTtsSpeaker.kt:71–109` and
  `CloudVoiceClient.kt:21–57` wait for an entire response, write a temporary
  file and play it. `CaptionSpeechQueue.kt:18–48` allows one active and
  three waiting. Add utterance expiry and bounded incremental playback
  only where the adapter provides a verified format and sample rate.
- **Shared custom voice.** `voice/RemoteVoiceProtocol.kt` uses
  `GET /capabilities` and `POST /speech`. The [Python server](../../../scripts/voice/hearth_voice_server.py#L229-L294)
  accepts up to 300 characters per part and returns complete WAVs.
  It serializes inference and can return 429. A disconnected client does
  not necessarily stop inference. Connection reuse depends on keep-alive.
  Give the PC worker a real cancel operation before retrying synthesis.

Time speech settlement separately from first audible playback. In local
sentence context the optional voice path can wait up to 1.2 s for a join.
Never speak partials or replay an earlier translation after a correction.

## 4. Windows service and local bridge

[ServiceHttp](../../../desktop-service/src/main/kotlin/com/sal7one/hearth/desktop/service/ServiceHttp.kt#L40-L105)
binds loopback. [ServiceRoutes](../../../desktop-service/src/main/kotlin/com/sal7one/hearth/desktop/service/ServiceRoutes.kt#L36-L69)
offers saved local routes and system voices. [ServiceJobs](../../../desktop-service/src/main/kotlin/com/sal7one/hearth/desktop/service/ServiceJobs.kt#L91-L169)
admits one job, including time waiting for input. The worker takes an audio
file or text, then produces terminal outputs. Preserve cancel, release and
forget. Check the four [existing operations](../../service-api.md) through
the bridge. The private bridge review found no live speech transport on
either inspected line. Check its private handover for installation details.

The [integration host](../../../desktop-integration/README.md) already has
`POST /v1/streams`, sequential PCM `PUT` requests up to 200 ms per frame,
eight queued frames, 429 on pressure, a 120 s cap, finish, session
cancellation and event-stream resync. It uses the current app setup, which
can include a paid provider. Reuse mechanics behind restricted saved routes.
Its event cursor cannot deduplicate an ambiguously accepted input frame.

[HearthPipeline](../../../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/HearthPipeline.kt#L92-L188)
serializes translation and voice behind eight queued finals. It renders
speaker numbers into strings and publishes replaceable snapshots. A
live bridge needs independent playout, typed speakers, explicit gaps
and acknowledged finals. Validate warm handles directly. A historical
residency record cannot prove that the next STT call avoids a reload.

## 5. Spatial work and heat

`runtime/LocalWorkGate.kt:8–17`, `CaptionCaptureService.kt:133–165` and
`CameraOcrController.kt:45–48,99–109` take an exclusive lease even when
some stages are remote. Preserve that gate for native work until close
completes. Give remote audio and one-shot word requests distinct ownership.
The [desktop PaddleOCR reader](../../../desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopMangaOcr.kt#L83-L116)
can return text, confidence and boxes for an installed profile. It cannot
name a plain object. The [Meta brief](meta.md) keeps labels useful without
camera permission, automatic identification or background image requests.

## 6. Other adapters and the Windows speaker gap

- [DesktopCloud](../../../desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopCloud.kt#L26-L175)
  posts multipart STT, chat completions in serial 2,000-character text
  chunks, and full WAV synthesis. It appends operations to a versioned API
  root. For OpenRouter use `https://openrouter.ai/api/v1`. Bare hosts get
  `/v1`. The headless service excludes these cloud routes.
- [DesktopSpeechWindows](../../../desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopSpeechWindows.kt#L15-L87)
  keeps 200 ms pre-roll and normally flushes after 250 ms voiced plus
  600 ms silence, or at a 4 s live limit. A streaming input may still
  yield final-only recognition. Measure windowing separately from inference.
- [DesktopCohere](../../../desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopCohere.kt#L18-L92)
  contains a timed, numbered-speaker path. The
  [Windows native build](../../../scripts/desktop/build-native.py#L758-L775)
  excludes its `transcribe_cpp` backend. Nemotron CUDA ASR alone does
  not supply eight-speaker labels. Port and verify the native exports,
  DLL dependencies, declared language, model pair, packaging and real
  multi-speaker output before advertising this capability on Windows.
- The [Ming adapter](../../../scripts/ming/hearth_ming_speech_server.py#L155-L179)
  exposes `/v1/models` and `/v1/audio/transcriptions`. It accepts short
  English or Chinese PCM WAVs up to 30 seconds and rejects concurrent work.
  Use the separate translation and voice paths.

## OpenRouter check · 21 December 2026

Public catalog GETs returned 40 [transcription entries](https://openrouter.ai/api/v1/models?output_modalities=transcription)
and 51 [speech entries](https://openrouter.ai/api/v1/models?output_modalities=speech).
The configured `nvidia/nemotron-3.5-asr-streaming-multilingual-0.6b`
and `google/gemini-3.8-flash-lite-tts` were present. Counts can change.
No authenticated calls, audio, text generation or paid inference were used.

| Operation | Decision |
| --- | --- |
| [Transcription](https://openrouter.ai/docs/guides/overview/multimodal/stt) | Keep compatible multipart `/api/v1/audio/transcriptions` for clips. A model name containing “streaming” does not change this request into a stream. |
| [Realtime alpha](https://openrouter.ai/docs/guides/overview/multimodal/realtime) | Build a separate optional adapter. Check the account's `/api/alpha/realtime/models` and endpoint event schema. Scribe uses its native frames. Close idle sessions because billing can include silence. |
| [Text routing](https://openrouter.ai/courses/control-routing/provider-selection) | With explicit approval, compare a dedicated text model against local QuickMT on the same sentences. Restrict allowed providers and fallback, validate account retention controls and cap spend. Measure full usable translation, not first token alone. |
| [TTS](https://openrouter.ai/docs/guides/overview/multimodal/tts) | Android requests mono PCM for Gemini and wraps it as WAV, defaulting to 24 kHz if no rate is given. Other models request MP3. Check actual format, provider-default voice and language before enabling a preset. |

### Regression cases to carry forward

Use the existing fixtures to guide the next review. `OpenAiAudioClientTest`, `SpeechEndpointTest`,
`PcmStreamingClientTest`, `StreamingCloudEngineTest` and
`CaptionTranslationRouteTest` cover the speech boundary. Follow
`CloudCaptionBridgeTest`, `CaptionTranslationBridgeTest`,
`TranslationHttpTransportTest` and `CloudTranslationProtocolTest` for text.
Use `CloudVoiceProtocolTest`, `RemoteVoiceClientTest` and
`CaptionSpeechQueueTest` for voice. On PC start with
`DesktopIntegrationServerTest`, `DesktopServiceHostTest`, `HearthPipelineTest`
and `DesktopSpeechWindowsTest`. These names identify code to inspect.
This handover records no passing runtime test results.
