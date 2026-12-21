## Quest 3 · Headset demo

- [x] Build the [offline Quest demo](../quest/README.md) with bilingual replay, editable word cards, room placement and review. Verify the panels on the host.
- [x] Add Spanish, Mandarin, Russian and Arabic daily hunts, multiple room pins, Pip’s conversations, short phrase captions, optional face placement, Anki import and a separate connected edition.
- [x] Add Space Setup, a room map, manual seats, local speaker estimates, panel sizing and a [3D browser simulator](../quest/showcase/README.md) with local video captions.
- [x] Add native [hands-free subtitles](../quest/README.md#live-english-to-spanish) with Hearth KMP, Vosk, SMaLL-100, optional Meta speech and connected-only OpenAI, OpenRouter and LibreTranslate.
- [ ] Validate Live on a Quest 3 and measure end-of-speech to visible Spanish, heat, accuracy and dropouts. Verify paid routes separately with owner consent.
- [ ] Run the [headset checklist](../quest/README.md#checks-on-a-connected-headset) including room scans, speaker accuracy, manual placement, thermal load, voice availability, headset removal, Anki and surface recovery.
- [ ] Add continuous paired streaming separately when an approved live route exists.

## 0.23.0 — Phonon 2 local speech backend

- [x] `phonon` backend + `phonon-2` profile with English-only capabilities, package roles (tokens/joiner/encoder/decoder) and strict manifest verification.
- [x] Native adapter over the pinned sherpa revision (TDT-aware nemo_transducer path), exported from the same `libhearth_qwen.so`; Android arm64 rebuild verified (16 KiB alignment, four expected exports).
- [x] Host conversion tooling from Fermion's pinned five-value artifact with per-stage hash verification and optional transcript parity check.
- [x] Host smoke with real TDT weights: the pinned parakeet-tdt-0.6b-v3 int8 package (Phonon 2's base architecture) packaged as `phonon-2` and decoded correctly through the new backend entry on macOS.
- [x] Engine wiring, localized labels and import path in all three app locales.
- [x] Run the export on the real artifact; the converted int8 archive transcribes Fermion's LibriSpeech sample exactly through the new backend and is pinned in `SpeechDownloads` (339,918,748 bytes, sha256 6b6cd464…).
- [x] Device-verified on the S25 Ultra: catalog Download & install of the converted package completes and the model is selectable (v0.23.0 QA, code 69).
- [ ] Attach `phonon-2-hearth-int8.tar.bz2` to the published v0.23.0 release so the catalog download resolves off-LAN; record on-device benchmark numbers and long-session behavior.
- [ ] Phone smoke: load the converted package on the S22 and record warm pass times; compare against Moonshine/Qwen utterance-window numbers.

## 0.22.1 — cloud selection and translator identity

- [x] Trace local-model labels to a retained text-translation override after Cloud engine selection.
- [x] Share explicit engine-selection behavior across advanced captions and Cloud speech settings.
- [x] Default integrated OpenAI/Soniox connections to their own translator, including CC → Translate.
- [x] Label the integrated provider in all three app locales; retain optional deliberate translator overrides.
- [x] Regression coverage for persistence, language picker identity, CC transitions and ASR-only connections.
- Validation and delivery: [v43](validation-v43.md).

## 0.22.0 — app interface languages

- [x] Extract shared UI copy into Android resources with English, Arabic and Simplified Chinese translations.
- [x] Add persisted App language / Follow phone without changing model or conversation languages.
- [x] Cover Home, setup, Local/Cloud settings, captions, conversation, typed translation, OCR, models, downloads and voices.
- [x] Localize common capability explanations, overlay controls, notifications and accessibility labels.
- [x] Apply Arabic RTL and retain readable left-to-right technical connection fields.
- [x] Check resource completeness and format placeholders; validate all app variants.
- [x] Exercise locale switching, process restart and key screens on the connected Samsung phone.
- Scope, extension guide and remaining limitations: [localization](localization.md), [validation](validation-v42.md).
- [ ] Native-speaker editorial review, full spoken TalkBack journeys and physical pre-Android-13 locale testing.
- [ ] Localize remaining internal engine diagnostics through structured message codes; keep external errors verbatim.

## 0.21.4 — shared language capabilities

- [x] Audit caption, Easy setup, traveler, typed translation, camera/reading, model settings and voice language sources.
- [x] Remove duplicated OpenAI target caps; share searchable names and explicit provider-validated codes.
- [x] Use SDK/server discovery where available and preserve actual local-model restrictions.
- [x] Remove unknown-model and empty-capability fallback languages; expand truncated OCR/Scribe metadata.
- [x] Scope asynchronous discovery and saved credentials to the configured connection.
- [x] Host coverage, both flavor builds/artifact checks and Samsung picker journeys — [validation](validation-v41.md).
- Evidence and remaining capability boundaries: [language capability map](language-capabilities.md).

## 0.21.3 — Easy setup navigation and visibility

- [x] Share step-by-step header and Android Back handling, including completion.
- [x] Reset fresh entries to the chooser and preserve temporary Downloads return.
- [x] Add a left-edge collapsed Home entry with persisted expanded/collapsed state.
- [x] Host transitions, connected-phone journeys, both flavor builds and artifact checks — [validation](validation-v40.md).

## 0.21.2 — stable manga translations after scrolling

- [x] Replace the too-small text cache with bounded session LRU reuse.
- [x] Reuse translations across harmless whitespace changes; keep real text changes distinct.
- [x] Publish known boxes at fresh positions before waiting on new text.
- [x] Preserve continuous motion sampling and discard stale OCR frames safely.
- [x] Complete phone reading checks, flavor gates and APK checks — [validation](validation-v39.md).

## Screen reading performance follow-up

- [x] Translate adjacent OCR lines as one positioned block where geometry supports it; keep separate balloons separate.
- [x] Retain existing overlay labels as translations arrive instead of rebuilding every box per result.
- [x] Sample scroll motion directly from the RGBA capture plane, avoiding a full-size Bitmap allocation on every check.
- [ ] Measure Manga OCR's autoregressive ONNX decoder and Meiki on the owner's phone with real pages. The pinned Manga export has no cache input; any decoder replacement needs a verified artifact and matching native contract.

## 0.21.1 — caption translation setup regression

- [x] Reproduce installed Nemotron + translator rejected after CC → advanced Translate.
- [x] Unify mode selection and reconcile older saved bridge flags.
- [x] Preserve original CC and integrated cloud routes; retain missing-model checks.
- [x] Verify upgrade, both flavor gates and packaged APKs — see [validation](validation-v38.md).

## 0.21.0 — Easy setup

- [x] Two large Local/Cloud choices with a direct Home and Settings entry.
- [x] Nemotron + Hy-MT2 local preset, existing-model reuse and one missing-model download action.
- [x] Only OpenAI, OpenRouter and Local server in the simplified cloud form.
- [x] Separate minimal Compose pages, provider/model hyperlinks and full Settings escape.
- [x] Key isolation and optional authenticated/unauthenticated compatible HTTPS speech servers.
- [x] FOSS import path and explicit network restrictions.
- [x] Phone layout journeys, both flavor gates and artifact checks — see [validation](validation-v37.md).

## 0.20.1 — readable OCR language controls and reading return path

- [x] Put labelled source/destination selectors directly in Camera and Screen & manga.
- [x] Select compatible OCR readers when the source language changes; preserve explicit Manga/Meiki choices for Japanese.
- [x] Derive destinations from local/cloud translation directions, with clear unsupported-pair feedback.
- [x] Share observable saved OCR choices; prevent stale Camera state overwriting Reading setup.
- [x] Stop old inference on setting changes, preserve the photo, and expose Translate again.
- [x] Return Screen & manga to its Home card in Simple mode; return nested downloads/models to Reading setup.
- [x] Run both flavor gates, artifact checks and Samsung UI journeys. See [validation](validation-v36.md).

## 0.20.0 — colorful cards and simpler feature controls

- [x] Add colored translucent panels, blurred local artwork and a persisted Minimal backup.
- [x] Keep daily caption controls visible and pin Start; move engine setup into a sheet.
- [x] Prioritize typed input/output; centralize translation and voice options.
- [x] Reduce conversation toolbar clutter while retaining History and Face to face.
- [x] Put camera capture/photo actions before the alternate screen-reading feature.
- [x] Pin screen-reading Start; move timing and detailed help into Reading settings.
- [x] Present Local/Cloud setup as large icon tiles and simplify download entry actions.
- [x] Make shared Listen use the saved voice; retain explicit Android/custom routes.
- [ ] Complete TalkBack, large-font, RTL and small-window checks across every provider form.

# Hearth — finish for publication

## Floating service carousel — 0.19.0

- [x] Horizontal paging with neighboring-card previews and previous/next controls.
- [x] Six image-led cards, each with a title, short description and direct action.
- [x] Persist the last selected/used service by stable ID; restore its index.
- [x] Reuse the preference for feature pages and preserve it when entering settings.
- [x] Bundle optimized original artwork for fully offline Home rendering.

## Visual home correction — 0.18.1

- [x] Replace the text-heavy six-row directory with three large illustrated buttons.
- [x] Talk presents two visual options; Translate presents three.
- [x] Remove Home paragraphs and duplicate settings link; retain the toolbar gear.
- [x] Keep feature access within 1–2 taps and preserve classic navigation/themes.

## Simple home and theme choices — 0.18.0

- [x] Direct feature entries, including Face to face and screen/manga reading.
- [x] Home/Back controls and settings access without bottom navigation in Simple mode.
- [x] Shared settings sheet with direct Local/Cloud feature editors.
- [x] Persist Clean, Ink, Sky and the original palettes across app windows.
- [x] Preserve Classic tabs and Organic as user-selectable alternatives.
- [x] Keep settings scroll/state and existing external page IDs.

See [navigation and themes](simple-home.md). Native rendering, animated onboarding
and Vita-style graphics are outside this revision's scope.

## Quick Settings shortcuts — 0.17.0

- [x] Live captions and screen/manga translation tiles, with add-tile controls.
- [x] Reuse saved configuration, permissions and existing capture services.
- [x] Check model/translation setup and show actionable diagnostics on failure.
- [x] Recover existing overlays, prevent conflicting starts and preserve cancellation.
- [x] Local checks only; both tiles available in FOSS without new network permissions.

See [phone shortcuts](quick-settings.md) and [validation](validation-v31.md).

## Settings separation — 0.16.0

- [x] Separate Local and Cloud settings, with local-only destinations in FOSS.
- [x] Split speech, translation, OCR and voice editors into focused Compose files.
- [x] Preserve independent tab scroll and existing saved provider choices.
- [x] Keep appearance/help shared and remove cloud providers from the local model library.
- [x] Separate model installation from caption CC/translation controls.
- [x] Simple home without bottom navigation, with optional Classic tabs (0.18.0).
  The owner simplified the proposal; no mandatory onboarding or preview step.

See [settings structure](settings-ui.md) and [validation](validation-v30.md).

## Manga and books screen overlay — owner direction, 2026-09-19

Research and planned work: [manga/books overlay plan](manga-books-overlay-plan.md),
building on [screen overlay source review](screen-overlay-research-2026-09-19.md).
First OCR/draw-on-page slice is implemented in 0.12.0; cross-app capture and
automatic triggers are not implemented yet. Reuse current local/cloud translation,
models/downloads and shared TTS; focus on translating existing reading apps.

- [ ] **MB-01:** Manual screen/region translation, readable results, Retry and recoverable controls.
- [ ] **MB-02:** Adjustable scroll distance/count plus settle delay, page-change refresh,
  optional Volume Up trigger and Share entry; capabilities depend on the reader.
- [ ] **MB-03:** Better Paddle vertical/layout handling, Manga OCR adapter, Korean reader,
  and verified additional OCR options with accurate cards/downloads.
- [ ] **MB-04:** Reading comfort, history, glossary, accessibility and both-flavor/native/device checks.

Each task's sub-TODOs and visible acceptance criteria are in the linked plan.

- [x] Shared OCR engine interface and native Manga/Meiki adapters alongside Paddle.
- [x] Pinned complete model packages, grouped cards, publisher/license links and downloads/imports.
- [x] Draw around text on captured/imported pages with existing translation/TTS.
- [ ] Owner phone validation of specialist OCR quality and draw workflow.

See [0.12.0 adapter notes](manga-ocr-adapters.md).

Updated 2026-09-13: owner approved an on-device benchmark and traveler release wave.

Ship visible improvements to the working app and preserve cloud BYOK. The owner now explicitly requests a local benchmark; this supersedes the earlier no-benchmark constraint. Keep it inside the app, reuse production adapters, and separate initialization from inference. Avoid speculative native rewrites.

## Voice discoverability — 0.10.1

- [x] Present new TTS models as cards with runtime/language/license facts and publisher/setup links.
- [x] Add explicit Android and Custom playback at all existing manual read-aloud controls.
- [x] Preserve the custom default when configuring or playing Android voices.
- [x] Add caption Custom default and reject unavailable custom routes without a system fallback.

See [v23 checks](validation-v23.md).

## Shared voices and typing — 0.10.0

- [x] Inspect requested tts-bench/Qwen/Chatterbox/Fish sources in ignored research checkouts.
- [x] Add native Supertonic 3, verified model/voice downloads and publisher-layout ZIP imports.
- [x] Share Android/native/self-hosted speech across traveler, camera, typed text and caption choices.
- [x] Add source/result typing page with debounce, stale-result rejection, language swap, clear/copy/play.
- [x] Preserve typing draft and settings scroll across navigation; return to the originating page.
- [x] Add explicit-language self-hosted adapters, credential/response bounds and server setup/source links.
- [x] Test scheduler, model/import, native bounds, HTTP/audio and bridge contracts; validate on phone.
- [ ] Validate actual Chatterbox/Qwen/Fish synthesis on separately provisioned hosts; contract tests alone are not synthesis/quality measurements.
- [ ] Compare sustained multilingual TTS quality and ASR-plus-MT-plus-voice thermals on target devices.

See [voice setup and extension](voices.md) and [v22 validation](validation-v22.md).

## Camera OCR — 0.9.0

- [x] Audit original camera/ONNX code; retain useful CameraX patterns and safe runtime ownership.
- [x] Add PaddleOCR detector/readers with exact model identities, language groups and matching dictionaries.
- [x] Add live camera, capture, photo import, local/cloud text translation, copy controls and lifecycle cleanup.
- [x] Add grouped camera models, public-folder downloads, automatic installation and verified file imports.
- [x] Gate cloud/download actions in foss; request camera permission only on camera use.
- [x] Run native/model fixtures and Android checks; update privacy, attribution and contributor docs.
- [ ] Improve perspective/tilted-text rectification and real-world Arabic number accuracy using representative images.
- [ ] Validate paid cloud camera translation and prolonged live-camera thermals on owner workloads.

See [camera implementation](camera-ocr.md) and [v21 validation](validation-v21.md).

## Publication hardening — 0.8.2

- [x] Fix per-provider encrypted key storage and safe legacy migration.
- [x] Remove sensitive caption logs; restrict system speech to offline matching voices.
- [x] Enforce cloud client flavor gates and refuse credential-bearing redirects.
- [x] Verify packaged native hashes, speech provenance and both flavor permissions.
- [x] Remove generated cache from tracking; pin wrapper checksum and add CI secret scan.
- [x] Update setup, extension, privacy, notices and signing documentation.
- [ ] GitHub publication and stable production signing remain owner release actions.

See [publication audit](publication-audit.md) for final verification evidence.

## Navigation follow-up — 0.8.1

- [x] Put Conversation and Face to face at the top of Home, above caption setup.
- [x] Add a direct Face to face button to the conversation screen.
- [x] Home buttons explicitly open the requested layout; preserve in-screen switching and shared session.

## Release wave — 0.8.0

- [x] Add a direct swap arrow between conversation language selectors.
- [x] Add Face to face from Options, preserving the original conversation view and shared session.
- [x] Rotate the other person's half; provide large Speak/Finish controls and tap-to-open oriented history.
- [x] Add settings for text, originals, keep-awake, history and voice, with saved sheet scroll position.
- [x] Add Google Cloud, Microsoft Azure, DeepL and LibreTranslate text translation with explicit selection, encrypted keys and discovered language directions.
- [x] Test provider parsing/auth, network gating, errors, cancellation and redirects; preserve original text on failure.
- [x] Verify both builds and phone layout/local translation/cloud discovery; see validation-v18.md.
- [ ] Verify successful translations with the owner's Google/Azure/DeepL/Libre account credentials.

## Previous release wave — 0.7.0

- [x] Rename visible app branding to Hearth; new default downloads use `Downloads/Hearth/models` and `files`. Keep custom folders and earlier downloads accessible.
- [x] Add persistent System/Light/Dark appearance and clear home entries for Conversation and Local benchmark.
- [x] Add one-model-at-a-time WAV/text comparison, exact model identities, load/inference timing, transcripts, local saved reports and export.
- [x] Add turn-taking microphone/typed conversation with originals, translations, local history, large text and optional system TTS.
- [x] Keep caption, conversation and benchmark native workloads mutually exclusive through cleanup.
- [x] Audit JNI/pipeline and fix clear-caption translation reloads and premature Stop draining.
- [x] Run final unit/build gates, verify both APKs and exercise new features on the phone; see validation-v17.md.
- [x] Record measured comparisons and limitations in validation-v17.md; add contributor and bug-report templates. GitHub publication remains a separate step.

## Release list, in order

### 1. Easy downloads and installation — RT-01 / RT-07

Status: implemented in 0.2.1; see validation-v5.md for checks and limitations.

- [x] Finish saving new model downloads under `Downloads/Hearth/models` on Android 10+; direct files use the adjacent `files` folder.
- [x] Let existing downloaded translation models install directly inside the app. No export or file-picker round trip.
- [x] Show Downloading / Verifying / Installed and one clear next action; keep manual import for externally obtained files.
- [x] Keep hash checking and show actual failures; never mark a partial file Installed.
- [x] Put raw URL/filename entry behind a separate Direct file download action.
- [x] Keep older downloads usable and correct the storage/help text.

Done when: the owner can download, install and select a model without hunting for
files, and an old completed download works without downloading it again.

### 2. Simple bubble controls — RT-04 / RT-05

Status: implemented in 0.2.1; owner confirmation of reading comfort remains.

- [x] Split the panel into **Appearance** and **CC & translation**.
- [x] Appearance opens with Height, Width, Text size, Background and Position; keep Reset position obvious.
- [x] Make Height visibly resize the reading area, separate from moving the bubble higher/lower. Keep the current comfortable size available.
- [x] Remove competing sizing behavior that makes the slider confusing; retain usable drag/close controls and screen-edge clamping.
- [x] Keep mode, languages, translation on/off and selected model in CC & translation. Move keys/downloads/full model setup out of the bubble.
- [x] Save the user's size/position and apply appearance changes without restarting captions.

Done when: the owner can make the bubble shorter or move it lower immediately,
without scrolling through engine settings or losing the current transcript.

### 3. Smaller local translator, easy to swap — RT-02 / RT-03

Status: catalog and comparison UI shipped, but the 2026-09-23 phone run shows
fast, good-quality offline translation is still unresolved. Follow the active
[speech and translation todo table](model-phase-todos.md), especially M01–M03.
The special HY-MT1.5 2-bit SEQ artifact was tried and cannot run with the
pinned native kernels; the 1.25-bit STQ variant also needs different kernels.
Hy-MT2 Q2/Q3 are now pinned and selectable, with honest size labels, but have
not established a useful phone speed/quality win. The smaller-model goal stays
open under M02 rather than repeating the rejected 2-bit experiment.
Publisher sizes are approximate; these remain 1.8B-parameter models. No new speed
claim has been validated by this project.

### 4. Unclutter setup and models — RT-06 / RT-07 / RT-13

Status: implemented in 0.3.0; see validation-v6.md.

- [x] Keep Start visible and show only audio source, CC/Translate, language pair and the chosen Local/Cloud setup in the primary flow.
- [x] Collapse advanced engine options; remove repeated setup sections and permanent diagnostic clutter.
- [x] Show one translation model selector; move larger Q6/Q8 variants into Advanced rather than six competing choices.
- [x] Show Installed / Download / Use clearly, plus language coverage when requested.
- [x] Keep the successful cloud presets and key configuration behavior intact. Only simplify placement when necessary.
- [x] Fix clipped controls, excessive spacing and unreadable Arabic/large-text layouts encountered in these screens; avoid a wholesale design-system rewrite.

Done when: a configured user can start without scrolling through a long technical
form, and can tell which model is active and how to change it.

### 5. Reading comfort — RT-09

Language-picker polish shipped in 0.4.0 (validation-v8.md):

- [x] Shared native-name/flag pickers for spoken CC and translation languages in app and overlay.
- [x] Search in the app, scrollable overlay picker with temporary sizing and restored settings position.
- [x] Use existing model capability sets; connect supported hints and label Auto-only/fixed adapters.
- [x] Expose all local translation targets and preserve old preferences.
- [x] Add picker selection semantics, named sliders, unified switches and accessible bubble movement actions.
- [ ] Complete an auditory TalkBack pass on a device with the service installed; current phone has none.

- [ ] Keep previous text readable and make Previous lines easy to find.
- [ ] Keep history steady while reading, with a clear Back to live action.
- [ ] Make paused/loading/error states visible without sound; keep TTS optional.
- [ ] Preserve readable Arabic text and accessible Stop/Recover controls in the compact bubble.

Done when: captions remain readable long enough, older lines are accessible, and
the bubble does not grow over the video as text arrives.

### 6. Package the improvements — RT-14

- [ ] Run the repository's existing required gates; build and verify both APK flavors for delivery.
- [ ] Briefly exercise the changed flows and confirm saved keys/models survive upgrade. No exhaustive new test infrastructure.
- [ ] Update only affected screenshots, setup/storage instructions and release notes.
- [ ] Deliver the APK and concise device checks; resolve the GitHub destination when actually publishing.

Done when: the owner can install the update and immediately try the improvements.
Do not hold the release for every possible model, language or device combination.

## Immediate overlay corrections — 0.4.2

- [x] Make tap-through a session-only opt-in, ignoring older saved true values on a new session.
- [x] Model-based spoken-language data, explanations next to the field and selectable rows only; no coverage list masquerading as a picker.
- [x] Wire Qwen's already-supported language option through Kotlin/JNI/sherpa, keeping Auto available.
- [x] Read actual local Whisper weight capabilities; never offer multilingual choices for English-only weights or blanket hints for unknown cloud models.
- [x] Restore Clear previous text beside pause/stop; clear the held history view, pending recognition/translation and spoken output.
- [x] Keep local ASR weights loaded on Clear and reconnect cloud recognition to discard the previous video's server-side audio.
- [x] Finish APK/device verification and deliver; see validation-v10.md for the final record.

## Conversation mode — original plan (implemented in 0.7–0.8)

The unchecked RT-16–19 items below preserve the original design checklist; they
are not a current completion ledger. The release-wave checklists above and
validation-v17/v18/v19 record delivered behavior. Outstanding work: paid-provider
account verification, auditory TalkBack, and broader lifecycle/device coverage.

See [Conversation UI and delivery plan](conversation-mode-plan.md) for the screen
wireframe, permissions, existing-code gaps, failure behavior and acceptance checks.
These are sequential feature slices; they do not block publishing working captions.

### RT-16 — Talk and type in two languages

- [ ] Add one Conversation entry on Home and a dedicated screen with two language chips and Speak/Finish buttons; reuse the current language pickers.
- [ ] Separate in-app capture from mandatory overlay permission/display; explain why Android still requires RECORD_AUDIO for device playback.
- [ ] Validate recognition and translation in each direction using existing capabilities, including Auto-only adapters.
- [ ] Preserve original and translated text under stable turn IDs; resolve the cloud output-only transcript gap before advertising paired history for that route.
- [ ] Add Type instead and visible preparing/listening/translating/error states; serialize speaker changes without loading duplicate large models.

### RT-17 — Keep the exchange readable and saved

- [ ] Save finalized originals immediately and attach translations transactionally to the same turn; record interrupted work truthfully after restart.
- [ ] Add History with continue, rename, delete and explicit text export/share; show the save-history preference and honor it.
- [ ] Keep scroll steady with New messages; preserve position after Options and add a large Show-to-other view.
- [ ] Keep text app-private, exclude it from automatic cloud backup when labeled device-only, and prevent late results from recreating deleted history.

### RT-18 — Speak translated replies

- [ ] Extend existing TTS with readiness/completion/error/cancellation and actual voice-language checks; never substitute an unrelated language.
- [ ] Add per-message Play/Stop and optional final-only automatic speech, initially off.
- [ ] Stop/suspend microphone input during playback and discard buffered playback audio; return to explicit tap-to-speak afterward.
- [ ] Enforce offline voice selection for local mode and explicit BYOK cloud selection; preserve readable text when voices are missing.

### RT-19 — Accessible conversation and delivery

- [ ] Verify TalkBack language/action labels, stable focus, optional final announcements and tap controls without required hold/drag gestures.
- [ ] Check large fonts, independent RTL text blocks, landscape, one-way-only language support and lifecycle interruption.
- [ ] Exercise paired history after restart, translation retry, save-history-off and TTS feedback prevention with focused checks.
- [ ] Run existing gates, both APK flavors and release verification; confirm overlay controls and saved captions configuration still work.

The original scope excluded a benchmark; the owner later approved the benchmark
shipped in 0.7.0. No telemetry or broad JNI rewrite was introduced. Existing model downloads, key storage and speech bindings are reused.

## OSS model expansion — 0.5.0

See [model expansion plan](oss-extension-plan.md) and [validation-v11.md](validation-v11.md).

- [x] Fix continuous Nemotron speech starving final-only translation.
- [x] Prepare translators early; do not expire the first caption while weights load.
- [x] RT-20: optional play-only ML Kit, explicit pack download/remove and local bridge.
- [x] RT-21: Soniox v5 source/translation streams, encrypted BYOK and parser fixtures.
- [x] RT-22: family-specific coverage and a concrete model contribution guide.
- [x] RT-23: pinned TranslateGemma native family/template, download/import choice and host inference.
- [x] RT-25: Moonshine English local profiles, Tiny phone check; Scribe v2 cloud adapter.
- [ ] Soniox/Scribe account checks; broader pair/device coverage and TranslateGemma joint phone check.
- [ ] RT-24: LiteRT-LM Gemma 4 and alternative Nemotron ONNX/QNN remain optional.

The separate HY-MT1.5 2-bit SEQ artifact fails in the pinned native runtime; the
publisher's required kernel is not available there. Keep it out of the catalog.
HY-MT1.5 Q4/Q6/Q8 and Hy-MT2 Q2/Q3/Q4/Q6/Q8 are catalogued. The local quick
benchmark compares installed speech and translation models on-device; see
[local benchmark](local-benchmark.md) and the
[2026-09-23 phone smoke results](benchmark-phone-smoke-2026-09-23.md). Results remain on-device and export only
when requested. Long-session thermal testing and telemetry remain deferred.

## Existing work to preserve

Qwen/Nemotron startup fix; optional bounded local translation; foreground-service
controls; retained caption history; encrypted keys; speech-only cloud model
filtering; source/target language metadata; no-network foss flavor. These are
working features, not a fresh list of things to rebuild. The download and bubble changes are recorded in validation-v5.md; versionCode/
versionName alone do not mean an APK was delivered.

## Deferred, not release requirements

- RT-08: broad settings/state refactor. Make only local fixes needed by the visible UI.
- RT-10: telemetry, 30-minute sustained performance program, GPU/NPU backend work.
- RT-11: cloud/BYOK redesign or another provider/model-catalog audit without a reported bug.
- RT-12: new diagnostics/export infrastructure. Retain existing real errors and useful diagnostics.
- RT-13 remainder: full navigation/design-system rewrite and exhaustive localization project.
- RT-15: sign-language recognition research/prototype. Earlier request retained; separate from this speech-app release.

No extra tool or feature gets added just because it might be useful. Each code
change should fix a concrete user-visible issue or serve a named task above.
Retain existing integrity, cancellation and offline rules;
short functional checks do not mean hiding failures or skipping required gates.

## RT-26 — Model library and source navigation (0.5.1)

- [x] Group simple setup as Speech, Translation and Cloud; keep Whisper/Vosk in Speech and Marian in Translation.
- [x] Put publisher, file links and installation steps beside the matching model. Label publisher archives requiring packaging.
- [x] Group translation quantizations by family; distinguish browsing from the active translator.
- [x] Show the selected cloud provider’s key and docs; collapse unrelated batch/voice controls.
- [x] Reuse source/install panels in advanced setup and expose local translation for compatible cloud STT.
- [x] Keep the model groups reachable while scrolling; preserve each group’s scroll position.

RT-30 now installs catalogued publisher archives directly on the phone. Existing
manifest/hash/path checks are retained; a user-created ZIP is no longer needed.

## RT-27 — Language picker opening position (0.5.2)

- [x] Open app, overlay and language-pack lists at their current selection.
- [x] Start filtered results at the top; return to the selection when search is cleared.
- [x] Preserve manual scrolling while the picker remains open.

## RT-28 — Cloud connection spacing (0.5.3)

- [x] Minimum 2.dp top padding and consistent 8.dp vertical gaps for shared cloud settings.
- [x] Wrap provider/action rows; space documentation buttons and model details.

## RT-29 — Direct model-family chips (0.5.4)

- [x] Show all supported speech families as quick chips within Models → Speech; open on the active engine.
- [x] Show translator families as quick chips in shared translation setup, with only the browsed family's controls visible.
- [x] Put Marian's legacy import behind its own chip; keep active model labels distinct from browsing.
- [x] Retain the active translation quantization when returning to its family; wrap chips with accessible selected states.

## RT-30 — Public downloads and on-phone model installation (0.6.0)

- [x] Download originals directly to Downloads/Hearth, with a persistent custom-folder picker.
- [x] Keep download / installation progress in a foreground notification across page navigation.
- [x] Automatically verify and unpack catalogued Moonshine/Qwen archives and install Nemotron GGUF; generate internal metadata on the phone.
- [x] Automatically install catalogued translation GGUF downloads; retain an explicit Use model action so background completion cannot change an active session.
- [x] Remove export/re-import instructions and computer packaging steps from supported model cards.
- [x] Identify Moonshine's exact February 2026 runtime package; do not confuse the release-collection page's date with its asset date or advertise the latest streaming architecture.
- [ ] Additional one-button catalogs for legacy Whisper/Vosk and custom Qwen 1.7B exports remain separate; their existing imports still work.


## RT-38 — Five primary screens and launcher artwork (0.11.0)

- [x] Replace Home shortcuts with Captions, Talk, Translate, Camera and Settings tabs.
- [x] Keep Conversation and Face to face within Talk, sharing languages/history/voices.
- [x] Preserve per-tab navigation, saved drafts and scrolling; keep existing overlay deep links.
- [x] Keep inactive camera/voice/translation screens disposed; explicit captions service controls remain unchanged.
- [x] Integrate the generated A/ع launcher artwork from the branding branch for both flavors.
- [x] Add direct cloud speech and text translation entries to Settings and update setup documentation.
- [x] Phone layout, release/flavor checks and publication cleanup; see [validation](validation-v24.md).

## Screen reading — 0.13.0

- [x] Cross-app foreground capture + movable recovery handle + notification controls.
- [x] Draw one region, reuse OCR/translation/voice engines, bounded session history.
- [x] Settled page changes, optional accessibility distance/burst/Volume Up controls.
- [x] Share image/text entry and multi-file ONNX import.
- [x] Real Android Paddle/Manga/Meiki native inference checks.
- [ ] Bubble-by-bubble translation placement and better dense-page grouping.
- [ ] Per-reader presets, glossary and persistent reading history.
- [ ] Broad manga corpus, mixed panel order and full TalkBack/RTL usability checks.

See [screen reading](screen-reading.md) and [validation](validation-v26.md).

## Installation permissions — 0.13.1

- [x] Remove the optional reading Accessibility service and its volume/scroll controls.
- [x] Keep manual/draw capture and adjustable settled page-change detection.
- [x] Migrate retired reading modes to page changes; explain the change in setup.
- [x] Verify packaged manifests, including service binding permissions, for both flavors.
- [ ] Confirm acceptance on the reporting phone via browser/My Files with Play Protect enabled.

The 0.13.0 scroll/Volume Up completion entries above are historical and superseded
by this permission reduction. See `docs/validation-v27.md` for current evidence.

## Positioned reading page — 0.14.0

- [x] Keep OCR boxes through translation; translate each box with existing providers.
- [x] Render replacements over their source boxes, including drawn-area offsets.
- [x] Live transparent layer, independent lock handle, touch pass-through, text/TTS controls.
- [x] Adjustable visual movement sampling and settling; clear stale placements without an Accessibility service.
- [x] Bound work, retain provider errors, reject stale results, test geometry/alignment.
- [ ] Group nearby lines into semantic bubbles/paragraphs for translation context.
- [ ] Artwork-aware background reconstruction and dense-page ordering.

## Shared translation choices — 0.15.0

- [x] Reuse one chooser across text, conversation, captions, camera and reading setup.
- [x] Show all local artifacts and cloud connections with readiness and pair coverage.
- [x] Route missing model setup directly to the requested translation artifact.
- [x] Add an explicit use-across-Hearth action; preserve existing choices on upgrade.
- [x] Reuse the bounded caption bridge for cloud text translation and legacy finals.
- [x] Keep integrated cloud translation selectable and prevent double translation.
- [x] Cover route precedence, cloud direction filtering and persistence with host tests.
