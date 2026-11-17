# Milestone 4 · Android, GPU translation and release

Result: Game mode on Android phones and tablets (for mobile games and remote-play apps), fast
local translation on PC graphics cards, honest published results, and a release.

Read [`README.md`](README.md) first. Milestones 1–3 must be merged (G12 needs only M1's core).

---

## E12 · Android

Android already has screen translation with an overlay
(`app/src/main/java/com/sal7one/transiber/reading/`). Game mode on Android reuses the shared
`GameSubtitlePipeline` from `hearth-core`; only the source (screen capture) and the drawing are
Android code.

`foss` has no network permissions (`AGENTS.md`). Everything in E12 except G12.3 works in both
flavors. G12.3 (sending captions to a TV) is **play only** and must be gated like other network
features (`ByokPolicy.FEATURE_BYOK`; read how existing network features check it).

### G12.1 · "Game subtitles" in Android screen translation (L)

**Read first.** `docs/screen-reading.md` (the whole user flow and its rules);
`app/src/main/java/com/sal7one/transiber/reading/ReadingOverlayService.kt`,
`ReadingCaptureFrames.kt`, `ReadingMotion.kt`, `ReadingTranslationView.kt`, `ReadingBoxLayout.kt`;
`common-jni/src/main/java/com/sal7one/common_jni/ocr/PaddleOcr.kt`;
`app/src/main/java/com/sal7one/transiber/ocr/OcrModels.kt`.

**Do.**
1. A third workflow next to **Websites & apps** and **Japanese manga**: **Game subtitles**.
   Setup asks for the game's language (OCR reader chosen with `OcrScript.forLanguage`, same
   models as Android already downloads), the area (reuse **Draw area**; offer the `AreaPreset`s
   as buttons), and the translation target (shared with the other workflows).
2. Capture: from the existing projection, deliver frames of the area at up to **8 per second**
   (setting 4 / 8; battery note), cropped before conversion to ARGB, using the existing frame
   path in `ReadingCaptureFrames.kt`. Hide Hearth's own overlay during capture exactly as the
   existing flow does, so OCR never reads Hearth's own text.
3. `AndroidPaddleLineReader : LineReader` wrapping `PaddleOcr` (it returns `OcrLine`s; map to
   core `TextLine`).
4. Run `GameSubtitlePipeline` with the saved translator through Android's existing translation
   path. Draw captions with the existing overlay views: cover the subtitle box (or above/below),
   touch-through as the existing setting says.
5. Stop/pause/notification controls as the existing service has; stopping joins the pipeline.

**Tests.** JVM unit tests for the reader adapter (row mapping) and for the area-to-capture crop
math. The owner tests on the phone (never use `adb`); write exact test steps in the report.

**Gate.** Android gate in `README.md` section 5, plus
`./gradlew :app:assemblePlayQa :app:assembleFossQa` and `python3 scripts/verify-release.py`
before giving the owner an APK.

---

### G12.2 · Official remote-play and cloud apps on Android (S, needs the owner)

**Do.** With the owner: try Game subtitles over **PS Remote Play** (Android), the **Xbox** app's
remote play, and **Xbox Cloud Gaming**. Android blocks capture of windows marked secure (they come
out black); record for each app whether the picture is captured and how well Game mode reads it.
Write results in `docs/game-mode/consoles.md` ("Android"). If an app is black, say so plainly in
the Android setup screen for that case; do not try to work around a secure window.

---

### G12.3 · Phone to TV (M, play flavor only)

**Goal.** A phone running Game subtitles can send its captions to Hearth TV Display, like the PC.

**Do.** Port the LAN caption server (G7.1) behaviour to Android as a foreground-service-bound
server that runs only while Game subtitles run and the user turned it on, with the same routes,
tokens and limits (`protocols.md` section 2). Pairing a TV uses the same "type the TV's address
and code" dialog. Gate the whole feature off in `foss` (no `INTERNET` permission there anyway;
the UI must not show it).

**Tests.** JVM tests reusing the G7.1 test cases where possible.

---

## E13 · Faster translation on PC graphics cards

Local translation today runs on the CPU on Windows. GameTranslator's best quality comes from
paid cloud models; Hearth can match that quality locally if a 2–4 B translation model runs on the
GPU. Read `docs/desktop-cuda.md` first: it explains the existing (unvalidated) CUDA path for
GGUF translation, which needs an installed CUDA Toolkit and bundles NVIDIA's ~500 MB cuBLAS, and
the separate Nemotron CUDA backend, which bundles no NVIDIA library.

Rule 2.1.9 applies to every GPU test (see the machine notes for the check).

### G13.0 · Choose the GPU route for translation (M, investigation)

