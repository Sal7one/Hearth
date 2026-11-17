# Game mode and consoles: start here

This folder is the backlog for **Game mode**: Hearth reads the subtitles a game shows,
translates them, and shows the translation over the game, on a TV or on a second screen.
Consoles (PlayStation 5, Xbox) are first-class sources, not an afterthought. Hearth's speech
captions join in for dialogue that has no subtitle on screen.

It is written for an AI agent that will do the work one ticket at a time. Read this page
completely before your first ticket. Then open only the milestone file your ticket is in.

| File | What is in it |
| --- | --- |
| `README.md` (this page) | Goal, rules, architecture, owner decisions, milestone map, how to work |
| [`protocols.md`](protocols.md) | Exact wire formats: the frame pipe (HVF1), the LAN caption stream, game profiles, the test corpus |
| [`m1-pc-game-mode.md`](m1-pc-game-mode.md) | Milestone 1: desktop OCR, the subtitle pipeline, window capture, the Game screen, translation quality |
| [`m2-couch-and-capture.md`](m2-couch-and-capture.md) | Milestone 2: game audio captions, LAN captions, the TV display app, capture cards |
| [`m3-consoles.md`](m3-consoles.md) | Milestone 3: PlayStation and Xbox sources |
| [`m4-android-gpu-release.md`](m4-android-gpu-release.md) | Milestone 4: Android game mode, GPU translation, documentation and release |

Owner's words that started this (2026-11-17): "consoles are first class customers,
everything is already open source." The comparison that led here is GameTranslator
(gitlab.com/sefflex/GameTranslator); see [Appendix: what we learn from GameTranslator](#appendix-what-we-learn-from-gametranslator).

---

## 1. The goal, in measurable terms

"Better than GameTranslator" means all of these, measured on the test corpus
(`protocols.md` section 4) and recorded in `docs/game-mode/results.md` (you create it in G14.2):

| # | Target | How it is measured |
| --- | --- | --- |
| T1 | **Free and offline.** Every feature works with no account, no API key and no network, using local models. Cloud translators remain optional. | Run the corpus evaluation with the network adapter disabled. |
| T2 | **Line accuracy.** At least 95% of subtitle lines are read exactly (after cleanup) on English corpus clips. | `GameCorpusEvaluation` report, `exactLines / expectedLines`. |
| T3 | **No missed lines.** At least 98% of subtitle lines produce a caption at all. | Same report, `captionedLines / expectedLines`. |
| T4 | **Latency.** From the first frame showing a line to its translation on screen: median ≤ 700 ms, 95th percentile ≤ 1,500 ms with a local CPU translator (QuickMT/CTranslate2). | Same report, `latencyMs.p50`, `latencyMs.p95`. |
| T5 | **No flicker.** No caption is replaced by a different reading of the same line within 1.5 s. | Same report, `flickers` must be 0. |
| T6 | **Light on the PC.** With subtitles unchanged, the pipeline uses under 5% of one CPU core. | `GamePipelinePerformanceTest` (G2.11). |
| T7 | **Any language pair** the chosen OCR reader and translator support, including Arabic output, right to left. | Manual check plus the right-to-left tests in G4.4 and G8.4. |
| T8 | **Spoken lines too.** Dialogue with no subtitle on screen is captioned from the game's own audio. | G6.4 corpus clips with subtitles turned off. |
| T9 | **Consoles.** PS5 and Xbox games work through at least one route each with no reverse-engineered protocol required (official remote-play app or capture card). | M3 acceptance in `m3-consoles.md`. |

Numbers T2–T6 are first targets. If the corpus shows a target is impossible with the
available models, record the measured number and the reason in `results.md`; do not
lower a target silently.

---

## 2. Rules you must follow

These come from `AGENTS.md`, the owner's standing instructions and lessons from earlier
sessions. Breaking one is a failed ticket, even if the code works.

### 2.1 Never

1. **Never copy code from GameTranslator, CouchSubs, chiaki-ng or any AGPL/GPL project into
   Hearth's own modules** (`hearth-core`, `desktop-*`, `desktopApp`, `app`, `common-jni`,
   `hearth-tts`). Hearth is Apache-2.0. Read their documents for ideas; write your own code.
   The only place AGPL code may live is the separate helper `helpers/hearth-console/`
   (decision D1), and only after G10.0 says it is needed.
