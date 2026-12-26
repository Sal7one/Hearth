# Utilities and consumers

`SettingsStagePolicy` is consumed by the settings pipeline cards to choose valid
direct destinations. Its tests cover cloud-only TV speech/translation, device
voices, unavailable TV OCR and FOSS settings restored from a cloud choice.
`TranslatorChoiceVisibility` is consumed by the shared feature/overlay translator
picker. Host tests ensure the default view keeps installed and missing-current
choices repairable, hides uninstalled alternatives until requested, and combines
language/name search without bypassing that availability policy.

## Model expansion and reusable article speech foundation

`hearth-tts` exposes the network-free `SpeechEngine` contract, strict
`SpeechVoices.resolve`, bounded `PcmAudio`, lazy `ArticleText` splitting and
`ArticleReader` lifecycle. Its production consumer is `VoicePlayer` through the
Supertonic adapter inside the single `:hearth-tts` module. `ArticleReaderTest` covers Arabic/supplementary
Unicode preservation, strict gender/fallback, sequential reuse, concurrent
ownership, real/empty inference failures, bounded backpressure, borrowed PCM
copying and cancellation/close while a full channel blocks the producer. Cleanup
cancels the owned channel before awaiting native completion; engine destruction
stays on the owning worker. New model adapters remain separate implementation
tasks in [the handoff](handoff/README.md).

`LocalModelPolicy` is consumed by app speech/translation/TTS opens, model
downloads/imports, portable setups, OCR, benchmarks and local model screens.
`LocalModelPolicyTest` checks actionable failures; `TvLocalModelBoundariesTest`
uses actual TV contexts to reject stale translator snapshots, transfer/retry,
installation and registry imports before file/network work. Android system TTS
and the standalone SDK are distinct from Hearth's downloaded-model TV policy.

`CaptionPresentation` is consumed by phone captions, TV subtitles and held-history
copying. It strictly selects source/translation text using immutable published
provenance and filters visible finals before applying history limits. Translation
only hides source text by default; the saved **Show original while translating**
choice temporarily shows actual source text until that line has a translation.
`CaptionPresentationTest` covers opt-in/off behavior, pending/blank translations,
replacement on arrival, direct target output, hidden English intermediates,
partial visibility, independent provider runs, held copy and captions-only
preference compatibility. `TvCaptionPresentationTest` covers stable translated
subtitles by default and temporary source replacement when enabled.
`CaptionControllerProvenanceTest` exercises real final,
partial and atomic publication methods across every route without loading models
or making network requests; raw strings and independent provider runs remain intact.

`scripts/apk_delivery.py` is consumed by the release artifact verifier. Its host
tests reject unsigned or damaged signatures, stale versions, wrong package IDs
and malformed manifest identities; only the explicit internal signing-preparation
path accepts an unsigned input. Actual QA artifacts also pass Android `apksigner`
verification before delivery.

`ModelSearch` is consumed by the speech, translation, OCR and voice explorers and
their compact option pickers. Search requires every query word, accepts native,
English and all three app UI language names plus common language aliases, and folds accents
and Arabic vowel marks. Short language codes match complete words so `ar` does
not match an unrelated `large` model. `ModelSearchTest` exercises multi-field
queries, accents, native scripts, aliases and short-code collisions;
`SpeechBrowserPresentationTest` verifies precision queries preserve all options
on one checkpoint card while Installed requires the matching precision to exist.
`ModelSourceUrls` is consumed by the shared model-source buttons. Its host tests
reject non-HTTPS URLs and embedded credentials and confirm pinned Hugging Face
download URLs open readable artifact pages. Browser delegation remains Play-only;
FOSS displays selectable source attribution and expandable, selectable pinned-file
and license URLs without opening a network application.

