# VI Translator compared with Hearth

Research snapshot: 28 November 2026. Hearth `main`: `bc6823b8ec82`.

The [29 November feature matrix and roadmap](vi-translator-hearth-roadmap.md) compares the current upstream revisions and separates Hearth's published builds from the local OBS and live OCR changes. The source details below describe the original snapshot.

## The useful distinction

VI Translator is built around **reading text that is already visible in a game**, translating it, and positioning the result over that game. Hearth covers a broader set of inputs and outputs: speech, captions, text, camera and screen OCR, translation, TTS, desktop integrations, and Android TV. VI does not provide a replacement for Hearth's speech or TTS pipelines.

The most promising ideas are independent tracking of changing screen regions, presentation rules that reduce flicker and stale subtitles, and small TV receivers driven by a phone or PC. Its game-specific formatting, capture sources, and translation-memory design are useful references. None of this establishes that VI is faster or more accurate on Hearth's workloads; no side-by-side inference or device benchmark was run for this report.

## Implemented in Hearth

Hearth now shares its pinned PaddleOCR readers across Android and desktop. Desktop has a Live text mode that rechecks each region, keeps valid translations visible during refresh, and can read local OBS inputs. A separate read-only OBS Browser source draws the current text with its positions. Android screen reading slows automatic samples under thermal pressure. See [OBS setup](../obs-setup.md) for the workflow. The implementation uses Hearth code and the public OBS WebSocket protocol.

## All eight repositories

These are the public repositories returned by GitHub's organization API at the time of the audit. They are cloned under the ignored `new-research-polish/` directory. The client-core repository appeared during this research and is included.