2. **Never add FFmpeg** in any form (library, executable, Python package, Gradle artifact).
   `AGENTS.md` forbids it. Decode video with the operating system: Media Foundation on
   Windows, VideoToolbox on macOS, MediaCodec on Android.
3. **Never commit** game footage, screenshots of games, recorded frames, model weights,
   keystores, tokens, `local.properties`, built executables or `node_modules`. Corpus files
   live in `build/game-corpus/` (ignored by Git). Game scripts and subtitles are the
   publishers' copyright: never bundle them (decision D4).
4. **Never convert a failure into empty success.** If OCR, capture, a helper or a translator
   fails, the user sees the real reason. No `catch { emptyList() }`.
5. **Never edit these files** (they are hashed into Android runtime receipts):
   `common-jni/src/main/cpp/speech/backends/*`, `scripts/speech/*.cmake`,
   `scripts/speech/build-runtimes.sh`, `common-jni/src/main/cpp/translation/ct2/**`,
   `common-jni/src/main/cpp/translation/bpe-rust/**`, `scripts/translation/ct2/*`.
   Other shared native code (`common-jni/src/main/cpp/ocr/*`, `common-jni/src/main/cpp/translation/*.h`)
   may only change if the Android build and Android tests still pass, and only when a
   ticket says so.
6. **Never make Hearth listen on the network** except the one opt-in, read-only LAN caption
   stream defined in `protocols.md` section 2 (decision D2). The write API, the service
   API and the integration API stay loopback-only.
7. **Never use `adb` or drive the owner's phone or TV** unless the owner asks in the chat.
   The owner tests devices. You prepare builds and instructions.
8. **Never start or change the owner's own installed Hearth or its data folder.** For your
   tests use a scratch data folder with `HEARTH_DATA_DIRECTORY` (see section 6). Some agent
   apps redirect what their processes write under `%LOCALAPPDATA%` (packaged apps on Windows
   do this), so the owner's data could end up split between two places.
9. **Never load a model on a GPU that other work shares** without the check described in the
   machine notes (section 6). On the owner's Windows PC the GPU is shared with other AI services.
10. **Never weaken** model pinning (SHA-256), archive limits, path checks, bounded queues or
    native handle ownership.

### 2.2 Always

1. **Read before you write.** Each ticket lists "Read first" files. Open them. Copy the
   style you see: naming, error messages, how tests are written.
2. **One ticket per commit** (or a few commits for a large ticket). Never mix two tickets.
3. **Tests first when the ticket lists test cases.** Write them, see them fail for the
   right reason, then implement.
4. **Run the gates** in section 5 before every commit. Paste the summary (tests run,
   failed, skipped) into your report.
5. **Bounded everything.** Every queue, buffer, list, string and file you accept has a
   maximum, checked with a clear error.
6. **Cancellation joins work.** When a session stops, every thread, process and native
   handle it started is stopped and joined before `stop()` returns.
7. **Report honestly.** In your report say what you ran, what passed, what you could not
   test and why. "Should work" is not a result.
8. **Stop and ask** when a ticket says "Stop condition", when a decision in section 4 is
   needed, or when you would have to break a rule above.

### 2.3 Commit messages

Follow the repository's existing style (look at `git log --oneline -20`): an imperative
subject under 72 characters ending in ` [skip ci]`, a blank line, then a body that says
why the change exists and what was verified, then the attribution line your environment
gives you. Example subject: `Add the subtitle change gate to the game pipeline [skip ci]`.

---

## 3. Architecture

### 3.1 Data flow

