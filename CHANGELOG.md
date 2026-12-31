# Changelog

## Unreleased

- Android and desktop can [set up TinyASR for English and Arabic](docs/models/tinyasr.md#english--arabic)
  together. Keep both packs installed and switch the spoken language between sessions.
  Android FOSS supports the same choice through offline imports.

## Android 0.34.0 · build 130 and Quest 0.7.0 · build 9

- Android and Quest automatically select packed ARM I8MM for verified Cohere Nano Q8 and Nemotron 3.5 Q8 CPU sessions on compatible devices. Existing models and CPU fallbacks remain available.
- [Samsung app replays](docs/benchmarks/2026-12-29-production-i8mm/README.md) took 28% less time for Cohere and 27% less for Nemotron. Loading took longer. Nemotron made one additional error in 140 words.
- [Quest](docs/releases/quest-0.7.0.md) adds local Nemotron 3.5 to both editions and shows the active CPU path. Headset performance is unmeasured.
- [Android downloads and upgrade notes](docs/releases/0.34.0.md) cover in-place upgrades from 0.33.0 and the older 0.30.6 signing change.

## Android 0.33.0 · build 129 and Hearth Bench 2.2

- **Fresh install required when moving from 0.30.6.** The QA signing certificate changed. [Read the installation guide](docs/installing-qa.md) before removing an existing copy. [Download 0.33.0](https://github.com/Sal7one/Hearth/releases/tag/v0.33.0).

- ARM64 Android users can choose **tstt (experimental)** in advanced speech settings. Parakeet 110M and Conformer Small recognize English. Cohere Nano supports 14 languages. All three return complete phrases. Easy setup and existing selections stay unchanged.
- Hearth Bench now compares 25 speech options across 17 backends. Reports track the implementation and model file so a change in weights is visible.
- [Samsung S22 Ultra measurements](docs/benchmarks/2026-12-29-android-speech/README.md) cover five languages and a 100-clip English comparison. The faster speech.cpp builds are benchmark experiments.

## Android 0.32.0 · build 128

- Easy Setup recommends **Speed and accuracy** for English on ARM64 phones. **Faster captions** shortens how long a line can stay open during continuous speech. Both use Parakeet 110M and can end a line after a short pause.
- Choose Parakeet Unified for another English recognizer, Cohere Nano Q8 for names and 14 languages, or TinyASR for live drafts. Install one model at a time. Existing models and manual timing choices stay available.
- The shorter Whisper Small Q5_1 CPU window cut English decoding time from 113.20 to 52.84 seconds on one Samsung. See [Android measurements](docs/benchmarks/2026-12-28-hex/data/production-android.md) and the [model setup guide](docs/models/gguf-speech.md).

## Desktop and Quest · source builds

- Windows x64 supports Parakeet and Cohere Nano Q8 on CPU and optional Vulkan with CPU fallback. Apple silicon uses CPU. [Windows results](docs/benchmarks/2026-12-28-hex/data/production-windows.json) cover the production file decoder.
- Both Quest editions can import the three new English speech options for local subtitles. Quest + can also download them. [Quest setup](quest/README.md#live-presets) covers the models and USB import.

## Android 0.31.0 · build 127 · awaiting QA signing

- Choose **TinyASR live captions** in setup. Play downloads the selected pack. FOSS imports a two-file ZIP. Try [12 setup presets](docs/setup-bundles-and-portable-workflows.md#tinyasr-presets) for Spanish, Russian, Chinese and Arabic. Hearth Bench adds two English-capable packs for CPU comparisons.
- [Android candidate notes](docs/releases/0.31.0.md) · [Current signed Android download](https://github.com/Sal7one/Hearth/releases/tag/v0.30.6)

## Desktop 1.1.0 · 2026-12-27

- Stream [Telegram TinyASR](docs/models/tinyasr.md) captions on Windows x64, Apple silicon and Intel Macs. Pick one of 38 speech packs, choose a language and follow draft text as the speaker talks. A Spanish captions preset is included.
- Keep recognition dialects and writing systems separate from language selection for translation and reading aloud. File transcription returns finalized lines.
- [Installers and checksums](https://github.com/Sal7one/Hearth/releases/tag/desktop-v1.1.0) · [Release notes](docs/releases/desktop-1.1.0.md) · [Verification](docs/desktop-native-verification.md)

## Android 0.30.6 · build 126 · 2026-12-21

- Use sentence context to translate English and Arabic phrases that span two captions. [Release notes](docs/releases/0.30.6.md)

## Android 0.30.5 RC4 · 2026-12-14

- Add Cohere Transcribe 2 and Nano on ARM64. Pair Nano with NVIDIA Nemotron 3 to follow up to eight numbered speakers. Optional suggestions infer names from English or Arabic introductions during the session.
- Start preparing local translation during speech recognition. QuickMT English ↔ Arabic now uses INT8 with the existing model files. [See the host measurements](docs/benchmarks/2026-12-14-caption-translation.md).
- Publish live captions as recognition changes. For video subtitles, use PP-OCRv6 Tiny for English or Chinese and the Tiny detector with the v5 reader for Arabic.
- Fix shared C++ audio buffers, job cleanup on exceptions and JNI array handling. Include eight importable model presets and individual Play and FOSS QA APKs for all supported architectures.
- [Release and downloads](https://github.com/Sal7one/Hearth/releases/tag/v0.30.5-rc.4) · [Setup and known limitations](docs/releases/0.30.5-rc.4.md)

## Desktop 1.0.8 — 2026-11-16 · First Windows build

- Publish the first Windows x64 installer. It captions what the PC plays through WASAPI process loopback, leaving Hearth's own voice out, or a microphone, and offers 76 of the 77 catalogue models: every local engine except Chatterbox, whose English output is wrong on Windows. [Release](https://github.com/Sal7one/Hearth/releases/tag/desktop-v1.0.8).
- Run Nemotron 3.5 on NVIDIA GPUs on Windows: 172 ms for 10 s of audio on an RTX 5070 against 2,018 ms on the CPU, with the same transcript. It needs an RTX 30-series or newer card and the NVIDIA driver; no NVIDIA library is bundled. The driver compiles the GPU code once on first use. [Details](docs/desktop-cuda.md#nemotron-on-nvidia-gpus).
- Add `Hearth --serve`, a service on this computer that other local apps can ask to transcribe, translate and speak with the setups saved in Hearth. Clients are approved by name, and several saved setups can be served at once. [Contract](docs/service-api.md).
- Add `scripts/desktop/doctor.py`, which checks a computer for the desktop build, names what is missing and can run the remaining build steps.

## 0.30.4 draft — 2026-11-10

- Open Android presets directly from Home and Captions. Choose a task and languages, see exact models and missing download size, then apply the verified setup.
- Show a checking state while Android loads saved speech models. Initialize the native runtime and preferences concurrently off the UI thread.
- Add measured model speed to Android and desktop. Keep reference tests separate from on-device results and compare matching workloads. Prioritize saved reader files during desktop startup.

## 0.30.3 draft — 2026-11-10

- Add the PP-OCRv6 Manga reader for Android and desktop. Fast lines reads horizontal and vertical Japanese and Chinese from a 23.23 MB model pack. It publishes outlines first, then recognizes crops in parallel with one model session. The bubble, Koharu and neural cleanup readers remain available.
- Add the pinned QuickMT v2 Japanese→English translator to the Android and Apple silicon model libraries. Desktop Reading shows the OCR time and supports choosing Japanese or Chinese when the new reader is selected.

## 0.30.2 draft — 2026-11-10

- Keep compact manga results when the detailed detector finds no readable regions. Reduce native Manga OCR input preparation while preserving the model input and recognized tokens.
- Use a preallocated macOS system-audio queue. Filter 44.1 and 48 kHz WAV input before downsampling in desktop imports and the Android benchmark. Optimize the shared Common JNI NV21 converter without changing RGB results for valid packed inputs.
- Update cloud speech request formats, provider links and model sources. Include the [compact OCR](docs/research/compact-ocr-manga.md) and [translation](docs/research/compact-translation.md) evaluations.

## 0.30.1 — 2026-10-25 · Screen translation touch-through

- Allow scrolling and tapping the underlying app when screen translation uses Match page colours and image cleanup. The floating controls remain interactive.
- Publish Android 0.30.1 (build 116) and Desktop 1.0.4 together with individual installers and checksums. [Release](https://github.com/Sal7one/Hearth/releases/tag/v0.30.1).

## 0.30.0 · Screen translation and desktop 1.0.4

- Add visual colour pickers and solid screen replacement with an eye control. Manual screen translation can finish while video or other content is moving.
- Publish the Apple silicon installer and Android 0.30.0 (build 115) in one release. The macOS build was verified with real Metal speech and English-to-Arabic translation. [Release](https://github.com/Sal7one/Hearth/releases/tag/v0.30.0).

## 0.27.3 — 2026-10-20 · Setup, model families and settings navigation

- Keep settings sheet presentation, scroll position and expanded options when returning from a child page; avoid replaying its opening animation. Preserve nested model/download navigation and explicit Home behavior.
- Simplify STT, translation and TTS setup, retain Advanced controls, group downloads, and support portable JSON setups with independent pipeline stages and model readiness checks.
- Include expanded speech/translation/TTS runtimes and the optional Arabic/English article-speech SDK. Keep experimental model quality, GPU/device performance and hosted Ming limitations explicit in the release notes.
- Preserve the existing signed QA package for updates, verify all ten APKs, and group optional model packs, SDK libraries, presets and evidence on the official release page.
- Correct build-tools 37 signature-report compatibility and disposable-emulator test packaging; retain strict signature, artifact integrity and offline FOSS checks.


## 0.25.4 draft — 2026-10-19 · Optional captions while translating

- Add a saved **Show original while translating** switch beside Translation only on phone and TV. Keep it off by default; enable it to show available source captions until that line's translation arrives, then replace them with translated text.
- Apply the choice consistently to live captions, held history and copying. Preserve hidden-partial preferences, direct translated output and source/target provenance; intermediate English is never presented as original captions.
- Apply the preference without restarting speech, translation or TTS. Keep actual errors visible and retain independent pipeline choices. Deliver signed QA updates with version code 88 and the existing package/certificate.
- Include a primary-source model-family survey: 35 STT entries (32 counted families), 48 translation checkpoints (30 broader lineages) and 41 TTS families/model lines. Record parameter evidence, exact selected artifact bytes, required components, dates, licenses and current Hearth support; provide searchable offline HTML and structured JSON. Quantizations do not inflate counts.

## 0.25.3 draft — 2026-10-19 · Honor translation-only captions

- Keep source captions hidden in Translation only on phones, TVs, held history and copied text, including while translation is pending, blank or unavailable. Preserve the last translated TV subtitle while the next utterance waits; show real errors and a neutral waiting message.
- Carry explicit source/target/intermediate provenance with each published caption. Integrated translations remain visible; an English pivot cannot masquerade as the requested translation. Keep captions-only mode usable without overwriting the saved translation display preference.
- Preserve raw engine text, final IDs, bounded queues, independent STT/translation/TTS choices and native runtimes. Add presentation and actual controller-publication regression coverage.
- Deliver signed, release-optimized QA APKs with version code 87 through the GitHub draft. The package and signing certificate match the earlier published QA versions for in-place updates.

## 0.25.1 draft — 2026-10-19 · Searchable model explorer and audited sources

- Refine speech, translation, OCR and voice cards while preserving Basic bundles and Advanced controls. Add multilingual, multiword search, precise installed/precision filters, compact tuning, useful empty states and selectable offline source addresses.
- Show original model cards, pinned artifact pages and actual licenses. Audit the real installer catalog with bounded, unauthenticated publisher metadata and HTTP probes; retain existing artifact integrity pins. Keep model-source clicks separate from verified downloads.
- Require verified bytes or trusted installer receipts for catalog installation badges. Isolate damaged packages so a healthy selected model remains usable; keep actual errors visible. Move OCR/voice queue and file work off the main thread.
- Search cloud voices using verified positive language inventories, so a description saying “no Arabic” cannot advertise Arabic support. Keep STT, translation and TTS selections independent, and preserve FOSS network restrictions.
- Prepare a new `v0.25.1` GitHub draft with code 85; preserve the existing `v0.25.0` tag. Correct its initial non-installable unsigned uploads with signed, release-optimized QA APKs using the same package/certificate as 0.23.10. See [release notes](docs/releases/0.25.1.md).

## 0.25.0 draft — 2026-10-19 · Bundles, portable setups and optional GPU engines

- Preserve Hearth's appearance while making Basic mode a compact bundle gallery. Keep full catalogs, model precision choices, custom imports, GPU settings and tuning in Advanced. Speech recognition, optional translation and optional TTS remain independent.
- Import/export bounded, versioned JSON setups with model readiness previews, pinned catalog references and portable custom model digests. Omit credentials, endpoints, weights and device-local paths; resolve missing models through verified download/import.
- Migrate remaining user preferences and encrypted credential envelopes to DataStore, preserving Keystore encryption and existing values. Audit model copies and source grants asynchronously on each process launch; show repair actions and retain full integrity checks before inference.
- Expand downloadable speech artifacts from 33 to 49, including language-specific Moonshine v2, pinned Vosk packages and October's TranscribePsy 250M. Add Index-Translate 2B, 12 direct Marian directions and 30 explicit two-model English pivots. Group model/download details and expose actual installation states.
- Reduce native translation worker/prompt overhead and Marian decoder copies, disable idle speech worker spinning, and fix Whisper first-call/context work. Add optional ARM64 Vulkan Whisper and Vulkan/Adreno OpenCL TranscribePsy and GGUF translation engines, strict runtime reporting and same-input CPU/GPU comparison. Keep CPU defaults and all four CPU architectures for TVs and phones; host compatibility results do not establish Android speed or quality.
- Prepare ten unsigned Release APKs with base application ID `com.sal7one.transiber`, code 84, SHA256SUMS, source archive and JSON examples for a new GitHub draft. Signing is required before installation. Preserve the unrelated older `v0.24.0` draft. See [release notes](docs/releases/0.25.0.md) for evidence and remaining owner checks.

## TV branch · subtitle presentation

- Make the TV caption overlay text-only, removing inline buttons, drag/history controls and the translating/provider bar. Keep phone controls and the separate TV controls activity.
- Default TV subtitles to centered white text with a shadow and no panel/border. Keep a text-panel alternative, and show actual errors as text. Original/Translation/Both display selection remains respected.
- Use a compact 64 dp TV height with a 32 dp minimum and 8 dp remote adjustments. Preserve saved explicit sizes and phone height limits; use Center/Bottom position choices independently.

## 0.23.10 — 2026-10-16 · TV dashboard, phone setup and remote controls

- Replace the permanent TV setup cards with large Start Hearth and Stop Hearth actions. Put Speech, Language and Voice under a compact setup screen with a fixed Done footer; keep the full interface and every provider available.
- Add locally bundled AI-generated TV/phone artwork and a cinematic overlay preview. Retain separate mobile home/tabs and orientation-specific settings, with Arabic RTL and light/dark layout checks.
- Set new/reset landscape overlays to 80% width / 30% height on TV and phones; retain portrait 85% / 40%, saved custom geometry and bottom anchoring. Keep the existing readable height bounds.
- Include QR phone-assisted OpenAI setup with encrypted transfer and physical TV approval, a remote overlay editor with fixed preview and scrolling categories, Hearth controls and emergency Stop Hearth launcher entries, and a capture toggle tile.
- Preserve saved overlay placement across speech/provider failures and stop caption/reading sessions without launching idle engines. FOSS keeps offline model import and device voices with no network permissions. QA version code 83.

## 0.23.9 — 2026-10-10 · CPU architectures and Android TV

- Build ARMv7, ARM64, x86 and x86_64 APKs for both cloud/local and offline flavors, plus a universal APK per flavor. Keep Android 9 as the minimum and the existing QA identity/signature.
- Ship each architecture's pinned Vosk, ONNX, speech and translation runtimes. Check ELF identity, private exports, dependencies and package hashes for every APK. Use portable ARMv7 kernels and Android's x86 CPU baseline.
- Add a TV launcher entry and banner so Hearth appears on the TV home screen. Keep camera, microphone and touchscreen optional.
- Place home artwork beside its title/button on wide screens so TV and landscape users can reach the feature without scrolling past an oversized image.
- Add an Android native-loading smoke test covering common JNI, Marian, local translation and all speech backend exports. QA version code 82. Execution evidence and firmware limits are recorded in the ABI support guide.

## 0.23.8 — 2026-10-03 · conversation turns and following

- Remove the silent one-minute conversation cutoff. Record until Finish; keep bounded audio queues and preserve finalized text independently of the caption display tail.
- Translate longer turns in bounded requests on one translator, show part progress and preserve the original if a part fails. Treat a native abort during coroutine cancellation as an interrupted turn, with no incomplete translation reported as success.
- Show new conversation cards and follow their growing bottom. Let users scroll back to read older text without the app pulling them down; Latest messages resumes following.
- Keep local/cloud speech and translation selections independent, with no model/runtime replacement. Localize progress in English, Arabic and Chinese. QA version code 81.

## 0.23.7 — 2026-10-03 · caption history SQLite fix

- Fix the SQLite initialization error that prevented opening an empty caption history and saving the first caption. Consume the secure-delete pragma through a query and close failed initialization connections without resetting saved data.
- Add Android native SQLite regression coverage for empty history, saving CC/translation, reopening, translated-only output, deletion and consent rollback on API 28 and 36. QA version code 80.

## 0.23.6 — 2026-10-03 · optional saved captions

- Add Save overlay history in Settings, speech setup and the overlay CC/translation tab. Off by default; saves newly finalized text only, with no audio.
- Keep original CC and translation separately when provided. Mark translated-only GPT/Whisper output honestly; keep unaligned provider runs separate.
- View, rename, select/copy, share, export TXT/JSON and delete past sessions. History is app-private and excluded from backups.
- Serialize bounded text writes on IO without restarting speech or TTS. Guard toggle-off, corrections, delayed translation, Clear/reconnect, queue/storage failure and deletion races. Stop at storage limits without silently removing older sessions.
- Localize controls in English, Arabic and Chinese. QA version code 79.

## 0.23.5 — 2026-10-02 · cloud read-aloud providers

- Add a dedicated cloud voice page for OpenAI, OpenRouter, Google Gemini, ElevenLabs and OpenAI-compatible servers. Keep self-hosted voice setup as a separate option.
- Discover current OpenRouter speech models and ElevenLabs account models/voices; expose provider voice IDs, supported speed/style controls and optional female/male overrides. Localize controls in English, Arabic and Chinese.
- Separate encrypted voice credentials and configuration from STT. Read-aloud remains optional; using a voice in the overlay does not switch local speech models or enable voice output automatically.
- Preserve bounded caption speech, Stop, loudness and audio focus. Decode Google REST audio correctly, wrap legacy PCM once, reject malformed/empty audio, prevent credential redirects and clean up temporary audio across cancellation.
- Include provider research and local fixture tests. Paid provider quality and Android playback remain owner checks. QA version code 78.

## 0.23.4 — 2026-10-02 · compact overlay controls

- Show the settings-header Reset button only in portrait with an actual overlay height below 250 dp. Hide it at 250 dp or above and in landscape.
- Use 85% default width in portrait and 40% in landscape. Keep previously saved custom widths; Reset uses the new defaults.
- Retain fixed height, scrolling captions and live resize previews. QA version code 77.

## 0.23.3 — 2026-10-02 · bounded overlay and quick settings

- Keep captions, settings and language pickers within the chosen overlay height. Long text scrolls inside the bubble; opening settings does not expand it over the video.
- Put Audio third after Appearance and CC/translation. Apply the overlay's text color to shared TTS controls so titles remain readable on dark themes.
- Preview height and width live while dragging, committing once when the gesture ends. Size previews do not write settings or invoke the speech engine on each tick.
- Keep Reset at the front of the settings header, reachable without scrolling. Restore overlay appearance and the active orientation's geometry while keeping selected models, languages, translation, TTS preferences and the live session.
- Remove the legacy height fallback after a portrait save so Reset cannot restore an old tiny height. Localize labels in English, Arabic and Chinese; QA version code 76.

## 0.23.2 — 2026-10-01 · overlay audio controls

- Open the overlay gear directly to Audio: read-aloud on/off, TTS loudness, male/female/default voice preference, engine selection and voice setup. Reuse Speech settings controls and allow preferences to be prepared while TTS is off.
- Add a clearly labeled device media volume slider. It controls the device-wide media stream, not another app's private volume; TTS gain is separate but still subject to the output's base level. Respect fixed volume, hardware steps and output-route changes, surface errors, and never reapply a saved global volume.
- Expand quick settings temporarily so controls are reachable, preserving the saved caption height when closed and fitting small/landscape windows.
- Give cloud read aloud the same transient audio-focus/ducking behavior as local voices. Android/player policy determines whether and how much original media is lowered; no exact source/TTS mixing ratio is promised.
- Check neural voice availability using the requested male/female style, consistently in quick settings and playback, while retaining checksum validation before loading.
- Localize the controls in English, Arabic and Chinese. QA APKs use version code 75; real device mixing remains unverified in this host-only session.

## 0.23.1 — 2026-10-01 · optional read aloud and overlay controls

- Add optional read-aloud settings after speech recognition, with engine, gender preference and volume controls; read aloud stays off by default. Fix Supertonic actually applying the requested voice and system voices falling back within the requested language when gender names are unavailable.
- Bound cloud speech to three waiting lines, retain voice/volume per request, cancel pending work on Stop or disabling read aloud, and surface actual provider/playback failures. Keep synthesized cloud speech out of playback capture.
- Include Standard, Responsive, Eager and custom per-model caption windows. Keep the picker in sync after saving or resetting custom settings.
- Restore the correct saved overlay geometry on rotation and preserve live pause/settings state. Apply saved caption settings to an already running overlay.
- Include experimental Android TV remote controls. Fix Controls staying open and explicit Play/Pause commands being idempotent; phone captions leave media-key ownership with the underlying player. Stop remains among the first notification actions. Real TV validation and a TV launcher listing remain pending.
- Keep Phonon 2's existing pinned model download on v0.23.0 unchanged. QA APKs use version code 74.

## 0.23.0 — 2026-09-30 · Phonon 2 speech backend

- Add the `phonon` speech backend and `phonon-2` profile: English-only parakeet-tdt recognition through sherpa's nemo_transducer adapter in `libhearth_qwen.so`, exported as a new `hearth_phonon_backend_v1` C ABI entry and routed by the speech session.
- Rebuild and re-stage both pinned Android speech runtimes with verified exports, page alignment and dependency lists; record fresh source hashes in the runtime build metadata.
- Add `scripts/speech/phonon-2-export.py` (host-only): verifies Fermion's pinned `phonon-2.bps.tar.zst`, decodes the five-value container to dense fp32 exactly, re-exports encoder/decoder/joiner ONNX int8 with sherpa metadata, and offers greedy TDT transcript verification. Packages import through `make-package.py --profile phonon-2`.
- Wire the Phonon engine into captions setup, language pickers (fixed English), settings chips, artifact browser and localized labels (en/ar/zh). No download button until a converted package is published and pinned.
- Extend speech package/manifest tests (Kotlin, C++ config, Python packager) with the phonon role layout: tokens, joiner, encoder, decoder.
- Convert Fermion's real artifact end to end: the pinned Hearth archive (339,918,748 bytes, sha256 6b6cd464…) transcribes Fermion's LibriSpeech sample exactly through the new backend and now appears in the model catalog, model selector links and benchmark presets like every other speech model. The pinned archive is published on the v0.23.0 release.

## 0.22.16 — 2026-09-24 · screen reading speed

- Group nearby OCR lines into one positioned translation block, reducing translation calls for multi-line bubbles while keeping separate bubbles apart.
- Keep existing on-screen translation labels as new blocks finish instead of rebuilding the whole overlay each time.
- Sample motion directly from the small RGBA capture grid without allocating a full-size Bitmap on each scroll check.
- Add host tests for grouping, geometry, and padded capture-plane sampling. Manga OCR's uncached autoregressive decoder remains a separate device-performance follow-up.

## 0.22.4 — 2026-09-23 · experimental local models and comparison

- Add Xiaomi MiLMMT-46 1B Q4/Q5 as an experimental local translator with pinned downloads, advertised language coverage and its publisher-format native prompt. It is not the Easy setup default.
- Guard the Kotlin/JNI translation prompt protocol so an older native library cannot silently run the wrong prompt.
- Expand the on-device speech and translation comparison to model-supported languages through personal WAV/text samples, retain up to 200 local results, filter history by language or pair, and export timestamped JSON.
- Document publisher-verified June–September model candidates, deployment limits and the small Samsung S22/Mac comparison results. No new speech backend is claimed in this update.

## 0.22.3 — 2026-09-21 · pipeline ownership audit

- Camera/reading and conversation/typed translation now remember their own local model choices; choosing one no longer rewrites the live-caption translator. “Use everywhere” still updates all three groups explicitly.
- Switching between reading and audio overlays waits for the stopped models to finish releasing, with visible progress and a bounded timeout.
- Clearing typed text, invalid setup and same-language input release the previous translator and workload reservation. Results from a cancelled load cannot start obsolete inference or replace current text.
- Read aloud emits one terminal outcome, preserving the actual failure instead of immediately emitting a successful completion; invalid remote voice selections allocate no client.
- Added native handle-isolation, cancellation/retirement and translation-bridge regression coverage. Common native host checks now run with address and undefined-behavior sanitizers.

## 0.22.2 — 2026-09-21

- Fix the simple captions speech selector retaining a local translator when switching or reselecting Cloud; integrated OpenAI/Soniox translation now wins on explicit provider selection.
- Restart streaming connections on explicit provider reselection, and save the provider mode before notifying the caption service.
- Stop audio admission after socket failure, preserve the first provider error, ignore retired-session callbacks, and finish queued audio before ending provider input.

## 0.22.1 — 2026-09-20

- Selecting OpenAI or Soniox streaming now selects its integrated cloud translation route instead of retaining an old local/text translator override.
- Show the integrated provider by name in caption translation settings, with an explanation that no local translator is required.
- Preserve installed model choices and allow an explicitly selected separate translator afterward; ASR-only cloud connections keep their separate translation stage.

## 0.22.0 — 2026-09-20

- Add English, Arabic and Simplified Chinese interface resources across Home, setup, settings, captions, conversation, text/camera/reading translation, models, downloads and voice controls.
- Add a persisted App language choice, including Follow phone, independent of speech and translation languages.
- Support Arabic right-to-left layout, localized accessibility labels and language-picker search/display names.
- Localize overlay controls, authored notification actions and shared model capability explanations while preserving actual provider errors.
- Check resource coverage and format arguments for all three locales in host tests.

## 0.21.4 — 2026-09-20

- Replace OpenAI's three-language restriction with a shared searchable picker and provider-validated language codes in Easy setup and live captions.
- Read ML Kit language choices from the installed SDK; retain server-discovered translation directions and voice capabilities.
- Remove invented language fallbacks for unknown local models and empty conversation capabilities.
- Expand Paddle OCR and Scribe language metadata to their documented model coverage.
- Bind translation discovery results to the current connection revision, hide stale remote-voice choices, and scope saved keys to their API roots.

## 0.21.3 — 2026-09-20

- Make Easy setup header and Android Back retrace confirmation, form and chooser before leaving.
- Start fresh setup entries at the Local/Cloud chooser instead of restoring a stranded branch.
- Collapse the Home Easy setup entry to a left-edge tab and remember its visibility across restarts.

## 0.21.2 — 2026-09-20

- Reuse reading/camera translations across scrolling with a bounded 256-box session cache.
- Ignore harmless OCR spacing differences when looking up an existing translation.
- Restore known boxes immediately at their new positions before translating new text.
- Keep observing every scroll sample until settled, and prevent obsolete OCR frames from completing a newer capture.

## 0.21.1 — 2026-09-20

- Fix selected local translators being rejected after switching from CC back to Translate.
- Reconcile older saved translation flags and share mode changes across Home, advanced settings and the overlay.
- Open translator setup when translation is missing instead of showing a misleading Start CC button.

## 0.21.0 — 2026-09-20

- Add Easy setup on Home and in Settings, with two large Local/Cloud choices.
- Automatically select Nemotron and Hy-MT2 translation; reuse installed files or download the missing pair.
- Offer simple OpenAI, OpenRouter and compatible HTTPS server forms, plus links to keys/models and full Settings.
- Allow keyless Custom Batch speech servers without forwarding an old provider key.
- Preserve the FOSS offline/import-only setup path.

## 0.20.1 — 2026-09-20

- Make Screen & manga and Camera languages directly editable with separate source/destination cards.
- Automatically choose a compatible OCR reader when changing source language; preserve the translation destination.
- Keep Camera/Reading settings synchronized and allow captured photos to be translated again after changing settings.
- Return Screen & manga to its remembered Home card; nested model/download setup returns to Reading.
- Default new installations to Ink + Dark while preserving existing appearance choices.

## 0.11.0 — 2026-09-13

- Replace the crowded Home launcher with five bottom tabs: Captions, Talk, Translate, Camera and Settings.
- Keep Conversation and Face to face together, with independent tab return paths and saved drafts/scroll positions.
- Integrate the generated Arabic/English mascot as the adaptive and round launcher icon in both flavors.
- Put cloud speech and text translation connections directly in Settings; update public setup instructions.

## 0.10.1 — 2026-09-13

- Show TTS model cards with runtime, language/voice coverage, license and publisher/setup links.
- Add separate Android and Custom playback throughout text, camera, traveler/history/presentation and preview controls.
- Preserve the preferred custom engine independently of Android playback/settings, and add caption Custom default.

## 0.10.0 — 2026-09-13

- Add Type to translate with explicit languages, live debounced results, swap/copy/clear and source/result playback.
- Share installed Android, native Supertonic 3 and optional self-hosted voices across traveler, camera and captions.
- Add verified public-folder Supertonic downloads/import, ten voice styles and model-based language choices.
- Add explicit Chatterbox/Qwen/Fish server adapters and setup/source/license documentation.
- Preserve draft/settings navigation state and remove the unknown-language English read-aloud fallback.
- Add native bounds, WAV/import/HTTP, typing scheduler and server contract tests.


## 0.9.0 — camera and photo translation

- Add Camera translate on Home: live recognition, capture, photo import, original
  text, local/cloud translation and separate copy actions.
- Add verified PaddleOCR v5 mobile detector/readers for Latin, Arabic, Chinese/
  Japanese and Russian/Ukrainian/Belarusian groups. Downloads install automatically
  and keep originals in Downloads/Hearth/models; foss supports verified file import.
- Add a dedicated C++ ONNX image adapter with bounded frames, lifetime-safe native
  cancellation and stale-result guards. Preserve actual recognition/provider errors.
- Make camera permissions optional and update privacy, sources and extension docs.
- Show OCR download progress in model setup and cancel blocked download calls when
  the user cancels a transfer. Enforce known OCR download sizes before installation.

## 0.8.2 — publication hardening

- Correct Android Keystore encryption and migrate old speech keys to per-provider
  storage-mode records after successful decryption. Removing one key no longer
  deletes encryption material used by other saved providers.
- Keep system read-aloud on installed offline voices in the requested language.
  Preserve errors when a matching voice is unavailable.
- Remove recognized text and provider response bodies from routine caption logs.
- Enforce offline gates in legacy cloud entry points and disable authenticated redirects.
- Verify packaged native identities and speech build provenance, pin the Gradle
  download checksum, scan Git history in CI, and remove a tracked Python cache.
- Refresh setup, privacy, attribution, extension and release-signing documentation.

## 0.8.1

- Make Face to face visible at the top of Home and directly from Conversation.

## 0.8.0

- Add quick language swap, a split Face to face layout, rotated partner controls,
  shared conversation history and a settings sheet.
- Add Google Cloud, Microsoft Azure, DeepL and LibreTranslate text translation.
  Paid-account success checks are still pending; protocol/mock tests are recorded.

## 0.7.0

- Adopt Hearth branding and Downloads/Hearth, persistent light/dark/system themes,
  two-way conversation, and on-device local model benchmarks.
- Correct translation reset/drain behavior. See the [backlog](docs/BACKLOG.md) and
  versioned validation notes for earlier changes and device evidence.