| Repository and inspected commit | What it does | Comparison with Hearth |
| --- | --- | --- |
| [vi-translator-desktop](https://github.com/vi-translator/vi-translator-desktop/tree/a54e8a99ec61) `a54e8a99ec61` | Rust/Tauri desktop app: reads game windows, capture cards and OBS sources; displays translated regions locally, through OBS or on TV. Includes game-specific UI, formatting and snapshot controls. | Hearth Desktop handles speech, text, OCR, TTS, system audio and OBS caption output. Its screen reader is primarily page-oriented. An OBS **input** and game-region handling would add something; a second OBS output would duplicate an existing capability. |
| [vi-translator-client-core](https://github.com/vi-translator/vi-translator-client-core/tree/3a0eabf86fed) `3a0eabf86fed` | Newly extracted shared Rust core, FFI bindings, game profiles and TV pages. The host supplies captured images and OCR; the core coordinates recognition, presentation, translation and pairing. | This is the most relevant engineering reference for Hearth's shared pipeline. It is not itself an OCR model. It has an AGPL license and uses a different FFI/package and ownership model from `common-jni`. |
| [vi-translator-android](https://github.com/vi-translator/vi-translator-android/tree/192aa3b8e1dc) `192aa3b8e1dc` | A phone reads console video via PS5/Xbox remote play or a supported capture card, uses ML Kit Latin OCR, translates with the shared core and sends output to TV. | Hearth can read other apps' screens and has a broader set of local OCR and translation options. VI's capture adapters and thermal-aware pacing are interesting; phone builds do not bundle its offline MT model for new lines. |
| [vi-translator-ios](https://github.com/vi-translator/vi-translator-ios/tree/dc6a7b397100) `dc6a7b397100` | SwiftUI host for the Rust core, using Vision OCR and PS5/Xbox input; iPad can use an external capture card. It forwards captions to TV. | Hearth has no equivalent iOS app. The integration shows one possible later platform port; it is not an iOS system-wide overlay, and iOS background behavior limits continuous operation. |
| [vi-translator-android-tv](https://github.com/vi-translator/vi-translator-android-tv/tree/edf30f11852c) `edf30f11852c` | Thin paired TV receiver; draws translated text over an input when overlay permissions work, with an in-app HDMI `TvView` fallback on supported TVs. | Hearth already has an Android TV experience and phone setup. A phone/PC-driven **caption receiver** is a different feature and fits the owner's preference not to run local models on TVs. |
| [vi-translator-webos-tv](https://github.com/vi-translator/vi-translator-webos-tv/tree/8fea8376238e) `8fea8376238e` | LG webOS receiver. The app displays the selected HDMI input inside itself and layers captions on top. | Hearth has no native webOS client. A separate lightweight receiver could extend its reach, subject to real-TV compatibility and distribution testing. It is not a universal overlay across other webOS apps. |
| [vi-translator-tizen-tv](https://github.com/vi-translator/vi-translator-tizen-tv/tree/11908b69ba4a) `11908b69ba4a` | Samsung Tizen receiver with in-app HDMI playback, remote navigation and LAN discovery. | Hearth has no native Tizen client. Useful platform and remote-control reference, but its LAN pairing and transport need a different security design before adoption. |
| [vi-translator-web](https://github.com/vi-translator/vi-translator-web/tree/77c269d3b207) `77c269d3b207` | Multilingual marketing/setup site with localization validation, RTL layouts and setup illustrations. | This is not a web translation engine. Hearth already has an actual [browser extension](../../integrations/browser-extension/README.md); VI's localization and setup presentation are the useful ideas here. |

At these revisions, Android and iOS pin the desktop repository's `a54e8a9` core. The new client-core was extracted from that core. Its `src/` matches that snapshot except for TV-server changes associated with the extraction. Do not assume an older installed VI build uses the newest client-core revision.

## How VI's pipeline works

```text
game window / capture card / remote-play frame / OBS source
       -> choose configured game areas
       -> preprocess crops; host OCR reads them
       -> stabilize each area and check translation memory
       -> translate changed lines; discard superseded work
       -> presenter decides when each result appears and disappears
       -> local window / OBS / paired TV
```

The core's [area configuration](https://github.com/vi-translator/vi-translator-client-core/blob/3a0eabf86fed/src/config.rs#L77) and [presenter](https://github.com/vi-translator/vi-translator-client-core/blob/3a0eabf86fed/src/engine.rs#L315) are tailored to known game layouts. That is different from a general manga bubble detector, document understanding model, or speech recognition system. It can be very effective on its intended content without automatically generalizing to arbitrary apps or manga.

Its mobile OCR source is also much narrower than its interface languages: Android uses the Latin-script ML Kit recognizer and iOS explicitly requests `en-US` Vision OCR. The shared target list has 20 languages, including Arabic; the desktop offline list has eight language pairs. The advertised 33 languages refer to the interface. See [Android recognizer](https://github.com/vi-translator/vi-translator-android/blob/192aa3b8e1dc/app/src/main/kotlin/app/vitranslator/phone/read/MlKitRecognizer.kt), [iOS recognizer](https://github.com/vi-translator/vi-translator-ios/blob/dc6a7b397100/App/Core/VisionRecognizer.swift) and [target list](https://github.com/vi-translator/vi-translator-client-core/blob/3a0eabf86fed/src/langs.rs#L35). Hearth must keep its Arabic, Latin, CJK and other existing OCR paths rather than treating VI's English-oriented assumptions as universal.

## What Hearth should take

### 1. Independent, stable regions for live video and games

VI maintains per-area sequence and presentation state. It can keep a current translated line visible, prefer fresh subtitle work over menu work, and discard work for a superseded line. A bounded display-lag rule prevents an old translation from holding the next one indefinitely. See [presenter](https://github.com/vi-translator/vi-translator-client-core/blob/3a0eabf86fed/src/engine.rs#L315) and [translation queue](https://github.com/vi-translator/vi-translator-client-core/blob/3a0eabf86fed/src/engine.rs#L2195).

Hearth already has Android [movement and recurring-animation detection](../../app/src/main/java/com/sal7one/transiber/reading/ReadingMotion.kt), manual capture, generation checks, bounded frame processing and an [OCR translation cache](../../app/src/main/java/com/sal7one/transiber/ocr/OcrTranslationCache.kt). These should remain. Desktop [screen reading](../../desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/DesktopScreenReading.kt) defaults to a 1-second poll and a 350 ms whole-region settle check, and waits for the reading job; a moving scene can therefore keep it from publishing a result.

**Proposal:** add a live-region mode beside the existing page/snapshot mode. Track region identity, content revision and last-known placement independently. Update or invalidate only a changed region, prioritize visible lines, drop stale results, and keep manual snapshots independent of automatic motion cancellation. Keep the existing bounded queues and native-handle cleanup rather than copying VI's unbounded Rust channels. Test continuous video, a scrolling article, an animated news ticker and a static page separately.

### 2. A TV as a display, not an inference computer

VI's three TV clients demonstrate a phone/desktop-to-TV model: the processing device reads and translates, and the television renders the result with its geometry. The LG and Samsung apps use HDMI *inside their app*; Android TV can sometimes overlay other inputs or use `TvView`. Those capabilities depend on the television and operating system.

**Proposal:** build a separately authorized, read-only companion transport for caption or OCR events and reusable thin renderers. Let the user choose which session is shared and pair/revoke each TV. Do not expose Hearth's existing loopback-only service to the LAN: [its service contract](../service-api.md) deliberately leaves network access to a separate broker. Android FOSS must remain permission-free and cannot use a network receiver unless that product policy is explicitly changed. Validate webOS/Tizen app distribution, HDMI restrictions and actual hardware before promising support.

VI's approach is not ready to copy as the security boundary: its [TV server](https://github.com/vi-translator/vi-translator-client-core/blob/3a0eabf86fed/src/tv_server.rs) listens on all interfaces, and the [Tizen client](https://github.com/vi-translator/vi-translator-tizen-tv/blob/11908b69ba4a/js/app.js#L249) uses HTTP with a token in the URL. Its discovery code also sends a pairing code to scanned hosts. This is a source-code observation, not a demonstrated exploit. Hearth should use an explicitly enabled bridge with authenticated, encrypted transport, scoped and revocable credentials, and no secrets in URLs, while testing what each TV supports.

### 3. Conditional preprocessing for difficult text

VI's [OCR preparation](https://github.com/vi-translator/vi-translator-client-core/blob/3a0eabf86fed/src/ocr.rs#L82) brightens coloured text, inverts it to dark-on-light and enlarges small crops. It normally invokes the host recognizer twice, with a third pass under certain failure conditions, then chooses or combines results. This is a practical way to deal with outlined subtitles and changing backgrounds, but multiple OCR calls can also increase latency and power use.

**Proposal:** prototype preprocessing behind Hearth's existing OCR interfaces, ideally one pass on easy crops and a conditional retry when confidence or frame history warrants it. Measure English, Arabic, Japanese and mixed text independently. Preserve the original image and geometry; never turn a recognizer exception into an empty success. The VI Android/iOS wrappers currently log some OCR failures and return an empty list, which conflicts with Hearth's error contract.

### 4. Better formatting and game-aware translation

VI keeps button icons and colour segments, recognizes certain on-screen speaker labels, and provides game-oriented translation context and Arabic dialect options for applicable LLM providers. These are **visual labels**, not microphone speaker diarization. Hearth already samples background/text colours for screen translation and supports multiple translation routes, including Arabic-oriented models, so the opportunity is richer semantics rather than a new translator pipeline.

**Proposal:** represent a translated region as styled text runs plus protected placeholders for icons, names and numbers. Keep right-to-left isolation, source geometry and a user-controlled glossary. Consider optional game context and dialect profiles through existing providers. Keep ordinary screen reading usable without a game profile. Extend Hearth's existing [portable JSON setups](../setup-bundles-and-portable-workflows.md) for regions and styles before considering VI's remotely updated QuickJS game scripts, which add executable-code and latency concerns.

### 5. A careful persistent translation memory

VI maintains persistent and reviewed translations, normalizes game text, uses indexed fuzzy matches and can reuse coloured/icon-bearing templates. Its [matching code](https://github.com/vi-translator/vi-translator-client-core/blob/3a0eabf86fed/src/memory.rs#L332) limits candidates and compares similarity; the cited check does not explicitly ensure that changed numbers or negation have the same meaning. This is a possible correctness risk inferred from the code, not a measured error rate.

Hearth's current OCR cache is bounded, exact after normalization and session-local. A persistent layer could help recurring game or website text, but must be scoped by language pair, context and translator/model; offer deletion/export and bounded storage; and avoid silently substituting approximate results when names, numbers or negation differ. Start with exact and user-reviewed matches; treat fuzzy reuse as a separately tested option.

### 6. New capture inputs and transparent diagnostics

- **OBS source input:** VI takes screenshots from an OBS source, which helps when a capture device is already owned by OBS. Hearth already has [OBS caption output](../obs-setup.md); the input is the new part.
- **Capture cards:** VI's Android card path requires the OS to expose the device as an external Camera2 camera. Its OpenGL path converts selected video frames to CPU-readable pixels with `glReadPixels`; that conversion is not proof of GPU-accelerated OCR or translation. Measure copies and battery cost before adoption.
- **Thermal response:** VI's [Android reader](https://github.com/vi-translator/vi-translator-android/blob/192aa3b8e1dc/app/src/main/kotlin/app/vitranslator/phone/read/Reader.kt#L94) reduces frame sampling as thermal status rises. Hearth can test adaptive pacing with visible status rather than silently falling behind.
- **Live timing:** VI tracks recent OCR, translation and ready times. Hearth should add per-stage capture, queue, OCR, translation and presentation timings to its existing benchmarking work, with dropped/stale-frame counts and device temperature where available.
- **Image-aware snapshots:** VI optionally sends a picture to an image-capable provider and covers configured private regions first. If Hearth adds this, it should be explicit opt-in, redact before network transmission, show the provider/cost implications, and keep its local OCR-plus-text route. Image output can be inaccurate or slower.

Remote-play integration, iOS and additional TV platforms are larger product decisions, not prerequisites for improving Hearth's current Android/desktop reading. Third-party console-streaming code and backend-hosted game translation packs were not audited or copied.

## Things not to import wholesale

- **The local MT backend as a supposed speed upgrade.** VI uses Xenova OPUS-MT ONNX on supported desktop builds. Its decoder is greedy and explicitly has no KV cache; it copies the encoder state during decoding. Hearth already has Marian/OPUS, CTranslate2/QuickMT, Jisr and other translation paths. Compare the same model and sentences on the same device before claiming either implementation wins.
- **Phone offline claims.** At the inspected revisions, VI's mobile builds use stored/reviewed translations locally but use a configured online provider for unfamiliar lines. Hearth's existing Android local-model routes are a material advantage.
- **The whole shared runtime without an integration review.** Its unbounded channels, synchronous recognizer callbacks, errors converted to empty readings in some paths, runtime scripts and different native interfaces conflict with Hearth requirements. Its [iOS reader](https://github.com/vi-translator/vi-translator-ios/blob/dc6a7b397100/App/Run/Reader.swift#L62) also gives up on a slow read and starts a new dispatch queue without proving the old call terminated; preserve Hearth's explicit cancellation and ownership rules instead.
- **Weaker model integrity or secrets handling.** VI pins its model revisions and hashes the large ONNX files, but its code does not apply the same hash check to every supporting file. It also serializes provider settings in its configuration. Retain Hearth's pinned integrity checks, private credential storage and policy boundaries.
- **General performance conclusions.** VI describes reading around four frames a second on its phone path; a 250 ms frame interval alone can exceed Hearth's 200 ms goal before OCR and translation. That is an architectural observation, not a measurement of either app.

## License and provenance

The inspected current desktop, client-core, Android and iOS repositories declare AGPL-3.0; Android TV, webOS, Tizen and the website declare MIT. Check notices and dependencies separately: a repository's top-level license does not automatically cover every bundled font, image, translation pack or dependency.

The desktop repository's historical [`v1.3.9` license](https://github.com/vi-translator/vi-translator-desktop/blob/v1.3.9/LICENSE) and core manifest are MIT. That snapshot already contains versions of the OCR preprocessing and presenter. Only code actually present at that revision is covered by that historical grant; the current core has substantial subsequent changes. Preserve attribution and verify provenance and dependencies before reusing any code. Reusing or distributing later AGPL code needs a deliberate license review; moving it into a subprocess or IPC does not by itself settle that question. Independent implementation of an idea and copying protected code are different decisions.

The chiaki-ng and mbedtls submodules were not initialized or independently reviewed. Downloaded game profiles, server-side reviewed translation packs and external services are outside these eight repositories. No model weights were downloaded, no provider calls or app builds were run, and no device was controlled for this report.

## Where the work would live in Hearth

| Concern | Existing starting point | Boundary to preserve |
| --- | --- | --- |
| Android capture and overlay | [ReadingOverlayService](../../app/src/main/java/com/sal7one/transiber/reading/ReadingOverlayService.kt), [ReadingMotion](../../app/src/main/java/com/sal7one/transiber/reading/ReadingMotion.kt) | Projection consent, touch-through, manual snapshots and motion exclusions. |
| Android OCR and translation coordination | [CameraOcrController](../../app/src/main/java/com/sal7one/transiber/ocr/CameraOcrController.kt), [OcrPageTranslation](../../app/src/main/java/com/sal7one/transiber/ocr/OcrPageTranslation.kt) | Existing provider selection, queue bounds, errors and stale-work checks. |
| Desktop screen input | [DesktopScreenReading](../../desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/DesktopScreenReading.kt), [DesktopScreenCapture](../../desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/platform/DesktopScreenCapture.kt) | Separate screen input from OBS output; keep cancellation and native resource ownership serialized. |
| Shared contracts and native work | [hearth-core](../../hearth-core/) and [common-jni](../../common-jni/) | Share portable region/event contracts and measured image-processing primitives where useful; do not change `com.sal7one.common_jni` bindings or require Rust for unrelated engines without evidence. |
| External output | [desktop integration](../../desktop-integration/README.md), [service API](../service-api.md) | Preserve loopback-only service and scoped credentials; design any TV relay separately. |
| Benchmarking | [Android benchmark package](../../app/src/main/java/com/sal7one/transiber/benchmark/) | Isolate heavy native runs, report failed/timed-out models accurately, and add OCR/video cases instead of assuming speech scores measure screen translation. |

## A fair benchmark before adoption

Use the same short recorded clips and the same installed models/provider for both pipelines. Include English-to-Arabic game subtitles, Arabic and English mixed screen text, small outlined captions, Japanese manga text, moving video behind stable subtitles, an animated ticker, scrolling articles and rapid scene changes. Separate cold startup from warm operation and cached from new translation.

For each case record capture-to-first-correct-display and capture-to-final-display p50/p95, stage timings, OCR word/character error, translation correctness, missing/stale regions, flicker, dropped work, peak memory, power and thermal behavior. Pay particular attention to numbers, names and negation in cache hits. Run on an Android ARM64 phone and on matching desktop hardware; assess TV transport separately. The owner's 200 ms target should be evaluated end-to-end for a defined workload, not inferred from frame rate or build flags.