```text
 SOURCES (each a separate helper process speaking HVF1 on stdout)
 ┌───────────────────────────┐ ┌──────────────────────┐ ┌────────────────────────────┐
 │ hearth-window-capture     │ │ hearth-capture-card  │ │ hearth-console (optional,  │
 │ Windows Graphics Capture  │ │ Media Foundation /   │ │ AGPL, PS5 via chiaki-ng)   │
 │ / ScreenCaptureKit (Mac)  │ │ AVFoundation + audio │ │ OS video decoder + Opus    │
 └─────────────┬─────────────┘ └──────────┬───────────┘ └──────────────┬─────────────┘
               │ HVF1: FRAME (cropped BGRA), PREVIEW, AUDIO, STATUS     │
               └───────────────────────┬────────────────────────────────┘
                                       ▼
 desktop-runtime  ── DesktopFrameSource (launches helper, sends REGION/RATE/PREVIEW/STOP)
                                       │ GameFrame (ARGB crop + timestamp)
                                       ▼
 hearth-core (commonMain, pure Kotlin, shared with Android)
   GameSubtitlePipeline
     ChangeGate ─► LineReader (OCR) ─► LineCleaner ─► SpeakerSplit ─► ReadingVoter
       ─► SubtitleTracker ─► TermProtection + TranslationCache ─► translator (PipelineEngines)
       ─► CaptionMerger (+ speech captions from game audio) ─► GameCaption events
                                       │
                                       ▼ exposed as a PipelineSession (GameSession)
 OUTPUTS
   floating overlay (existing) · cover window (new) · OBS page (existing, via observe())
   · LAN caption stream (new, opt-in) ─► browser second screen · Hearth TV Display app (new)
```

On Android (milestone 4) the source is the existing screen capture in
`app/src/main/java/com/sal7one/transiber/reading/ReadingOverlayService.kt`; the same
`GameSubtitlePipeline` from `hearth-core` does the rest.

### 3.2 Where each piece lives

| Piece | Module / folder | Licence | Language |
| --- | --- | --- | --- |
| Pipeline logic (gate, cleanup, voting, tracking, glossary, cache, merger, profiles model) | `hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/game/` (new package) | Apache-2.0 | Kotlin, no platform APIs |
| Pipeline tests | `hearth-core/src/commonTest/kotlin/com/sal7one/hearth/core/game/` | Apache-2.0 | Kotlin |
| Desktop OCR binding (PaddleOCR) | `desktop-runtime/src/main/kotlin/com/sal7one/common_jni/ocr/DesktopOcrNative.kt` + `desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/game/` | Apache-2.0 | Kotlin + existing C++ |
| HVF1 reader, frame sources, session | `desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/game/` (new) | Apache-2.0 | Kotlin |
| Window capture and capture-card helpers | `desktop-media/src/main/cpp/` (next to `system_audio_windows.cpp`) | Apache-2.0 | C++ |
| Game profiles storage | `desktop-data/src/main/kotlin/com/sal7one/hearth/desktop/data/GameProfiles.kt` (new) | Apache-2.0 | Kotlin |
| Game screen and cover window | `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/ui/screens/game/` (new) | Apache-2.0 | Kotlin / Compose |
| LAN caption stream | `desktop-integration/src/main/kotlin/com/sal7one/hearth/integration/LanCaptionServer.kt` (new) | Apache-2.0 | Kotlin |
| TV display app | `tv-display/` (new Android application module) | Apache-2.0 | Kotlin |
| PS5 helper (only if G10.0 says so) | `helpers/hearth-console/` (new, own `LICENSE`) | AGPL-3.0 | C/C++ |

### 3.3 Why helpers are separate processes

The same reasons as the existing PC-audio helper (`desktop-media/src/main/cpp/system_audio_windows.cpp`):
a crash in capture or decoding cannot take Hearth down; the process can be killed to stop
it; native libraries with other licences (chiaki-ng is AGPL) stay outside Hearth's process;
and every source speaks one tested protocol, so Hearth has one reader for all of them.

---

## 4. Owner decisions

Each has a default. Follow the default unless the owner says otherwise in the chat. If a
ticket depends on a decision marked **Ask**, stop at that ticket and ask.