`SttPcmInput` is the caption controller's capability-driven PCM adapter. Optional
`DirectPcmSttEngine` and `CancellableSttEngine` contracts separate input memory and
per-instance cancellation from model identity without changing JNI signatures.
Its host tests use same-identity fake engines to exercise direct/fallback routes,
sample/endian/metadata preservation, buffer reuse and unmodified error outcomes.
`CaptionAudioQueue` is the legacy/cloud caption ingress consumer's bounded,
sample-counted queue; its host tests block inference to verify that in-flight
audio stays within budget, overload is visible, and source-end drain differs
from cancellation. See [pipeline ownership](pipeline-ownership.md#capability-driven-pcm-and-native-failures)
and the [engine comparison](voicestudio-engine-comparison.md).

`VoiceText.chunks` is consumed by `VoicePlayer` for Android, native Supertonic and
self-hosted read-aloud. It prefers sentence/clause boundaries, guards common
abbreviations and numeric/domain dots, and rebalances short punctuation tails
without exceeding the existing 180/300-character engine limits. `VoiceTextTest`
reproduces the old decimal, Arabic-clause and quote-tail failures and checks
mixed-script content preservation and surrogate boundaries across several
limits. This is Kotlin input preparation; no native/public binding or model
format changes. See [VoiceStudio research](voicestudio-research.md).

## Hearth 0.12.0 reading additions

- `OcrEngine` is consumed by CameraOcrController with Paddle and Japanese native implementations.
- `ReadingSelection` maps the DrawOcrRegion UI through fitted-image letterboxing;
  host tests cover clipping, reversed bounds, tiny/non-finite selections and model completeness.
- `OcrTokens` is the JapaneseOcr native-output consumer; tests reject invalid vocabulary
  IDs and Unicode values and preserve supplementary characters.
- `japanese_geometry.h` character suppression is consumed by native Meiki recognition;
  ASan/UBSan checks cover duplicate predictions and invalid intervals/code points.
- Explicit captured-text observations retry even if previous identical OCR was committed;
  the CameraOcrController consumer and OcrPolicyTest cover the manual/live distinction.

Extracted from Hearth at 978382d. Keep utility logic independent of Android when practical, with a real consumer and host tests. Preserve error messages and validate at trust boundaries. Never report unsuccessful inference or downloads as success.

- SpeechModelPackage + ModelIntegrity: bounded import, path containment, SHA-256 checks; consumers LocalSpeechModels / ModelRegistry; copied host tests.
- LiveSpeechProcessor + SpeechSession: bounded PCM queue and native session ownership; consumer CaptionEngineController; copied lifecycle tests.
- CaptionReading / OverlayGeometry / transcript helpers / SpeechModelCatalog / Pcm16Resampler: production caption and cloud consumers; copied host tests.
- DownloadSpec: HTTPS URL and basename validation for system download requests; consumer FileDownloads.enqueue; DownloadSpecTest covers path traversal, credentials, invalid URLs, unique filenames and contained public download paths. FileDownloads consumes this destination policy and installs completed translation downloads through the same verified LocalTranslationModels import used by the file picker.

Network features require ByokPolicy.FEATURE_BYOK; the foss APK has no network permissions and does not delegate downloads to the system. JNI package names remain stable for native bindings. Device checks belong to the owner.

SpeechRuntime.open reports deterministic verification/create stages through an optional callback; CaptionEngineController persists these via CaptionDiagnostics for owner crash reports. No audio or credentials enter the report. Existing native-handle ownership tests also cover failure after allocation.

VoskApi is the VoskEngine consumer's process-lifetime, RTLD_LOCAL C-function loader. It keeps the legacy Vosk static C++ runtime out of common JNI's dependency scope. Its host fixture checks local symbol visibility, calls, and verbatim loader errors; APK verification rejects a direct libvosk dependency.

TranslationCatalog declares pinned model identities/directions and prompts; LocalTranslationSetup and LocalTranslationSession consume it. Catalog tests cover supported pairs, unknown codes, aliases and input limits. LocalTranslationModels reuses ModelIntegrity for verified atomic GGUF import, with corrupt/partial import coverage. CaptionTranslationBridge is the final-only bounded queue used by CaptionEngineController; host tests cover stable IDs, overload, unknown/unsupported languages, stale output, cancellation during load and cancellation during inference. LocalTranslationSession implements the existing SpeechTextTranslator contract; its JNI runtime uses LeaseRegistry for cancel-before-retire ownership. See local-translation.md.

OverlayGeometry.overlayHeightPx is consumed by CaptionOverlayController. Host tests cover legacy-size migration, explicit sizing independent of the old percentage, tiny/rotated viewport bounds and persisted height without changing transcription mode.

LanguageCatalog provides display/search/RTL metadata to the shared app and overlay
language pickers; host tests cover native names, accent-insensitive search, locale
independence and model coverage. CaptionLanguages consumes existing speech and
translation capabilities in the picker and CaptionEngineController; host tests cover
supported native hints, Auto-only/fixed adapters, cloud mode differences, target
persistence/migration and temporary overlay sizing. See language-pickers.md to extend.

placeTapThroughHandle is consumed by CaptionOverlayController's independent recovery
window. Host checks cover placement outside caption text and reachability at screen
edges, full-screen and tiny/rotated viewports. The same controller owns both windows
and removes the handle on restore/hide/stop; the existing service provides notification
recovery. See validation-v9.md for the verified tap/drag/notification/restart sequence.

Version 0.4.2: SpeechCapabilities exposes SpeechSourceLanguage records consumed by
CaptionLanguages and both UI surfaces. whisperVocabulary reads eight header bytes
for the selected local weights; tests cover English-only/multilingual/Cantonese,
renamed weights, invalid magic and truncation. Qwen's native qwenLanguageName maps
validated ISO codes to the prompt's language names; SpeechConfig and Qwen's decoder
consume it, with native host checks. SpeechRuntime forwards the selected code.
LiveSpeechProcessor.reset is consumed by Clear captions: a serialized reset command
suppresses old in-flight/queued results and keeps weights loaded. Host tests cover
reset during inference, discarded queued PCM, zero-based new audio, repeated reset
and Stop during reset with exactly-once release.

Version 0.5.0: EndpointBudget is consumed by the native Nemotron session to request
an endpoint during uninterrupted speech. Native host checks cover silence, natural
final/reset and decoded-sample limits. CaptionTranslationBridge prepares once and
excludes startup loading from queue expiry; its tests exercise captions arriving
while load takes longer than the age cap. SonioxTranscript feeds StructuredCaptionClient
with independently revised source/translation runs; tests cover interim replacement,
final grouping and endpoint flush. ScribeEvent feeds ElevenLabsStreamingClient;
fixtures cover revised partials, timestamp-event deduplication and verbatim errors.
CaptionLanguages/CaptionTranslationRoute regression tests cover forced Russian,
fixed English and cloud direct-translation precedence. Moonshine uses the existing
verified manifest/import utilities with Kotlin and Python missing-role/file checks.

Version 0.5.1: ModelSources is consumed by ModelSourcePanel in the simple model
library and advanced setup. Catalog tests require source/install information for
every native profile, validate direct-download inputs with DownloadSpec, and prevent
the custom Qwen 1.7B / cloud paths from claiming ready-made downloads.

Version 0.6.0: PublisherSpeechPackage is consumed by LocalSpeechModels and the
foreground downloader. It streams pinned publisher archives into the existing
ModelIntegrity staging sink, validates raw size/digest, rejects links, traversal,
duplicate/foreign paths and injected metadata, and runs SpeechModelPackage.verify
before publication. Host fixtures cover those rejection paths, cancellation,
missing assets and raw GGUF. SpeechDownloads supplies exact catalog artifacts.
Downloads write directly through MediaStore or the user's persisted SAF tree;
no temporary private copy/export is used for original downloads.

## Hearth 0.7.0 additions

- `BenchmarkAudio` / `BenchmarkMetrics`: production benchmark runner and UI; host tests cover bounded WAV parsing, downmix/resampling and comparable timing arithmetic.
- `LocalWorkGate`: caption service, conversation and benchmark prevent overlapping native workloads; host test verifies rejection and stale lease safety.
- `CaptionDrainPolicy`: controller Stop preserves buffered finals and pending translations; host tests cover prior silence, late translation and hard timeout.
- `CaptionTranslationBridge.reset`: Clear keeps loaded weights while invalidating old work; host tests cover queued/in-flight resets, load races and stale failures.
- `ConversationData` stable-ID updates, restart interruption and export are consumed by conversation controller/store/screen, with host coverage.

## Hearth 0.8.0 additions

- `CloudTranslationProtocol` / `CloudTranslationLanguages`: production cloud conversation
  adapter and capability-driven pickers; host tests verify provider request contracts,
  authentication, language aliases/directions, unsafe URL rejection and actual errors.
- `TranslationHttpTransport`: discovery and conversation translation consumer; host tests
  verify the offline gate, status/body preservation, credential redaction, blocked
  redirects, coroutine cancellation/closed ownership and bounded response size.
- `FaceToFacePanel` is a presentation-only consumer of the existing conversation state,
  with no new microphone, persistence or native ownership path.

## Hearth 0.9.0 additions

- `OcrCatalog` / `OcrModels`: camera setup and foreground download installation;
  tests cover pinned identities, actual language groups, invalid import preserving
  the installed file, and cancelled staging cleanup. Runtime open rechecks hashes.
- `OcrStability` / `OcrText`: camera pipeline consumers; tests cover live settling,
  blank/reset transitions, immediate capture and Arabic ordering/number preservation.
- `ocr_geometry.h`: production native detector/CTC consumer; ASan/UBSan host checks
  cover expansion, clipping, noise rejection and CTC repeat/blank semantics.
  `PaddleOcr` additionally consumes the shared, host-tested lease registry.
- `paddle_input.h` provides native PaddleOCR preprocessing on Android and desktop.
  The OCR host suite compares reused buffers, padding, clipped edges and channel
  values with the scalar implementation.

## Hearth 0.10.0 additions

- `VoiceText`: production Supertonic tokenizer input and read-aloud chunking; host
  tests cover Arabic/NFKD, unsupported text/languages and surrogate-safe boundaries.
- `PcmWave`: remote TTS and benchmark audio consumers; tests cover sample rates,
  signed stereo downmix, malformed headers, bounds and existing benchmark behavior.
- `VoiceModels`/`VoiceCatalog`: actual download/import and native load consumers;
  pinned SHA/size, invalid/cancelled/unsafe ZIP imports and no partial-ready state.
- `RemoteVoiceProtocol`/`RemoteVoiceClient`: setup discovery and shared player;
  tests cover capability checks, credentials, offline gate, redirects, actual
  errors/redaction, size bounds and cancellation/closed ownership.
- `TypedTranslationController`: typing page consumer; tests drive the production
  scheduler through debounce, conflation, in-flight stale output, background/resume,
  model closure, local workload lease and original error propagation.
- `voice_bounds.h`: native Supertonic consumer; sanitizer host checks cover invalid
  tokens/styles/speed/steps/duration and latent/audio length geometry. The JNI adapter
  also consumes the existing tested lease registry.

Version 0.10.1: `VoiceSelection` is consumed by settings, shared manual playback
and caption Custom default. Host tests cover independent Android/custom/default
routing, existing selection migration, model changes and rejection of unconfigured
or offline-inaccessible custom engines. `ReadAloudButtons` reuses this selection
across typed text, camera, conversation/history/presentation and voice preview.

Version 0.11.0: `AppNavigation` is consumed by MainActivity's five bottom tabs.
Host tests cover independent nested paths, reselect/back, all existing deep links,
loop-free model/download navigation and saved-state restoration/validation.

## Screen reading

`ReadingTrigger` and `ReadingMotion` are consumed by `ReadingOverlayService`. `ReadingTriggerTest` covers settling, rate limits, retired scroll-mode migration, unknown-mode safety, reset; `ReadingMotionTest` covers movement in uncovered reader content, handle/system exclusions, dragged-handle masks, noise and avoiding publication feedback loops. The existing `ReadingSelection` mapping is reused by both still-photo and cross-app drawing. Hardware OCR adapter coverage is in `JapaneseOcrDeviceTest`; no weights enter the repository.

`OcrPageTranslation` is used by `CameraOcrController` in reading-page mode to keep
provider output attached to each source box. `OcrPageLayout` is used by
`ReadingTranslationView` to map crop coordinates into the live screen. Ten host
tests cover duplicate/multiline responses, immutable progressive results, stale
inference, exact provider failures, empty outputs, work limits, crop/letterbox
mapping, vertical boxes and invalid/overflowing native coordinates, and clipped glyph-cover margins.

## Hearth 0.15.0

`TranslationOptions.supports` is used by caption target choices; host cases verify
unknown model, unsupported source and same-language rejection. `CaptionLanguages`
uses discovered cloud direction data instead of local-model defaults.
`CaptionTextTranslatorTest` covers explicit routing, preserved defaults and config
round-trips. `CloudCaptionBridgeTest` exercises the existing production queue with
the real cloud adapter and an intercepted response, preserving source segment ID.
The shared `TranslatorChooser` is used by every translation feature; no new native
interface or model manifest was needed.

`captionTranslationSource` consumes the source validated with actual model metadata
at engine load. Host checks prevent forced Whisper language from being erased by
a model-less lookup and prevent guessing a language when neither source is known.

## Hearth 0.16.0

`SettingsDestination` supplies the Local/Cloud destination list to `SettingsScreen`
and `SettingsTabs`; host cases cover the FOSS cloud exclusion and local-only OCR.
Focused settings composables reuse existing tested stores, imports and transports.
No native API, model integrity rules or inference scheduling changed.

`SettingsTabState` is consumed by the shared tab container. Regression cases keep
explicit directory entries distinct from Back/return restoration, and clamp
restored Cloud state in FOSS. Per-feature entry revisions do not touch engine
configuration; per-tab Compose state holders retain scroll positions.

## Hearth 0.17.0

`checkOverlaySetup` is consumed by the tile launch activity's preflight. Host tests
cover all-failure collection, verbatim errors, empty/native-failed reports,
readiness and cancellation without subsequent work. `checkSpeechAssetPresence`
is the quickstart consumer's bounded presence/size check; filesystem tests cover
missing/truncated assets, traversal and links. It does not replace runtime hashes.

`OverlaySetupVisibility` is consumed by the quickstart activity, caption overlay
controller and reading service. Its ownership test covers overlapping activities,
repeated close and stale release; temporary UI suppression never changes saved
caption settings or stops the existing session.


## Hearth 0.18.0 appearance/navigation

`minimalPalette` is consumed by the shared `HearthTheme` palette selection.
`MinimalPaletteTest` checks foreground contrast for light/dark surfaces and primary
controls, the Ink dark background, saved classic identifiers and defaults.
`AppNavigationTest` also covers the new appearance/shortcut destinations returning
to their originating feature and surviving save/restore. No native utilities changed.


## Hearth 0.19.0 home selection

`HomeService.restore` and `forPage` are consumed by the carousel and MainActivity.
`HomeServiceStore` persists only the stable service ID. Host tests cover stored
identities, missing/unknown fallback, ID uniqueness, the two conversation layouts
and exclusion of settings pages from last-feature updates. Phone validation covers
preference restoration through Home and process restart.

## Hearth 0.20.1 OCR language controls

`OcrSelection` and `ocrTranslationTargets` are consumed by both Camera and Reading
setup, with target validation also used by ReadingOverlayService. Five host tests
cover source-driven reader changes, preserving explicit Japanese engines and saved
destinations, cloud directional restrictions, absent capabilities, unknown models
and FOSS pack restrictions. `OcrPreferences` observes the existing shared preferences
so one screen cannot overwrite another's choice just by returning to the foreground.
Camera releases active inference before changed settings are used and preserves the
captured bitmap for an explicit retry. Capture/retry callbacks snapshot the current
selection at invocation rather than retaining an earlier composition’s profile. No native API or language claims changed.

## Hearth 0.21.0 Easy setup

`EasySetupPreset` is consumed by `EasySetupActions` and the setup UI. Host cases
cover Nemotron/text-translation routing, OpenAI live versus batch caption routing,
preserved user appearance/audio choices, credential scope and invalid endpoints.
`cloudSpeechKeyRequired` is consumed by setup, caption readiness, preflight and the
engine loader. All public/streaming routes require keys; Custom Batch can omit one.
The real HTTP client has a MockWebServer test for omitted/authenticated headers and
the FOSS no-request gate. No native inference implementation was changed.

### Caption translation selection (0.21.1)

`CaptionOverlayConfig.withCaptionMode` reconciles the legacy bridge flag with the
requested mode and selected translator. Used by persisted reads/updates, route
resolution and Home/advanced/overlay mode controls. CC remains original-only;
integrated cloud translation retains priority without an explicit text provider.
`CaptionTranslationSelectionTest` covers old saved false flags, CC/Translate
round-trips, language/route agreement and integrated-provider preservation.

### Stable page translation (0.21.2)

`OcrTranslationCache` is scoped to one CameraOcrController session (fixed OCR
language, translation provider/model and destination). It replaces the 32-entry
map with bounded LRU storage (256 entries, 96,000 source+result characters),
canonical Unicode/whitespace keys and no fuzzy word/number matching.
`OcrPageTranslation` consumes its lookup to publish all cached boxes before new
inference, always using fresh OCR geometry. Cache fixtures exercise a 64-box
page after scroll, duplicate text, incremental publication, changed wording,
eviction, blank/oversized responses and session isolation. `ReadingMotionTest`
also drives the real settle trigger over consecutive scroll frames.

### Easy setup back navigation (0.21.3)

`EasySetupStep` is the pure step contract consumed by MainActivity's shared header/
Android Back dispatcher and the setup UI. Four host cases verify full local/cloud
back chains, completion boundaries and serialized step restoration. Navigation
state contains no form values or credentials. `HomeServiceStore` additionally
persists the presentation-only collapsed flag; device checks exercise both values
across process restart instead of duplicating SharedPreferences implementation.

### Shared language capabilities (0.21.4)

`CaptionLanguageChoices.accepts`, `customCode` and `pickerCodes` are consumed by
shared caption/setup selection and validation. `CloudSpeechLanguages` centralizes
provider metadata and ISO-name suggestions without claiming language discovery.
`OpenAiTranslateClient.sessionUpdate` is the production session payload builder;
the language tests check its actual output after the Easy setup/preferences path.
`PlatformTranslation.languages` comes from the Play SDK and is empty in FOSS.
`LanguageCapabilitiesTest` covers arbitrary-code boundaries, saved selections,
unknown models, discovered translation directions, flavor isolation and OCR reader
selection. Fixed model catalogs remain authoritative for local inference.

`CloudTranslationProtocol.sameEndpoint` and `RemoteVoiceProtocol.sameEndpoint`
are used by connection settings to scope credential reuse; protocol tests cover
normalized roots, distinct paths/hosts and rejected insecure URLs. Translation
capability writes require the saved connection generation so a late response cannot
restore stale language choices after another save/forget. No inference or native
API was changed. See [capability inventory](language-capabilities.md).


## 0.22.0 — interface localization

`UiText` resolves Android resources for Compose, callback and service consumers without
retaining an Activity. `UiLocaleProvider` supplies locale/RTL configuration to service
Compose windows; `HearthTheme` supplies it to ordinary screens. `UiLabels` translates
presentation labels without changing stored enum IDs, model identifiers or request data.
`UiMessage` defers capability-message localization until display and retains a pure
English diagnostic representation for existing host consumers. `CaptionLanguages` is
its production consumer. `LocalizationResourcesTest` checks all locale keys, blanks,
format arguments and the nested, context-free diagnostic representation. Phone journeys
exercise `AppLanguageSettings`, persistence and RTL. See [localization](localization.md).


## 0.22.1 — explicit cloud selection

`selectCaptionEngine` is consumed by advanced caption engine chips and the shared
Cloud speech connection picker. It clears a previous text translator override only
when the user explicitly selects an integrated OpenAI/Soniox connection. It keeps
remembered local weights and permits a later explicit override. `integratedCaptionProvider`
is also the caption translator chooser's provider label source. `CaptionCloudSelectionTest`
covers stored round trips, actual route/picker agreement, CC → Translate, deliberate
separate translators and ASR-only connections. Opening a screen does not apply a preset.

## Hearth 0.22.2

The simple caption settings now consumes the same `selectCaptionEngine` transition
as advanced/cloud setup. A persisted speech selection revision makes connection
changes observable even when the engine remains Cloud. Host cases cover retained
local overrides, Auto → Spanish, reselection, and preference round trips.
`StreamingCloudEngine` is the production lifecycle owner; fake-client concurrency
tests cover shutdown during send, late callbacks/connection acknowledgement, first
provider error preservation, failed-socket admission and queued tail drainage.


## Hearth 0.22.3 pipeline audit

- `TypedTranslationController` now retires blank, invalid and same-language work; production scheduler tests cover clearing during inference/load, lease retention until cleanup, and stale-error/result suppression.
- `OcrSelection.translationModel` is consumed by Camera, reading setup/service and shortcut diagnostics. A scoped choice survives caption-model and OCR-reader changes; old preferences retain their existing model fallback.
- `LeaseRegistry` is consumed by speech, OCR, translation and voice JNI adapters. The sanitizer host suite now checks independent handles during blocked retirement, cancellation isolation, stale handles and move-assignment of the last lifetime-bearing lease.
- `CaptionTranslationBridge` has two-owner regression coverage: closing a previous bridge cannot cancel another or publish its old result into it.

`LocalWorkGate.awaitIdle` is consumed by the explicit audio-to-reading handoff. Host
coverage verifies it waits for model cleanup and cancelling a waiting page never
unlocks another owner. The reading controller still acquires its own lease.

## Model comparison and download review · 2026-09-23

`BenchmarkSuite` supplies pinned, hash-checked FLEURS cases to
`LocalBenchmarkScreen`; `BenchmarkAudio.normalizeForComparison` is consumed by
`LocalBenchmarkRunner` and its host test covers quiet speech and silence.
`BenchmarkScoring` is consumed by saved result cards and has normalization/error
metric fixtures. The selected production adapters supply the actual timings;
phone evidence and limits are in `docs/benchmark-phone-smoke-2026-09-23.md`.

`SpeechArtifactCatalog` and `WhisperDownloads` supply pinned variants to
`SpeechArtifactBrowser`, which uses digest identity for installed Whisper files;
catalog tests cover grouping, HTTPS revisions, hashes and language scope.
`DownloadBudget` and `DownloadResume` are used by the foreground
`DownloadService`; host tests cover capacity arithmetic and range validation.
`FileDownloads.progress` makes pause/removal take priority over late transfer
updates. A completed phone transfer exercised the hash/install path; interrupted
network resume still needs a physical test.

## Hearth 0.22.6 source-language recovery

`source_language.h` is consumed by the Nemotron native adapter. It compares
locale tags by primary language, so `ru-RU` and `ru` do not become a false
mixed-language result. The speech host suite covers matching, different and
empty codes. `TranslationSourceEvidence` is consumed by the shared
`CaptionTranslationBridge` when an ASR final has no usable language code. It
accepts a source only if a selected translator direction and the caption's
non-Latin script agree uniquely. Host tests cover Russian recovery, ambiguous
Cyrillic directions, Latin text, target mismatch and explicit-source priority.
Other unknown or genuinely ambiguous captions remain CC with the original
source-language error.

`DownloadIntegrity.fingerprint` streams a bounded SHA-256 and byte count. The Play
foreground downloader consumes it after every transfer and before reusing a saved
original. Model downloads compare against publisher pins; direct URLs save a
first-download checksum that detects later local edits but does not authenticate
the server. `FileDownloads.inspect` also validates the app-private installed
model or folder on an IO dispatcher. Default enqueue reuses the same URL/model
record; the Downloads screen shows original and install health and requires an
explicit choice to restart/reinstall or create another copy. A failed recheck
does not silently overwrite the user's public file. Host tests cover valid,
changed, truncated and oversized bytes, cancellation, reuse ordering, and
repairing damaged private speech and GGUF installs. Corrupt-file recovery and
custom-folder behavior still need device checks.

## Native text and audio gate hardening (review 2026-09-23)

`common_jni::text::repairUtf8` (`common/utf8_utils.h`) is consumed by
`whisper_engine.cpp` `sanitizeTranscript` for partial, promoted and batch text.
A token cap or segment split can end inside a multi-byte character; the strict
JNI converter then threw and ended the caption session. A truncated final
character is dropped and other ill-formed parts become U+FFFD, matching the
speech ABI's JSON path. `utf8_utils_test.cpp` covers well-formed text, tail
truncation, split joins, overlongs, surrogates, out-of-range and invalid leads,
boundary scalars and an exhaustive two-byte sweep through `utf8ToUtf16`.

`AudioGate` (utterance segmenter and Whisper streaming) now treats a non-finite frame level
as an inactive frame that never enters its smoothing state; one NaN frame used to
report silence forever and Inf speech forever. `audio_gate_test.cpp` is the first
direct gate test: -45 dBFS edges for float and int16, full-scale int16, default
hysteresis timing, ZCR ceiling, reset, NaN/Inf recovery and active regions.

`Sha256`, `ExpectedSha256`, `sha256ToHex` and `verifySha256` (consumed by native
model verification for Whisper and Vosk through `verified_model_file.h` and
`model_integrity.h`) now have known-answer coverage in `sha256_test.cpp`: NIST
vectors, every padding boundary, incremental split points and the lowercase-only
digest contract shared with Kotlin `ModelIntegrity`.

`model_integrity.h` is consumed by native model verification for Whisper and
Vosk. `model_integrity_test.cpp` now walks actual host directories, rejects
symlinks, checks path/size limits and changed-file snapshots, and asserts the
same `model-tree-sha256-v1` digest vector as Kotlin `ModelIntegrityTest`. This
guards the portable model identity contract used before loading model bytes.

`CaptureSampleClock` and `captureShortChunks` in `audio/CaptureReadLoop.kt` are
used by `MicRecorder` to timestamp microphone chunks by sample count and stop
on every negative `AudioRecord.read()` code. `CaptureReadLoopTest` injects a
reader that returns audio then each error code, checks exact termination and
late-chunk suppression, and verifies 44.1 kHz timing without per-chunk rounding
drift. Direct-buffer capture uses the same clock and drains to a discard buffer
under backpressure, recording the dropped sample count. `MicRecorder` also
consumes the tested `perf/ChunkPacing` helper instead of duplicating its math.

`ScopedTimer` remains a batch-operation consumer of `PerformanceStats` in the
Whisper/Vosk engines. Live audio pushes no longer construct a global stats key,
lock its map, or log every 50 ms. `scoped_timer_test.cpp` compiles two macros
in one scope and checks timer recording, lookup and reset; elapsed time uses a
monotonic clock.

`OptionsTable` keeps typed defaults at registration, so small numeric values
are not rounded through `std::to_string`, and malformed/out-of-range schemas
fail before parsing a request. `json_options_test.cpp` covers precision,
bounds and malformed `add(Spec)` inputs. This existing utility still has no
production consumer; it remains tracked as a consolidation candidate in
`lib_overview.md` rather than being advertised as an active app boundary.

`BufferPool` now tracks slot ownership in release builds too: double, foreign
and interior-pointer releases are rejected, and `resetAll()` keeps outstanding
borrows unavailable. `PooledBuffer` is the RAII acquisition path. The existing
JNI buffer-pool stats consumer uses a snapshot that does not construct the
otherwise idle 3 MB `AudioBufferPool`. `buffer_pool_test.cpp` covers ownership,
reset, RAII movement and the uninitialized stats path.

`PipeProgress` is the Whisper engine's caller-owned progress-pipe writer. It
serializes state and writes, makes the bound pipe nonblocking, and emits each
newline-delimited JSON record in one write no larger than the pipe's `PIPE_BUF`.
Long terminal fields carry an explicit `truncated` flag, while the engine's
error channel keeps its full error. `pipe_progress_test.cpp` checks wire format,
overflow, atomic drop on a full pipe, and concurrent rebinding/state access.

`jni_helper` is the legacy router's JNI exception boundary. Its shared throw
helper converts standard UTF-8 to Java UTF-16 before constructing an exception
and leaves an existing pending Java exception untouched. `jni_helper_test.cpp`
uses a host JVM with `-Xcheck:jni` to cover supplementary characters, the
catch macros, invalid UTF-8, and pending-exception preservation.

`jni::getEnvForVm` is shared by the JNI log bridge, `ModelLoader`, and the
legacy `jni_utils` adapter. It leaves JVM-owned threads alone, attaches native
threads as named daemon threads, and detaches them from a pthread-key
destructor. `jni_helper_test.cpp` starts and joins native threads under a real
host JVM before VM shutdown; Android's thread-exit behavior remains a device
check owned by the app owner.

The Marian tokenizer consumes the pinned `source.spm` and `tokenizer.json`
files during local translation setup. It checks each file's length before
reading and rejects an out-of-range added-token ID before integer conversion.
`marian/tests/run_marian_tokenizer_tests.sh` exercises a tiny valid fixture,
token IDs, oversized sparse files and a 1e300 token ID under ASan/UBSan. The
model expansion compared nine added publisher tokenizers against 29 reference
cases. That exposed a source-SPM unknown-surface bug: the original text can
still have a joint-vocabulary token. The production tokenizer now preserves
contiguous unknown surfaces before joint lookup; sanitizer fixtures cover a
valid joint token, a run, and a truly unknown run. This is narrow parity
evidence, not exhaustive tokenizer coverage. Malformed precompiled charsmaps
remain tracked separately in `lib_overview.md` U23.

`marian_session_config.h` is consumed by `MarianEngine` during local model
setup. It disables ONNX Runtime intra-op worker spinning by default so the
translator does not contend with ASR, permits explicit `MARIAN_ORT_SPIN=1`
for benchmarks, and fails setup with ORT's actual error if the setting cannot
be applied. `marian_session_config_test.cpp` runs the production function
against a fake ORT API, covering defaults, opt-in, invalid overrides and
provider rejection.

`arm_cpu_features.h` is consumed by `WhisperRuntime::cpu()` and the speech
`loadBackend()` to decide whether this phone can run the ARMv8.2 builds. It requires every AT_HWCAP feature the
compiler may use, not the dot product alone. `arm_cpu_features_test.cpp` covers old
and new cores and the loss of each required bit. `whisper_runtime_test.cpp` loads
real fixture libraries and stays on the baseline build when one is absent,
incomplete or built from another source revision. `dotprod_backend_test.cpp` does the
same for the speech engines. `CpuVariantLibrary` makes the matching choice for libraries
Kotlin loads and is consumed by `LocalTranslationNative`. `CpuVariantLibraryTest` covers
old, new and mixed cores, each missing feature, unreadable CPU information, the fallback
and a baseline failure reaching the caller.

## Whisper reset and PCM ingress follow-up

`RingBuffer` is Whisper's bounded streaming-audio staging buffer. Empty
pushes are no-ops even before allocation; growth checks arithmetic limits and
copies wrapped content into one new allocation. Appending its own contiguous
region is safe when growth or wrap would invalidate the source. The direct
`ring_buffer_test.cpp` compares 10,000 deterministic push/pop operations with
a deque and covers empty input, wrap, growth, self-aliasing and overflow.
After a move, the source ring is empty and can accept new samples. Read into
external memory. Writing into the ring during a peek or pop is rejected before
the read position changes. A silent tail stays silent at a zero minimum peak.

The `JobSystem` range helpers wait for accepted jobs before reporting an item
copy or submission failure. This protects references captured by earlier work.
`job_future_test.cpp` checks a throwing copy and the normal parallel error path.

The VAD JNI entry points distinguish empty audio from invalid input, stale
handles and processing failures. The batch and streaming calls use the read-only
short-array guard and release it on every C++ exit. The byte, short and float
guards skip length queries if acquisition fails. `jni_helper_test.cpp` exercises
real detector calls with checked JNI enabled.

`LifecycleGate` is held by Whisper, Vosk and ONNX engine operations while a
reset or teardown excludes new work. `lifecycle_gate_test.cpp` directly checks
pause admission, timeout remaining closed, a permanent close during pause,
blocking drain and explicit reopen.

`InferenceStopSignal` is consumed by the Whisper streaming worker's decode
callback. Its host test checks that a stop interrupts an active streaming
decode without cancelling a subsequent batch/finalize decode. Finalize drains
the in-flight worker decode; Clear aborts it before resetting the buffer.
Reset and finalize share the native transition lock, and the JNI reset result
reaches Kotlin so Clear cannot report success when the reset was rejected.

`AudioUtils::validateFinitePcm` is consumed by Whisper streaming and batch
float ingress before resampling or buffering. Its host test covers finite,
null, NaN and infinity inputs; invalid PCM reports the actual input error.

`AudioStreamResampler` is the Whisper streaming input's sample-rate converter
when the caller supplies PCM other than 16 kHz. The JNI array and direct-buffer
entry points pass the original rate through to that single engine-owned path.
It carries interpolation phase
and the previous sample across calls; the caller serializes pushes under the
stream lock and resets it when the stream is cleared or its input rate changes.
`audio_stream_resampler_test.cpp` checks a one-shot stream against deterministic
random chunk sizes for 44.1→16, 16→24 and 16→16 kHz, plus output count,
continuity, reset and invalid input. It is a linear interpolator: downsampling
still requires band-limited input for alias-free conversion.

`PcmWave` is consumed by benchmark-file import and generated-voice playback.
Its bounded parser accepts PCM16 in both the ordinary and extensible WAV
headers, including a last odd-sized metadata chunk whose pad byte is omitted.
It still rejects other subformats, invalid channel masks, misaligned frames and
over-limit files. `PcmWaveTest` covers those boundaries. The extensible header
fields follow [Microsoft's WAVEFORMATEXTENSIBLE specification](https://learn.microsoft.com/en-us/windows/win32/api/mmreg/ns-mmreg-waveformatextensible).

`OcrReadingGroups` is consumed only by positioned camera/screen reading: it joins
nearby consecutive horizontal lines or right-to-left Japanese columns before
the existing translator is called, preserving one union box for each block.
`OcrPageTranslationTest` covers call reduction, geometry, reading order and
separate balloons. `ReadingMotionSampler` is consumed by the screen-reading
service's periodic scroll check; it samples a padded RGBA capture plane into
the existing 64×128 motion grid without allocating a full-size Bitmap.
`ReadingMotionTest` covers channel order, row padding and invalid stride.

`CaptionSpeechQueue` is the cloud caption speaker's bounded sequential work queue.
It admits three waiting requests, preserves each request's voice/volume, and uses
a generation boundary to reject stale errors after Stop. Cancellation reaches
the HTTP connection and cancellable Android playback in the production consumer.
`CaptionSpeechQueueTest` covers capacity, cancellation before and during work,
restart after Stop, actual failures, close and per-request ordering. It is an app
adapter utility, not a new native speech API.

`OfflineVoicePolicy.selectForReadAloud` filters by language and offline capability
before applying a gender-name preference. It preserves an available saved voice
when no matching gender is advertised, but still rejects a genuinely missing
selection. `OfflineVoicePolicyTest` covers those failure and fallback cases.

`MediaVolumeController` is the pure device-volume adapter used by the overlay's
`DeviceMediaVolumeUi`. A small Android port reads/writes `STREAM_MUSIC`; the
controller respects hardware steps, nonzero minimums, changed output routes and
fixed-volume policies, returns the actual accepted level, and preserves platform
errors. Only an explicit gesture writes volume. It never persists or restores a
global level, and the UI refresh loop exists only in the visible Audio tab.
`MediaVolumeControllerTest` covers those behaviors with a fake platform port.
This is an Android app adapter, not DSP or a per-app source/TTS mixer.

Neural voice readiness in `VoiceModels.ready` resolves the requested gender
through `VoiceGenderMapping` before checking its style file, matching playback.
`VoiceModelsTest` covers a male-only installation with a female saved voice;
sparse readiness fixtures still fail the unchanged full checksum verifier.

`OverlaySizePreview` is a Main-thread app adapter used by
`CaptionOverlayController` to preview width/height without DataStore writes or
speech-engine work on every slider tick. Older stored geometry cannot replace
the current draft, while unrelated saved settings still apply. Commit revisions
prevent an earlier write from clearing a newer gesture; close/rotation cancel
the draft. `OverlaySizePreviewTest` covers those interleavings and Reset during
a resize. `OverlayHeightTest` keeps caption/settings/picker viewports bounded;
`OverlayResetTest` verifies presentation recovery without changing pipelines,
orientation separation and removal of an obsolete legacy height fallback.

## Cloud voice adapters (0.23.5)

`CloudVoiceConfig` and `CloudVoiceProtocol` are app-side, pure wire contracts used
by `CloudVoiceClient`, the provider settings and `CloudTtsSpeaker`. Model/voice
catalogs are modality-filtered; unsupported provider options are not forwarded.
Keys are scoped by provider and canonical endpoint in `CloudVoiceStore` using the
existing encrypted store. `CloudVoiceProtocolTest` covers schema, filtering,
scoping, formats and errors; `CloudVoiceClientTest` covers the local transport,
bounds, cancellation, redirects, redaction and offline gate. No native runtime
or library dependency is added for HTTP.

`WavEncoder.wrapPcm16` wraps Google's legacy mono PCM16 directly without a
ShortArray conversion; tests compare exact bytes with the STT encoder and reject
odd byte counts. `withCloudVoiceFile` retains a file owner across dispatcher
handoffs and removes temporary audio even after cancellation. The production
consumer is `CloudTtsSpeaker`; `CloudVoiceFilesTest` covers normal/error/cancel
cleanup. Native speech/TTS, handle registries and inference scheduling stay as
before. See [cloud TTS research and pipeline](cloud-tts.md).


## Optional caption text persistence (0.23.6)

`CaptionHistoryCapture` is the pure, bounded identity/consent reducer used by
`CaptionHistoryRecorder` in `CaptionCaptureService` only. It tracks finalized
utterances and provider revisions, invalidates queued writes when saving is
disabled, preserves original/translation patch semantics, and rejects old
callbacks after Clear or deletion. Long sessions split after 5000 run identities.
`CaptionHistoryRecorder` owns a 64-item text queue on IO; failures stop saving
without stopping STT/TTS. `captionHistoryText` labels Whisper task/pivot and GPT
translated-only output without inventing original CC. These are app adapters;
no new JNI/NDK API or audio utility is introduced.

`CaptionHistoryTest` exercises default-off persistence, consent changes, cloud
partial/final correction, delayed translation after display eviction, Clear,
long-session limits, delete-all epochs, routing, Unicode exports, drain, queue
overflow, oversized inputs and storage failures. `AppNavigationTest` includes
history return/restoration. See [ownership and storage contract](caption-history.md).

The history database initializes its row-returning secure-delete pragma with
Android `rawQuery`, checks the result and closes an uncached connection if any
initialization step fails. `CaptionHistorySqliteTest` runs the production
repository through Android's native SQLite framework on API 28 and 36, covering
empty/read/write/reopen paths, translation patches, Unicode, counters, consent
rollback and deletion ownership. The desktop SQL probe alone was insufficient
to validate Android `execSQL` behavior. No public Kotlin/JNI API is added.

## Bounded long-turn text translation

`TextTranslationChunks` lives in common-jni's Kotlin translation library and is
consumed by `ConversationController`. It splits up to 32000 characters into bounded
requests, prefers sentence/word boundaries and never splits a UTF-16 surrogate
pair. It reuses the caller-owned translator sequentially, reports completed/total
parts, checks coroutine cancellation before/after every call and returns all text
only after every part succeeds. Real native/provider errors retain their message
and part number; there are no automatic retries or concealed incomplete results.
`TextTranslationChunksTest` exercises multilingual and long unbroken input,
Unicode, numeric punctuation, bounds, progress/order, blank/failing parts and a
JNI-like abort arriving after cancellation. Existing native limits and interfaces
are unchanged; this helper adds no Android context, storage, UI or network client.

## Native inference work and result delivery — 2026-10-18

`UtteranceSegmenter` is consumed by the Sherpa-backed Qwen, Moonshine,
Omnilingual and Phonon adapters. Whole 20 ms frames bypass sample-by-sample
staging, fixed storage retains chronological 200 ms pre-roll, and the utterance
buffer keeps its reservation. Decode input retains 200 ms after the last
active frame while timestamps include the whole endpoint wait. The native
`speech_test.cpp` checks exact waveform/pre-roll order across chunk sizes,
internal pauses, tail trimming, sample positions, continuous splits and reset.
This is energy endpointing; quiet-ending quality remains a device check.

`marian/marian_decoder.h` is the production `MarianEngine::decodeLoop` helper.
`OrtValues` owns outputs directly: decoder caches transfer to the next Run,
initial encoder caches persist, and cached-branch encoder dummies are discarded.
Fixed input views and logits are reused within the caption, with no wrapper-side
KV/logits copies. `marian_decoder_test.cpp` checks cache identity over 128 Runs,
greedy pad/EOS behavior, setup failures, partially allocated failed Run outputs,
cancellation, token limits and exact-once release under ASan/UBSan. These checks
do not claim that ORT graph execution is allocation-free.

`translation/text_model.h` is consumed by the local GGUF JNI adapter and host
smoke runner. Its owned two-thread, `poll=0` pool persists across requests and
outlives the attached context. Non-sliding-window prompt reuse removes the
previous output/changed suffix and refreshes final-token logits; invalid state
falls back to full prefill, and failures clear reusable state. Sliding-window
models keep full prefill. Real Q4 checks observed one changed, faithful wording
choice with prefix reuse; cache-state tests do not promise byte-identical model
output across different prefill batches. `text_model_test.cpp` exercises the production wrapper
against pinned llama/GGML headers: matching/identical/shorter prompts, trim/decode
failures, literal caption text, SWA exclusion, cancellation, pool setup and
context-before-pool cleanup. Its final 1,785 ASan/UBSan checks establish ownership and
state behavior without model weights or conversation-history reuse.

The Hunyuan adapter also resolves its publisher assistant-end marker once and
requires an exact, single control-token match before using that ID as a stop.
An experimental Q2_K model trace exposed ordinary `$` metadata incorrectly
labelled as EOS and an ignored real end marker. Hunyuan stops now exclude
ordinary metadata tokens; literal caption text and Gemma's EOG handling retain
their existing semantics. Host fixtures also cover marker absence/splitting,
wrong token type/text, valid control EOS fallback, clear setup failure without
a safe terminator, ordinary dollar output, literal marker injection, empty
completion, output limits and cache recovery after failure.

`LiveSpeechProcessor.awaitChange` is consumed by `CaptionEngineController` for
modern local speech. Its conflated revision is separate from the final queue;
the consumer drains outside its 100 ms metric-refresh timeout. Six
`SpeechDeliveryTest` cases cover immediate wake, cancelled waits, conflation with
repeated finals, empty updates, completion/close/failure and a completed final
queued before a later failure. `SpeechSession` uses bulk `ShortBuffer.put` into
its reusable direct PCM16 buffer; `SpeechFoundationTest` covers signed/silent
samples, byte counts, source offsets and repeated finals through that driver.

Whisper's native input revision and absolute partial-sample clock are consumed
by its streaming worker. `whisper_failure_test.cpp` uses the actual engine with
a stub C API to check initial automatic-language transcription, no forced-speech
retry, 20 ms encoder-context sizing, thread budgets, reset and immediate input
wake in addition to failures/cancellation/cleanup. Restoring the old wait
predicate fails its dispatch regression. These are host scheduling/state checks,
not Android model-speed or language-quality measurements.

## Android native ABI verification

`scripts/native_abis.py` provides the shared ELF-width/machine/endianness/shared-object
checks consumed by vendor, speech and translation staging and APK verification.
It rejects a valid library for the wrong architecture before that library can be
packaged. `test_native_abis.py` checks every ABI pairing and malformed/truncated
headers. SHA-256 pins remain separate from structural checks; matching an ELF header
does not authenticate a download. A canonical source-set digest binds each ABI's
runtime to its source snapshot so staging one new ABI cannot silently bless stale
runtimes for the others. Its host test checks ordering, renamed and changed sources.
`AbiRuntimeDeviceTest` additionally exercises real
Android loading, JNI registration and versioned speech exports without model files
or provider requests.

The common host suite derives its pipe-truncation fixture from the OS's actual
PIPE_BUF. Its real-JVM JNI helper check scopes LeakSanitizer suppressions to
HotSpot's observed os::malloc/os::strdup allocation functions; it does not disable
leak detection for Hearth C++. On Linux a deliberately leaked native allocation
must still be reported under those same suppressions. macOS does not provide
that LeakSanitizer negative control; its regular JNI and ASan/UBSan checks remain.

## Pinned Vosk publisher installation

`VoskPublisherPackage.populate` is consumed by `FileDownloads.installModel`.
It stages and verifies the complete publisher ZIP with `ModelIntegrity.stageFile`,
then inspects central-directory entry types with Commons and reads only
STORE/DEFLATE data through the platform ZIP reader. Names, methods, types,
sizes, CRCs and entry counts must agree between the two readers. Extraction
uses the existing bounded `DirectorySink`. Entry counts, exact roots, paths, duplicates, special
types, expanded sizes and CRCs are checked before `registerPinnedDirectory`
can publish a tree matching the independent catalog digest. The temporary ZIP
is removed on success, rejection or cancellation; its space is included in
`VoskDownloads`' installation budget.

`VoskPublisherPackageTest` exercises the production helper with synthetic pinned
archives, including wrong archive/tree pins, damaged/truncated data, traversal,
foreign roots, invalid separators, duplicates, symlinks/FIFOs, CRC corruption,
missing runtime assets, STORE success, unsupported compression rejection with
matching pins and cancellation cleanup. Its opt-in
`HEARTH_VOSK_ARCHIVES` integration case passed with all seven official archives.
`VoskDownloadsTest` checks fixed language identities and matching transport IDs,
URLs, byte counts, SHA-256 values and complete installation reserves. These are
host packaging checks; no model-speed or recognition-quality result is inferred.

`scripts/speech/runtime-sources.py` is consumed by `build-runtimes.sh` to capture
an exact snapshot before and after all three plugin builds. Staging checks that
saved snapshot against the current files before attesting to compiled artifacts;
it does not invent source provenance at publication time. Its host fixture in
`test_runtime_sources.py` confirms that adapter, recipe and revision changes alter
the snapshot while generated model/build files are excluded.

The TranscribePsy adapter consumes the existing bounded `UtteranceSegmenter` and
native session owner. `transcribepsy_backend_test.cpp` fakes only QVAC's model API
and exercises the production adapter/session under ASan and UBSan: failed load,
wrong architecture, failed inference, sticky failure/reset, distinct identical
finals, discarded reset tails, CPU thread budget and honest source declarations.

## Explicit translation acceleration and native ownership

`TranslationAcceleration` and the internal `TranslationRuntime` adapter are
consumed by `LocalTranslationSession.open`. CPU remains the default; an explicit
Vulkan choice resolves a separately loaded JNI object and retains its original
initialization errors. The session retires a just-created native handle exactly
once if execution metadata retrieval fails. `LocalTranslationAccelerationTest`
checks selection, missing libraries, GPU failures without CPU retry, metadata
failure cleanup and nonempty results. `ConversationTranslationSettings` stores
the shared choice and captures it in immutable translator snapshots; production
consumers include typed text, captions, conversation, camera and benchmarks.
Settings/snapshot and `TypedTranslationControllerTest` regressions verify
persistence, CPU defaults, retry eligibility and actual backend reporting.

`TypedTranslationRequestPolicy` is consumed by `TypedTranslateScreen` to order an
explicit CPU retry after the saved preference's revision reaches the UI. It
prevents the ordinary manual-mode settings effect from clearing that retry and
does not enable automatic translation. Its three host regressions cover delayed
revision delivery, exactly-once immediate work and coalesced retry requests.

The production `VulkanTextModel` consumes `vulkanExecutionInfo`, which validates
the pinned loader's layer-assignment report and a positive Vulkan device model
buffer allocation. The count alone is derived from the request and cannot prove
GPU tensor residency. Native host tests exercise missing/integrated GPUs, unsupported or zero
offload, successful translation and cleanup after failed initialization. The
default CPU model does not probe Vulkan. See
[Android GPU acceleration](android-gpu-acceleration-2026-10-18.md) for architecture
isolation, source/tool pins and device-testing limits.

`BenchmarkAccelerationPlan` is consumed by `LocalBenchmarkRunner` to compare the
same artifact across its supported CPU/GPU backends. Tests preserve the model
identity for loading, distinct history identities per backend, CPU-only engine
constraints and the 12-model input bound. It never mutates saved preferences.
`SpeechAccelerationStore` supplies independent DataStore choices to captions and
benchmarks; its persistence test rejects GPU choices for unsupported engines and
checks that changing one engine leaves another unchanged.

`PortableSetup` is consumed by `PortableSetupUi`, `PortableSetupActions` and
the Basic model bundles. It accepts only a versioned, data-only three-stage
schema: bounded UTF-8/JSON, declared fields, catalog references or SHA-256
file/tree references, and independent speech/translation/voice selections.
`PortableSetupCatalog` validates family/profile/language compatibility before
filesystem resolution; `PortableSetupPlan` applies the preview's actual local
model identity. `PortableSetupTest` covers round trips, byte/depth bounds,
malformed UTF-8, trailing content, unknown/credential/path fields, mismatched
families and profiles, captions-only disabling translation, and translation-only
preserving STT and voice settings. Portable JSON imports require an explicit
Apply action; Basic bundles can complete an explicitly requested Download and
use action for the selected bundle.

`SetupModelVerifier` is consumed by setup previews to reuse verification only
while the files' metadata stays unchanged. Applying a setup forces full model
hashing again; native startup retains its existing pinned verification.
`SetupModelVerifierTest` covers cache reuse, changed/deleted files, symlink
invalidation and corruption with restored metadata that the mandatory full
verification still rejects.

`PublisherSpeechReceipts` is consumed by `LocalSpeechModels.installPublisher`
and portable setup resolution. After the existing publisher archive/size/hash
checks pass, it stores the archive pin plus the generated manifest hash outside
the user-importable model tree. Thus a FOSS import of the original publisher
archive can satisfy a catalog reference without a download-manager record.
`PublisherSpeechReceiptTest` installs a pinned TAR/BZip2 fixture without Android
or networking, verifies the receipt, rejects a different archive pin or changed
manifest, and verifies repair by rereading the original pinned archive.

`UserPreferenceData` is the ordered DataStore writer consumed by the
`UserPreferences` compatibility adapter and its production settings stores.
`UserPreferenceDataTest` checks typed/idempotent migration, exact encrypted-string
preservation, durable commit failure/retry, concurrent edits and coalescing of
2,000 slider drafts. Existing store tests exercise the migrated adapter.
`ModelPathSnapshots` is consumed by `ModelSourceBindings` for bounded, app-private
metadata checks; five host cases cover missing/changed files, nested models,
symlink/traversal rejection and actual size-error preservation. Native full
integrity checks remain authoritative before loading. `StartupAuditJob` is
consumed by the process-wide `StartupModelAudit` from `HearthApplication` and
MainActivity; three tests cover one shared job across concurrent entries, explicit
retry of failures and model errors that leave the application usable.

`TypedTranslationPreferences` and `TypedTranslationSettings` are consumed by
TypedTranslateScreen and QuickTranslateContent. Both render the reactive saved
language pair; only explicit picker/swap gestures write it. Five regression
tests cover external setup updates, preserving the latest counterpart language,
persistent automatic mode, temporary shared-input behavior and CPU-retry
ordering. `TypedInputOrigin` keeps an incoming share's manual/immediate choice
scoped to that input without replacing the user's automatic preference.

`SpeechCatalogInstallations` is consumed by the speech explorer and portable
setup publisher resolution. A matching engine profile alone cannot label a
catalog download as installed: archive packages require the installer-owned
receipt bound to the pinned archive and verified manifest; single-file GGUF
packages require the actual model role's size and SHA-256. Registry models must
also retain their catalog digest and pass cached file verification. Six host
cases in `SpeechCatalogInstallationsTest` cover same-profile custom imports,
receipt pin/manifest changes, corrupt candidates beside healthy installs,
actual GGUF bytes, changed/deleted registered files, and malformed manifests
that remain visible as errors without hiding other browser entries.
`LocalSpeechModels.inspect` supplies this tolerant browser snapshot; runtime
selection retains its strict package listing and full startup verification.

`OuteModels` is the optional Oute SDK/app provider's pinned component sink. Its
host unit tests reject partial imports without replacing a previous component,
remove temporary output and keep strict unknown-gender requests honest. The
production Oute sampler calls `filter_probabilities` from
`scripts/voice/oute/oute_sampling.h`; sanitized offline tests check min-p/top-p
retention, preserved relative weights (no second softmax), numerical stability
and invalid logits. `run-oute-jni-contract-test.sh` drives the production bridge
against an isolated fake C ABI for exact callback exceptions, UTF-8 errors,
non-finite/oversized/empty PCM, reentrant close and concurrent cancellation/retire.
The fake runtime is never staged or packaged. Real model proof is separate in
`docs/research/oute-native-smoke-2026-10-20.json`.

`ModelBrowseState` queues DataStore writes in the input gesture, using the existing
writer's coalescing; leaving the page before a delayed composition cannot drop a
search/filter edit. Two host cases cover immediate exit and repeated/untouched
values. `voiceImportSources` is consumed by VoiceSetup's SAF import recording;
it maps authenticated Magpie range imports to their final tokenizer members and
ordinary optional-family imports to their own catalog paths. Two host cases
prevent recording the deleted range staging file or another family's directory.

## Post-consolidation SDK verification

`scripts/verify-tts-aars.py` is consumed by Android release CI to verify the two
actual SDK archives. It requires all fourteen ARM64 TTS libraries, all adapter/API
classes and exported JNI/callback consumer rules; the shared ONNX AAR owns its four
runtime ABIs. `test_verify_tts_aars.py` rejects lost shrinker rules, missing family
runtimes/classes, wrapper-only unsupported ABIs and leaked application classes.

`ComponentModelIntegrity` is used by the desktop Ming and CTranslate2 owners to
require every actual model input pin and invalidate caches on component changes.
`ModelTreeIntegrity` verifies the selected Vosk directory with the existing
model-tree-sha256-v1 contract and no-follow bounded reads. Their host fixtures
reject missing pins, changed tokenizers, wrong trees, links and cancellation; a
real catalog Vosk tree was also checked. `closeOwners` is consumed by desktop
engine teardown and tested with multiple failing owners to preserve all cleanup.


Desktop owner-test repairs (2026-10-22): `SettingsChoiceGrid` is consumed by all
three engine settings pages and measured with eleven real-named cards at four
widths. `PipelineLanguages` feeds Home/Translate/Captions/settings and has nine
checkpoint/direction/readiness/result tests. `SystemAudioPcm`/`SystemAudioQueue`
feed the ScreenCaptureKit helper; CTest covers conversion, bounded overflow and
normal tail drain. `readSystemAudioFrame` is consumed by the joined helper
recorder, with eight fake-process/probe tests covering malformed frames,
permission diagnostics, graceful finish, cancellation and broken-control cleanup.
Desktop model progress feeds the persistent activity bar and per-job controls;
real archive fixtures cover progress, cancellation, retry preservation and reuse.