**Do.** Measure and compare, then **ask the owner** with your recommendation:

| Option | What to find out |
| --- | --- |
| **Vulkan** build of the llama.cpp translation library | Build needs the Vulkan SDK (`glslc`); runtime needs only the GPU driver (works on NVIDIA, AMD and Intel). Can the SDK be fetched pinned without administrator rights, like `scripts/desktop/fetch-cuda-toolkit.py` does for CUDA? Speed on the owner's NVIDIA GPU. |
| **CUDA with NeMo's cuBLAS stand-in** | The Nemotron backend links NeMo-Speech.cpp's own matrix kernels instead of cuBLAS (`docs/desktop-cuda.md`, "Nemotron on NVIDIA GPUs"). List the cuBLAS functions llama.cpp's pinned ggml-cuda imports and compare with the stand-in's exports (`kernels/cublas_shim.cu` in the NeMo checkout). If they match, no NVIDIA library needs bundling. |
| **Existing `--cuda` path** | Needs an installed CUDA Toolkit (administrator) and bundles cuBLAS/cuBLASLt. |

Measure, for TranslateGemma 4B and HY-MT 1.5 (both in the catalogue) on a 12-word subtitle line:
CPU milliseconds vs GPU milliseconds (median of 20), video memory used, first-load time. Record
in `docs/game-mode/results.md`.

**Stop condition.** Do not start G13.1 until the owner picks an option.

### G13.1 · Build the chosen route (L)

**Do.** Implement the option the owner chose, following the patterns of the Nemotron CUDA work:
pinned build inputs, a manifest receipt the loader checks, the GPU library loaded only when the
user chooses GPU, **no silent fallback to CPU** (a GPU request fails with the reason), and the
device list in the Translation settings. Real-model test opt-in like
`DesktopNemotronRealSmokeTest.realNemotronTranscribesOnAnNvidiaGpuAndNeverFallsBack`.

**Done when.** On the owner's Windows PC, Game mode's translation latency with the GPU translator meets
T4 with a 2–4 B model, and the result is recorded in `results.md`.

---

## E14 · Documentation, results and release

### G14.1 · User documentation (M)

**Do.**
1. `docs/game-mode.md` (user guide, linked from the top-level `README.md` Guides table): what
   Game mode does; Windows/macOS setup; choosing a window, marking the area, presets; languages
   and models; placements (caption window, over the subtitle, above/below); spoken lines;
   profiles and glossaries (with the CSV format); second screen and TV; consoles (routes A/B/C
   with what was verified); capture cards (HDCP note); hotkeys; privacy (what stays on the PC,
   what a cloud translator receives, what the LAN stream shares); troubleshooting (black window
   in exclusive full screen, firewall prompt, TV without HDMI access).
2. Update `docs/desktop.md` ("What runs" table) and `CHANGELOG.md`.
3. Every claim in the docs must be backed by a test or a recorded owner check; untested things
   are listed as untested.

### G14.2 · Published results (S)

**Do.** `docs/game-mode/results.md`: the corpus `report.json` numbers against targets T1–T9
(`README.md` section 1), the machine and engines, OCR and translation speed tables, console
route results, and a plain list of what was not tested. Numbers come from runs, never estimates.

### G14.3 · Release (M)

**Read first.** `docs/releasing.md`; the release history (`gh release list`); the conventions
the last Windows release used (separate tag `desktop-vX.Y.Z`, installer unpacked with
`msiexec /a` and self-checked from the unpacked copy because installing needs administrator
rights).

**Do.**
1. Security pass before building: re-read `LanCaptionServer`, the TV pairing server, every
   helper's command and stdin parsing, and the credential storage of console registrations,
   against the rules in `README.md` section 2 and `protocols.md`. List what you checked in the
   report. Run a secret scan (Gitleaks if installed; otherwise a pattern scan of the diff since
   the last release, and say so).
2. Desktop version → `1.1.0` (`desktopApp/build.gradle.kts`); build and check the Windows MSI on
   the owner's Windows PC (`python scripts/desktop/check-packaged.py`; unpack with `msiexec /a` and run
   `Hearth.exe --self-check` from the copy).
3. The Mac DMG, the Android QA APKs (if G12 shipped) and the TV Display APK are built on the Mac
   that holds the shared QA key (D7). Coordinate through the owner.
4. Release notes say what is new, what was verified on which hardware, and what was not.
   Upload installers, `SHA256SUMS`, provenance JSON and validation files, as the 1.0.8 release did.
5. Update the `README.md` download table.

**Done when.** The release page exists, its download links return files whose SHA-256 match
`SHA256SUMS`, and the README links to it. Ask the owner before publishing (outward-facing).