| ID | Decision | Default |
| --- | --- | --- |
| D1 | Licence of console streaming code | Hearth stays Apache-2.0. Anything built on chiaki-ng lives only in `helpers/hearth-console/` under AGPL-3.0 with its own `LICENSE`, `NOTICE` and source offer, and talks to Hearth only through HVF1. Relicensing all of Hearth is the owner's call, never yours. |
| D2 | Hearth listening on the LAN | Allowed for exactly one feature: the opt-in, read-only caption stream in `protocols.md` section 2. Off by default, paired devices only, stops after 2 hours without a viewer. Approved by the owner's "consoles are first class customers" (2026-11-17). |
| D3 | Video decoding | OS decoders only (rule 2.1.2). |
| D4 | Game scripts | Never bundled. Users may import their own per-game glossaries (short term lists). Hearth ships an empty glossary and documents the format. |
| D5 | Default translator for Game mode | The translator already saved in Hearth. If none, offer QuickMT (CTranslate2) for the pair if one exists, else the smallest local GGUF translator that covers the pair. |
| D6 | First console route | Official remote-play apps (PS Remote Play, Xbox app) on the same PC, captured with window capture. Reverse-engineered protocols only if G10.0/G11.0 show the official apps cannot be captured. **Ask** before starting G10.1. |
| D7 | TV app distribution | Same as Hearth's Android QA APKs: debug-signed with the shared QA key the owner keeps in a private repository. Builds that must upgrade on the owner's devices are built on the Mac that holds that key. **Ask** before installing any key on another machine. |

---

## 5. Gates (run before every commit)

From the repository root. On Windows use Git Bash or PowerShell; commands are the same.

```bash
./gradlew -PhearthDesktopOnly=true :hearth-core:desktopTest :desktop-runtime:test :desktop-data:test :desktop-media:test :desktop-integration:test :desktop-service:test :desktopApp:desktopTest
```

If you changed anything in `hearth-core` (it is shared with Android) or `common-jni`, also run
the Android gate (set `ANDROID_HOME` to the Android SDK if there is no `local.properties`;
never commit `local.properties`):

```bash
./gradlew :hearth-core:test :app:compilePlayQaKotlin :app:compileFossQaKotlin
```

On Windows without the privilege to create symbolic links, a few Android unit tests that
create links fail; they are not yours to fix. Report any other failure.

If you changed Python scripts:

```bash
python -X utf8 -m unittest discover -s scripts/desktop -p 'test_*.py'
python -X utf8 scripts/desktop/generate-catalog.py --check
```

If you changed native code or helpers, rebuild the stage you touched and package:

```bash
python scripts/desktop/build-native.py --stage ocr --llama-root build/desktop-dependencies/llama.cpp --ort-root build/desktop-dependencies/onnxruntime-win-x64-1.20.1 --jobs 8
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/desktop/build-media.ps1
./gradlew -PhearthDesktopOnly=true :desktopApp:createDistributable
python scripts/desktop/check-packaged.py
```

`python scripts/desktop/doctor.py` tells you what is missing on a machine.
Run one Gradle or native build at a time on a machine that also serves other work.

---

## 6. Testing without touching the owner's Hearth

```bash
export HEARTH_DATA_DIRECTORY='<a scratch folder outside %LOCALAPPDATA%>'
./gradlew -PhearthDesktopOnly=true :desktopApp:run
```

Delete the scratch folder when done. Never point `HEARTH_DATA_DIRECTORY` at the owner's real
Hearth data folder.

**Machine notes.** Each machine may have a file `docs/game-mode/this-machine.md` that is
**not in Git** (it is listed in `.git/info/exclude`). It holds that machine's paths, the GPU
check, known test failures and anything else local. If it exists, read it before your first
ticket and follow it. Never commit it, never copy its contents into committed files.

Opt-in real-model tests in this repository follow one pattern: they are skipped unless an
environment variable is set (look at `desktop-runtime/src/test/kotlin/com/sal7one/hearth/desktop/runtime/DesktopNemotronRealSmokeTest.kt`).
New real tests in this backlog do the same.

---

## 7. Milestone map

Do milestones in order. Inside a milestone, follow each ticket's "Depends on".
Sizes: **S** about half a day, **M** one to two days, **L** three to five days, for a careful agent.

| Milestone | Tickets | Result |
| --- | --- | --- |
| **M1 · PC game mode** | G0.1–G0.4, G1.1–G1.5, G2.1–G2.11, G3.1–G3.5, G4.1–G4.7, G5.1–G5.4 | A Windows player picks a game window, marks the subtitle area, and reads translations over the game. |
| **M2 · Couch and capture** | G6.1–G6.4, G7.1–G7.4, G8.1–G8.6, G9.1–G9.3 | Spoken lines too; captions on a phone, tablet or the TV; consoles through a capture card. |
| **M3 · Consoles** | G10.0–G10.5, G11.0–G11.1 | PS5 and Xbox through their official remote-play apps; a dedicated PS5 helper only if needed. |
| **M4 · Android, GPU, release** | G12.1–G12.3, G13.0–G13.1, G14.1–G14.3 | Game mode on phones and tablets, GPU translation, documentation, published results and release. |

---

## 8. How to do a ticket

1. Read the ticket completely, then everything under **Read first**.
2. Check **Depends on**: those tickets must be merged.
3. Write the tests listed under **Tests**. Run them; they must fail for the reason the
   ticket expects (missing class, wrong result), not for a typo.
4. Implement exactly what **Do** says. If you find the ticket is wrong about the existing
   code (a file moved, a function has a different signature), adapt to the code as it is and
   say so in your report. If the difference changes the design, stop and ask.
5. Run the ticket's **Run** commands, then the gates (section 5).
6. Check every line of **Done when**. All must be true.
7. Commit (section 2.3). Report: what changed, test counts, what you could not verify.

### Definition of done (every ticket)

- [ ] All **Done when** items are true and shown in your report.
- [ ] New code has tests; new public functions have a one-line KDoc saying what they guarantee.
- [ ] No new warnings in the files you touched.
- [ ] Errors shown to users are full sentences that say what failed and what to do.
- [ ] No rule in section 2 is broken.
- [ ] Docs updated when behaviour visible to users changed (the ticket names the file).

---

## 9. Words used in this backlog

| Word | Meaning |
| --- | --- |
| **Frame** | One picture from a source. In the pipeline it is only the cropped subtitle area, as ARGB pixels. |
| **Area** / **region** | The rectangle of the picture where subtitles appear, in normalized coordinates (0..1) of the full frame. |
| **Reading** | One OCR result for one frame: lines of text with boxes. |
| **Line** | One subtitle line after cleanup. A subtitle may have up to 3 lines. |
| **Subtitle** | What the game shows at once: 1–3 lines plus an optional speaker name. |
| **Caption** | What Hearth shows: the translation of one subtitle (and optionally the original). |
| **Helper** | A small native program that captures or decodes and writes HVF1 to its standard output. |
| **Profile** | Saved settings for one game: area, OCR language, glossary, style, matching executable names. |
| **Corpus** | Recorded HVF1 clips with the expected subtitles, used to measure quality. |

---

## Appendix: what we learn from GameTranslator

GameTranslator (AGPL-3.0, a fork of CouchSubs) was read on 2026-11-17. It has no speech
recognition; it reads subtitles with OCR from PS5 Remote Play (chiaki-ng), Xbox home
streaming, capture cards or the desktop, translates English to Turkish, and sends lines to
TV apps over the LAN. Its Windows core (~9,000 lines of C#, 776 tests) shows which problems
matter. **Ideas we use (in our own code):**

- Read only a calibrated subtitle area, and only when its pixels change.
- Several readings of the same subtitle vote; the best-scoring reading wins.
- Clean OCR noise: controller button labels, stray symbols, common letter confusions.
- Keep a subtitle on screen for a minimum time that grows with its length; clear it only
  after it has been gone for a few frames.
- Drop translations that arrive after their line is long gone; never queue more than one
  waiting line.
- Speaker names are separated and never translated.
- The TV shows the HDMI picture itself (Android TV `TvView`) with captions drawn on top.
- A browser page on the LAN works as a second screen; a QR code opens it.

**What we do not do:** copy its code (licence), bundle its game script packs (copyright;
its own notes say most were machine-translated), commit `node_modules` or binaries, or keep
three separate implementations of the pipeline (Hearth has one shared Kotlin core).
