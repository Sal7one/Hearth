# Milestone 1 · PC game mode

Result: on Windows (and later macOS), a player picks a game window, marks where subtitles
appear, and sees translations over the game, in Hearth's caption window, or in OBS.

Before starting, read [`README.md`](README.md) completely and [`protocols.md`](protocols.md)
sections 1, 3 and 4. Ticket format: **Goal · Depends on · Read first · Do · Tests · Run ·
Done when · Do not**. Sizes: S ≈ half a day, M ≈ 1–2 days, L ≈ 3–5 days.

All new shared code goes in package `com.sal7one.hearth.core.game`
(`hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/game/`). It must not import
`java.*`, `android.*`, `javax.*` or `kotlinx.coroutines` platform dispatchers: it is
compiled for Android and desktop. Tests for it go in
`hearth-core/src/commonTest/kotlin/com/sal7one/hearth/core/game/` and run with
`./gradlew -PhearthDesktopOnly=true :hearth-core:desktopTest`.

---

## E0 · Foundations

### G0.1 · Record the owner's scope approval (S)

**Goal.** `AGENTS.md` lists approved scope. Add Game mode so future agents do not refuse it.

**Depends on.** Nothing.

**Read first.** `AGENTS.md` (whole file).

**Do.**
1. In `AGENTS.md`, directly after the sentence that ends "…the loopback external-app/OBS
   interface are also owner-approved.", add this sentence on its own line:
   `Game mode (reading and translating on-screen game subtitles), console sources through separate helper programs, capture cards, the read-only LAN caption stream and the Hearth TV Display app are owner-approved (2026-11-17); see docs/game-mode/README.md.`
2. Change nothing else. The line "Do not reintroduce the media editor, FFmpeg, …" stays.

**Done when.** `git diff AGENTS.md` shows exactly one added line.

---

### G0.2 · Synthetic subtitle frames for tests (M)

**Goal.** Tests need pictures of subtitles without using real game footage. Build a
deterministic generator.

**Depends on.** Nothing.

**Read first.** `desktop-runtime/src/test/kotlin/com/sal7one/hearth/desktop/runtime/DesktopNemotronRealSmokeTest.kt`
(test style), `desktop-runtime/build.gradle.kts` (test dependencies).

**Do.** Create `desktop-runtime/src/test/kotlin/com/sal7one/hearth/desktop/runtime/game/SyntheticSubtitles.kt`:

```kotlin
package com.sal7one.hearth.desktop.runtime.game

enum class Backdrop { BLACK, GRADIENT, NOISE, BUSY }

data class SyntheticSubtitle(
    val lines: List<String>,            // 1..3 lines, each ≤ 80 characters
    val speaker: String? = null,        // drawn as "SPEAKER: " before line 1 when not null
    val fontSize: Int = 34,             // 12..96
    val outline: Boolean = true,        // 2 px black outline around white text
    val shadow: Boolean = false,        // 2 px offset black shadow
    val textArgb: Int = 0xFFFFFFFF.toInt(),
    val backdrop: Backdrop = Backdrop.NOISE,
    val seed: Long = 1,
)

object SyntheticSubtitles {
    /** ARGB pixels (alpha 0xFF) of a [width]×[height] frame; [subtitle] null renders the backdrop only. */
    fun render(width: Int, height: Int, subtitle: SyntheticSubtitle?): IntArray
    /** Where the text was drawn, in frame pixels, for tests that check boxes. Null when nothing was drawn. */
    fun textBounds(width: Int, height: Int, subtitle: SyntheticSubtitle): java.awt.Rectangle?
}
```

Rules:
1. Use `BufferedImage(width, height, TYPE_INT_ARGB)` and `Graphics2D` with
   `KEY_TEXT_ANTIALIASING = VALUE_TEXT_ANTIALIAS_ON`. Font: `Font("SansSerif", Font.BOLD, fontSize)`.
2. Backdrops, all from `java.util.Random(seed)`:
   - `BLACK`: all `0xFF000000`.
   - `GRADIENT`: vertical gradient from `0xFF203040` (top) to `0xFF806040` (bottom).
   - `NOISE`: per pixel grey value 40..200 random.
   - `BUSY`: `NOISE` plus 40 random filled rectangles and 40 random lines in random colours
     (this imitates a game scene behind the text).
3. Text block is centred horizontally; its baseline of the last line is at 88% of the height;
   line spacing is `fontSize * 1.25`.
4. `width` and `height` are 64..4096, otherwise `IllegalArgumentException`.

**Tests** (`SyntheticSubtitlesTest.kt`, same folder):
- Same input twice gives identical arrays (`contentEquals`).
- `subtitle = null` gives no pixel equal to `textArgb` for `BLACK` backdrop.
- With text on `BLACK`, at least 0.5% of pixels inside `textBounds` equal `textArgb`.
- `textBounds` lies inside the frame and its bottom is between 80% and 95% of the height.
- Invalid sizes throw.

**Run.** `./gradlew -PhearthDesktopOnly=true :desktop-runtime:test --tests "*SyntheticSubtitlesTest*"`

**Done when.** The 5 tests pass on Windows. The generator is in `src/test`, not `src/main`.

**Do not.** Load fonts from files, use network, or write images to disk.

---

### G0.3 · HVF1 reader and writer in Kotlin (M)

**Goal.** One tested implementation of `protocols.md` section 1, used by every frame source
and by the corpus.

**Depends on.** Nothing.

**Read first.** `protocols.md` section 1; `desktop-media/src/main/kotlin/com/sal7one/hearth/desktop/media/DesktopSystemAudioRecorder.kt`
(how the audio helper's pipe is read, `readSystemAudioFrame`).

**Do.** Create `desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/game/Hvf.kt`:

```kotlin
package com.sal7one.hearth.desktop.runtime.game

data class HvfHello(val protocol: Int, val source: String, val width: Int, val height: Int, val fps: Int, val audio: Boolean)
data class HvfFrameHeader(val sequence: Long, val timestampMicros: Long, val fullWidth: Int, val fullHeight: Int)
sealed interface HvfRecord {
    data class Hello(val hello: HvfHello) : HvfRecord
    /** [bgra] has exactly width*height*4 bytes. */
    class Frame(val header: HvfFrameHeader, val x: Int, val y: Int, val width: Int, val height: Int, val bgra: ByteArray) : HvfRecord
    class Preview(val header: HvfFrameHeader, val width: Int, val height: Int, val bgra: ByteArray) : HvfRecord
    class Audio(val pcm16: ByteArray) : HvfRecord
    data class Status(val state: String, val message: String) : HvfRecord
    data object End : HvfRecord
}
class HvfFormatException(message: String) : java.io.IOException(message)

/** Reads one stream. Not thread-safe. Returns null at a clean end of input after END or between records. */
class HvfReader(private val input: java.io.InputStream) {
    fun next(): HvfRecord?
}
/** Writes one stream; used by tests and by the corpus recorder. */
class HvfWriter(private val output: java.io.OutputStream) {
    fun hello(hello: HvfHello); fun frame(...); fun preview(...); fun audio(pcm16: ByteArray); fun status(state: String, message: String); fun end()
}

/** BGRA bytes to ARGB ints with alpha forced to 0xFF. */
fun bgraToArgb(bgra: ByteArray, width: Int, height: Int): IntArray
```

Rules (each must be enforced with `HvfFormatException` and a message naming the problem):
1. First 4 bytes must be `HVF1`, else `"Invalid video helper stream: missing HVF1 header"`.
2. The first record must be HELLO; a second HELLO is an error.
3. `length` > 16 MiB → error. Unknown type → error. Truncated payload → error.
4. FRAME: region inside full frame, sizes 1..4096, payload length exactly `32 + w*h*4`
   (24-byte header + 8-byte region + pixels). Format byte must be 1.
5. Sequences strictly increase per record type; timestamps strictly increase.
6. AUDIO: 2..3,200 bytes, even.
7. HELLO/STATUS JSON: parse with `kotlinx.serialization.json.Json`, refuse unknown keys,
   `source` in `window|capture-card|ps5|xbox`, `width`/`height` 1..8192, `fps` 1..240.
8. Read with a `DataInputStream`-style loop that reads exact byte counts; use little-endian
   (`ByteBuffer.order(ByteOrder.LITTLE_ENDIAN)`).

**Tests** (`desktop-runtime/src/test/kotlin/com/sal7one/hearth/desktop/runtime/game/HvfTest.kt`):
- Round trip: write hello, 3 frames, preview, audio, status, end → read back equal values.
- `bgraToArgb` of `[B=1,G=2,R=3,A=4]` is `0xFF030201`.
- Each rule above has one failing-input test (missing magic, frame before hello, two hellos,
   oversized length, unknown type, truncated, region outside frame, wrong payload size,
   format 2, non-increasing sequence, odd audio length, unknown JSON key).
- Reading stops with `null` when the stream ends cleanly after END.

**Run.** `./gradlew -PhearthDesktopOnly=true :desktop-runtime:test --tests "*HvfTest*"`

**Done when.** All tests pass; `Hvf.kt` has no `TODO`; errors are full sentences.

---

### G0.4 · Corpus evaluation (M)

**Goal.** Measure the targets T2–T5 (`README.md` section 1) on recorded clips.

**Depends on.** G0.3, G1.2, G2.9, G3.1.

**Read first.** `protocols.md` section 4; `DesktopNemotronRealSmokeTest.kt` (opt-in pattern).

**Do.** Create `desktop-runtime/src/test/kotlin/com/sal7one/hearth/desktop/runtime/game/GameCorpusEvaluation.kt`:
1. Skipped unless `HEARTH_GAME_CORPUS=1`. Corpus folder from `HEARTH_GAME_CORPUS_DIR`
   (default `build/game-corpus` relative to the repository root). OCR model folder from
   `HEARTH_GAME_OCR_DIR` (an installed `ocr-latin` card folder). Optional translator from
   `HEARTH_GAME_CT2_DIR` (a QuickMT folder); without it, measure reading only.
2. For each clip folder (sorted): read `clip.json` and `truth.json`, replay `clip.hvf` with
   `HvfFileSource` (G3.1) in **real time** (frames delivered at their timestamps) through a
   `GameSubtitlePipeline` with the clip's area and language. If `HEARTH_GAME_CORPUS_FAST=1`,
   use virtual time instead (clock = frame timestamp, translator off).
3. Collect every `Show`/`Update`/`Clear` with its time. Apply the matching rules in
   `protocols.md` section 4.1 exactly. Write `build/game-corpus/report.json` with the shape
   shown there. Print a one-line summary per clip.
4. The test itself asserts nothing about quality (numbers are recorded, not enforced); it
   fails only when a clip file is invalid or the pipeline reports a `Problem`.

Put the matching logic in a separate class `CorpusScoring` in the same test folder with unit
tests (`CorpusScoringTest.kt`) using hand-made event lists: exact match, near match (0.92),
late caption (after `endMs + 1500` → not matched), flicker detection, false caption.

**Run.** `./gradlew -PhearthDesktopOnly=true :desktop-runtime:test --tests "*CorpusScoringTest*"` (always), and with the environment set for the full evaluation.

**Done when.** Scoring tests pass. With a corpus present, `report.json` is written and its
numbers are reproducible within ±2% on a second run (`FAST` mode).

**Do not.** Commit anything under `build/game-corpus/`.

---

## E1 · Multilingual OCR on desktop

Desktop OCR today reads Japanese only (`docs/desktop-screen-translation.md`). Android
already ships PaddleOCR for Latin, CJK, Arabic and Cyrillic scripts. These tickets bring the
same reader to the desktop.

### G1.1 · Build PaddleOCR into the desktop OCR library (M)

**Goal.** `hearth_desktop_ocr` (DLL/dylib) exports the same `PaddleNative` JNI functions as
Android's `common_jni`.

**Depends on.** Nothing.

**Read first.**
- `common-jni/src/main/cpp/ocr/paddle_ocr.h`, `paddle_ocr.cpp`, `ocr_jni.cpp` (all PaddleNative JNI is in `ocr_jni.cpp`, 4 exports).
- `scripts/desktop/native/CMakeLists.txt`: the `if(HEARTH_STAGE STREQUAL "ocr")` block (around line 90).
- `scripts/desktop/native/ocr.exports`.
- `scripts/desktop/build-native.py`: search for `stage == "ocr"` (export checks for macOS and Windows).

**Do.**
1. In the `ocr` block of `scripts/desktop/native/CMakeLists.txt`, add
   `"${CPP}/ocr/paddle_ocr.cpp" "${CPP}/ocr/ocr_jni.cpp"` to the `hearth_desktop_ocr` sources
   (a new `target_sources(... PRIVATE ...)` line after the manga line one). If the compile
   needs an include path for `../common/lease_registry.h`, add `"${CPP}"` to the existing
   `target_include_directories`.
2. Add `_Java_com_sal7one_common_1jni_ocr_PaddleNative_*` as a new line in `ocr.exports`.
3. In `build-native.py`, macOS branch: add
   `require_exports(installed_ocr, "_Java_com_sal7one_common_1jni_ocr_PaddleNative_", 4)`.
   Windows branch: add `("PaddleNative", 4)` to the tuple list in the `for family, count in (...)` loop.
4. Do not change `paddle_ocr.cpp` or `ocr_jni.cpp`. If they do not compile with MSVC, stop and
   report the exact compiler error (they are shared with Android).

**Run.**
```bash
python scripts/desktop/build-native.py --stage ocr --llama-root build/desktop-dependencies/llama.cpp --ort-root build/desktop-dependencies/onnxruntime-win-x64-1.20.1 --jobs 8
python -X utf8 -m unittest discover -s scripts/desktop -p 'test_*.py'
```

**Done when.** The OCR stage builds on Windows, the export check passes with 4 `PaddleNative`
symbols, `desktop-runtime/native-libs/windows-x64/manifest.json` lists the new DLL hash, and
script tests pass. Report that the macOS build must be repeated on the Mac.

---

### G1.2 · Kotlin binding and the desktop line reader (M)

**Goal.** A desktop `LineReader` backed by PaddleOCR. `LineReader` and `GameFrame` are defined
in G2.9 and `TextLine` in G2.4; if those tickets are not done yet, create these types now exactly
as written there (same package, same fields) and leave the rest of those tickets for later.

**Depends on.** G1.1.

**Read first.**
- `desktop-runtime/src/main/kotlin/com/sal7one/common_jni/ocr/DesktopOcrNative.kt` (how JNI objects load the DLL).
- `common-jni/src/main/java/com/sal7one/common_jni/ocr/PaddleOcr.kt` (Android wrapper: row layout, dictionary mapping).
- `desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopMangaOcr.kt` (model verification and vocabulary loading from resources).
- `desktop-runtime/build.gradle.kts` (the block that copies `common-jni/src/main/assets/ocr` into resources).

**Do.**
1. In `DesktopOcrNative.kt` add, with signatures identical to Android:
   ```kotlin
   internal object PaddleNative {
       init { DesktopNativeLibraries.load("hearth_desktop_ocr") }
       external fun create(detector: ByteArray, recognizer: ByteArray, classes: Int): Long
       external fun recognize(handle: Long, pixels: IntArray, width: Int, height: Int, maxSide: Int): Array<IntArray>
       external fun cancel(handle: Long)
       external fun destroy(handle: Long)
   }
   ```
2. In `desktop-runtime/build.gradle.kts`, extend the `include(...)` list of the OCR asset copy
   with `"latin.json","cjk.json","arabic.json","cyrillic.json","provenance.json"`.
3. Create `desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/game/DesktopPaddleLineReader.kt`:
   ```kotlin
   class DesktopPaddleLineReader(detector: Path, recognizer: Path, script: OcrScript, private val maxSide: Int = 960) : LineReader
   ```
   - `OcrScript` comes from G1.5 (create it now if needed): `LATIN, CJK, ARABIC, CYRILLIC` with the
     resource name of its dictionary (`/ocr/latin.json` …).
   - Before `create`, verify both model files' SHA-256 against the pinned values from G1.3
     (pass them in, or read them from the card). Mismatch → `IllegalStateException("The OCR model … failed its checksum; download it again")`.
   - `read(frame)`: if `frame.width` or `frame.height` > 2048, downscale by the smallest integer
     factor that fits (average each block), run OCR, multiply boxes back. Map each native row
     `[x, y, w, h, confidence×10000, index…]` to `TextLine(text, OcrRect(x,y,w,h), confidence/10000f)`
     with the dictionary; check indices are in range (`IllegalStateException` otherwise); drop blank texts.
   - One native handle; calls serialized with a `Mutex`. `cancel()` calls `PaddleNative.cancel`.
     `close()` destroys exactly once (use an `AtomicLong` handle like Android).

**Tests** (`DesktopPaddleLineReaderTest.kt`): without a model, check that a wrong checksum is
refused before any native call (use a temp file), that oversized frames are downscaled
(test the scaling helper as an `internal` function), and that `close()` twice is safe.

**Run.** `./gradlew -PhearthDesktopOnly=true :desktop-runtime:test --tests "*PaddleLineReader*"`

**Done when.** Tests pass; the class compiles; no Android imports.

---

### G1.3 · Model cards for the four PaddleOCR readers (M)

**Goal.** Users can download the OCR models from Hearth's Models screen on desktop, with the
same pins as Android.

**Depends on.** G1.2.

**Read first.**
- `app/src/main/java/com/sal7one/transiber/ocr/OcrModels.kt` (`OcrCatalog.detector` and the four `readerProfiles` with `OcrAsset(...)`: id, repository, revision, bytes, sha256).
- `desktop-data/src/main/kotlin/com/sal7one/hearth/desktop/data/MangaPageCard.kt` (how a non-pipeline OCR card is declared with `stage = null`).
- `desktop-data/src/main/kotlin/com/sal7one/hearth/desktop/data/DesktopModelLibrary.kt` (constructor list that adds `mangaLinePageCard()` etc.).
- `desktopApp/src/desktopTest/kotlin/com/sal7one/hearth/desktop/DesktopMoonshineCatalogParityTest.kt` (how a desktop test reads Android sources to prove the pins match).

**Do.**
1. Create `desktop-data/src/main/kotlin/com/sal7one/hearth/desktop/data/GameOcrCards.kt` with
   `fun paddleOcrCards(): List<DesktopModelCard>` returning cards `ocr-latin`, `ocr-cjk`,
   `ocr-arabic`, `ocr-cyrillic`. Each card has two artifacts: the shared detector
   (`ocr-detector`, `PP-OCRv5_mobile_det_onnx`) and its recognizer, each with URL
   `https://huggingface.co/PaddlePaddle/<repository>/resolve/<revision>/inference.onnx`,
   the pinned byte count and SHA-256 copied **exactly** from `OcrModels.kt`.
   Languages: copy each profile's language set. Licence: Apache-2.0. `stage = null`.
   Platforms: `windows-x64`, `macos-arm64`.
2. Add `paddleOcrCards()` to the catalog list in `DesktopModelLibrary`'s constructor.
3. Create `desktopApp/src/desktopTest/kotlin/com/sal7one/hearth/desktop/DesktopPaddleCatalogParityTest.kt`
   that reads `../app/src/main/java/com/sal7one/transiber/ocr/OcrModels.kt` as text, extracts
   every `OcrAsset("ocr-…", "<repo>", "<rev>", <bytes>, "<sha>")` with a regex, and asserts
   each desktop artifact has the same five values. Skip (Assume) if the Android file is absent.

**Run.** `./gradlew -PhearthDesktopOnly=true :desktop-data:test :desktopApp:desktopTest`

**Done when.** The four cards appear in the desktop catalog, the parity test passes, and
existing catalog tests (`DesktopSettingsTest` card counts) are updated **only** in the
expected count, with a comment naming G1.3.

**Do not.** Edit `desktop-data/src/main/resources/desktop-models.json` by hand (it is generated;
these cards are Kotlin-declared like the manga cards).

---

### G1.4 · Real OCR smoke test (S)

**Goal.** Prove the desktop reader reads rendered subtitles correctly.

**Depends on.** G0.2, G1.2, G1.3, G2.4.

**Do.** `desktop-runtime/src/test/kotlin/com/sal7one/hearth/desktop/runtime/game/DesktopPaddleRealSmokeTest.kt`,
skipped unless `HEARTH_PADDLE_SMOKE=1`; model folder from `HEARTH_SMOKE_PADDLE_DIR` (an
installed `ocr-latin` card). Render these 6 English lines on all 4 backdrops at 1344×227
(24 cases): "The museum opens at nine in the morning.", "Get in the car, we're late!",
"I told you, Lamar. Not today.", "Follow the road to the old mill.", "What happened to your
arm?", "Press the button to open the gate.". Read each with the reader + `LineCleaner`.
Assert ≥ 22 of 24 exact (normalized) and print each miss. Print median and max milliseconds.

**Done when.** It passes on the owner's Windows PC; the numbers are pasted into your report.

---

### G1.5 · Choosing a reader for a language (S)

**Goal.** Pick the right OCR card from a language code.

**Depends on.** Nothing (pure core).

**Do.** In core, `OcrScripts.kt`:
```kotlin
enum class OcrScript(val cardId: String, val dictionary: String) {
    LATIN("ocr-latin", "/ocr/latin.json"), CJK("ocr-cjk", "/ocr/cjk.json"),
    ARABIC("ocr-arabic", "/ocr/arabic.json"), CYRILLIC("ocr-cyrillic", "/ocr/cyrillic.json");
    companion object { fun forLanguage(code: String): OcrScript? }
}
```
Mapping (use the primary subtag, lower case): `zh ja` → CJK; `ar fa ur ps sd ug` → ARABIC;
`ru uk be` → CYRILLIC; every language in the Latin profile's set in `OcrModels.kt` → LATIN;
anything else → `null` (the UI then says the language cannot be read yet).
Note: `en` is also readable by CJK and Arabic readers; `forLanguage("en")` must return LATIN.

**Tests.** A table test covering every mapping above, `en-GB` → LATIN, `pt-BR` → LATIN,
`xx` → null.

---

## E2 · The game subtitle pipeline (shared core)

The heart of Game mode. Every class is pure Kotlin with an injected clock
(`() -> Long` milliseconds) so tests control time. No class may sleep or read the system time
itself.

### G2.1 · Geometry and area presets (S)

**Do.** `Geometry.kt`:
```kotlin
data class NormRect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    init { /* 0 ≤ left < right ≤ 1, 0 ≤ top < bottom ≤ 1, width ≥ 0.05, height ≥ 0.03; else IllegalArgumentException naming the rule */ }
    fun toPixels(fullWidth: Int, fullHeight: Int): PixelRect   // floor left/top, ceil right/bottom, clamp to frame
}
data class PixelRect(val x: Int, val y: Int, val width: Int, val height: Int)   // x,y ≥ 0; width,height 1..8192
enum class AreaPreset(val id: String, val label: String, val rect: NormRect) {
    BOTTOM_CENTER("bottom-center", "Bottom centre (most games)", NormRect(0.15, 0.74, 0.85, 0.95)),
    WIDE_BOTTOM("wide-bottom", "Wide bottom band", NormRect(0.04, 0.66, 0.96, 0.97)),
    LOWER_HALF("lower-half", "Whole lower half", NormRect(0.0, 0.5, 1.0, 1.0)),
    TOP_BAND("top-band", "Top band (objectives)", NormRect(0.05, 0.03, 0.95, 0.2)),
}
/** A box found in the crop, as a NormRect of the full frame (for cover placement and the LAN stream). */
fun boxInFrame(box: com.sal7one.hearth.core.vision.OcrRect, region: PixelRect, fullWidth: Int, fullHeight: Int): NormRect
```
`boxInFrame` may produce a box smaller than the `NormRect` minimums; give it a private
constructor path or a separate `FrameBox` data class without the minimum-size rule.
Choose `FrameBox(left, top, right, bottom)` (0..1, left < right, top < bottom) and use it
everywhere a found box is meant.

**Tests.** `BOTTOM_CENTER.rect.toPixels(1920, 1080)` = `PixelRect(288, 799, 1344, 227)`.
`LOWER_HALF` on 1280×720 = `PixelRect(0, 360, 1280, 360)`. Each invalid rule throws.
`boxInFrame(OcrRect(0,0,1344,227), PixelRect(288,799,1344,227), 1920, 1080)` ≈
`FrameBox(0.15, 0.7398, 0.85, 0.9500)` (±0.0005).

---

### G2.2 · Change signature and gate (M)

**Goal.** Run OCR only when the subtitle area changed, so idle cost stays tiny (T6).

**Do.** `ChangeGate.kt`:
```kotlin
class LumaSignature private constructor(val cells: ByteArray, val edges: Int) {
    companion object {
        const val COLUMNS = 64; const val ROWS = 16
        fun of(argb: IntArray, width: Int, height: Int): LumaSignature
    }
    /** Mean absolute difference of cells, 0..255. */
    fun difference(other: LumaSignature): Double
}
class ChangeGate(
    private val minIntervalMs: Long = 100,
    private val confirmIntervalMs: Long = 1_000,
    private val threshold: Double = 4.0,
    private val edgeChange: Double = 0.12,
) {
    /** True when this frame should be read. Pure decision; call [read] when the read starts. */
    fun shouldRead(signature: LumaSignature, nowMs: Long, lastReadHadText: Boolean): Boolean
    fun read(signature: LumaSignature, nowMs: Long)
    /** Forces the next shouldRead to be true (hotkey "read now"). */
    fun force()
}
```
Signature: luma = `(299·R + 587·G + 114·B) / 1000` per pixel. Split the crop into 64×16
cells (cell boundaries `i * width / 64`); each cell value is the mean luma of its pixels,
**sampling every 2nd pixel in both directions** to keep cost low. `edges` = count of sampled
horizontal neighbour pairs (every 2nd column, every 4th row) whose luma differs by > 40.

Decision, in this order:
1. If less than `minIntervalMs` since the last read → false.
2. If `force()` was called since the last read → true.
3. If there was no read yet → true.
4. If `difference ≥ threshold` → true.
5. If `|edges − lastEdges| / max(lastEdges, 50) ≥ edgeChange` → true.
6. If `lastReadHadText` and `now − lastRead ≥ confirmIntervalMs` → true.
7. Otherwise false.

**Tests.** Identical frames → false after the first read. Uniform noise of ±2 luma → false.
Same backdrop with a different subtitle (use simple synthetic arrays: draw white bars) →
true. Confirm after 1,000 ms only when `lastReadHadText`. Never two reads within 100 ms.
`force()` works once.

---

### G2.3 · Text normalization and similarity (S)

**Do.** `TextSimilarity.kt`:
```kotlin
object TextSimilarity {
    /** Lower case (ROOT), ‘’→', “”→", –—→-, … → ..., whitespace collapsed, trimmed, trailing .,!?…:; removed. */
    fun normalize(text: String): String
    /** 1 − Levenshtein(normalize(a), normalize(b)) / max length; both empty → 1.0. Inputs cut to 500 chars. */
    fun ratio(a: String, b: String): Double
    /** Jaccard similarity of word sets after normalize. */
    fun tokenOverlap(a: String, b: String): Double
}
```
Levenshtein with two rolling rows (memory O(n)).

**Tests.** `ratio("Get in the car.", "get in the car")` = 1.0; `ratio("Get in the car", "Get in the cat")`
≈ 0.929; `ratio("", "")` = 1.0; `ratio("abc", "")` = 0.0; 600-char inputs finish under 50 ms;
`tokenOverlap("a b c", "b c d")` = 0.5.

---

### G2.4 · Line cleanup (M)

**Goal.** Remove OCR noise that is common in games.

**Do.** `LineCleaner.kt`:
```kotlin
data class TextLine(val text: String, val bounds: com.sal7one.hearth.core.vision.OcrRect, val confidence: Float)
class LineCleaner(private val maxLines: Int = 3, private val minConfidence: Float = 0.5f) {
    fun clean(lines: List<TextLine>): List<TextLine>
}
```
Apply these rules in order (each has its own test):
1. Trim, collapse runs of whitespace to one space.
2. Remove controller labels at the **start or end** of a line, repeatedly: the whole token
   is one of `L1 L2 L3 R1 R2 R3 LB RB LT RT LS RS`, or a single letter `A B X Y` **inside
   brackets** `[A] (A) <A>`, or consists only of the symbols `△ ○ □ ✕ × ⊗ Ⓐ Ⓑ Ⓧ Ⓨ ◯ ⭘`.
   Never remove a bare `A`, `X`, `Y`, `B` (they can be words).
3. Strip leading and trailing characters that are not letters, digits or one of
   `. , ! ? ' " … - : ; ( )`.
4. Inside a word (letters on both sides): `0` → `o` (or `O` if both neighbours are upper case);
   `1` or `|` → `l` when both neighbours are lower case. A token that is exactly `|` → `I`.
5. Drop a line with fewer than 2 letters, or where letters are less than half of its
   non-space characters, or with confidence below `minConfidence`.
6. Sort remaining lines top to bottom (`bounds.y`), then left to right.
7. Group lines into blocks: a line starts a new block when its top is more than 2.5 × the
   median line height below the previous line's bottom. Keep only the **lowest** block that
   has at least 4 letters (subtitles are at the bottom; HUD text above is dropped).
8. If more than `maxLines` lines remain, keep the last `maxLines`.

Hyphenation is joined later (G2.5), not here.

**Tests.** One test per rule with a minimal input, plus: `"[X] Open the gate"` → `"Open the gate"`;
`"X marks the spot"` unchanged; `"He11o"` unchanged (digits between letters only fixed for
`0`, and `1` only between lower case: here `1` is between `e` and `1`, so unchanged);
`"g0ld"` → `"gold"`; `"| need help"` → `"I need help"`; a HUD line far above the subtitle is dropped.

---

### G2.5 · Speaker names and joining lines (S)

**Do.** `SpeakerSplit.kt`:
```kotlin
enum class SpeakerStyle { NONE, PREFIX_COLON, LINE_ABOVE }
data class SubtitleText(val speaker: String?, val text: String, val lines: List<TextLine>)
object SpeakerSplit { fun split(lines: List<TextLine>, style: SpeakerStyle): SubtitleText? }
```
1. Returns null for an empty list.
2. Join lines with one space; if a line ends with `-` right after a letter and the next starts
   with a lower-case letter, join without space and drop the `-`.
3. `PREFIX_COLON`: if the joined text matches `^([A-Z][A-Z0-9'.\- ]{0,30}|[A-Z][a-z]+(?: [A-Z][a-z]+){0,2}):\s+(.+)$`
   and the name has at most 4 words → speaker = name trimmed, text = rest.
4. `LINE_ABOVE`: if there are ≥ 2 lines and the first is ≤ 24 characters, ≤ 3 words, every
   word starts with an upper-case letter, and it does not end with `. ! ? ,` → speaker = first
   line, text = the rest joined.
5. `NONE`: speaker = null.

**Tests.** `"FRANKLIN: You know what, man?"` → speaker FRANKLIN. `"Lamar Davis: Hold up"` →
speaker "Lamar Davis". `"Note: the gate is locked"` with `PREFIX_COLON` → speaker "Note"
(this is accepted behaviour; profiles choose the style). `LINE_ABOVE` with
`["Arthur", "We need to move."]` → speaker Arthur. Hyphen join `["Get in the ca-", "r now"]`
→ `"Get in the car now"`.

---

### G2.6 · Voting between readings (M)

**Goal.** A subtitle is read several times while it is on screen; pick the best reading
before translating, so one bad frame does not produce a bad translation.

**Do.** `ReadingVoter.kt`:
```kotlin
sealed interface VoteResult {
    data object Pending : VoteResult
    data class Settled(val subtitle: SubtitleText, val firstSeenMs: Long) : VoteResult
}
class ReadingVoter(
    private val windowMs: Long = 600,
    private val maxReadings: Int = 5,
    private val sameThreshold: Double = 0.75,
) {
    /** Offers one reading. May settle the previous group (when this reading starts a new one) or this group. */
    fun offer(reading: SubtitleText, confidence: Float, nowMs: Long): List<VoteResult.Settled>
    /** Settles a group whose window has passed. Call on every frame and on empty readings. */
    fun tick(nowMs: Long): List<VoteResult.Settled>
    fun reset()
}
```
Rules:
1. A reading belongs to the current group if `TextSimilarity.ratio(reading.text, group.best.text) ≥ sameThreshold`.
   Otherwise the current group settles (if not yet settled) and a new group starts.
2. Score of a reading: `letters + 10 × confirmedTokens + 50 × confidence − 20 × suspiciousTokens`,
   where `confirmedTokens` = word tokens (normalized) that appear in at least one other reading
   of the group, and `suspiciousTokens` = tokens mixing letters and digits (`th1s`), tokens with
   the same letter 3+ times in a row, or tokens with a character outside the script of the
   majority of letters.
3. A group settles **once**: when the same normalized text has been read twice, or when
   `windowMs` passed since its first reading, or after `maxReadings`. It settles with the
   highest-score reading; ties → the latest.
4. `firstSeenMs` = time of the group's first reading (used for latency).

**Tests.** Noisy then clean then clean → settles on clean at the third reading. A single
reading settles at `firstSeen + 600` via `tick`. A different subtitle settles the old group
immediately. A group never settles twice. Score prefers `"Get in the car"` over `"Get 1n the car"`.

---

### G2.7 · Tracking what is on screen (M)

**Goal.** Turn settled readings and empty frames into stable Show/Update/Clear decisions
without flicker (T5).

**Do.** `SubtitleTracker.kt`:
```kotlin
sealed interface TrackEvent {
    data class Show(val id: String, val subtitle: SubtitleText, val box: FrameBox?, val firstSeenMs: Long, val reused: Boolean) : TrackEvent
    data class Update(val id: String, val subtitle: SubtitleText) : TrackEvent
    data class Clear(val id: String) : TrackEvent
}
class SubtitleTracker(
    private val clearAfterEmptyReads: Int = 3,
    private val clearAfterMs: Long = 350,
    private val minDisplayMs: (characters: Int) -> Long = { (1_200L + 45L * it).coerceIn(1_200L, 6_000L) },
    private val updateWindowMs: Long = 1_500,
    private val repeatWithinMs: Long = 4_000,
) {
    fun onSettled(settled: VoteResult.Settled, box: FrameBox?, nowMs: Long): List<TrackEvent>
    fun onEmpty(nowMs: Long): List<TrackEvent>
    fun tick(nowMs: Long): List<TrackEvent>
}
```
Rules:
1. Ids are `"g1"`, `"g2"`, … in order.
2. A settled subtitle similar (≥ 0.75) to the one showing:
   - if exactly equal (normalized) → nothing;
   - else if within `updateWindowMs` of its Show and no Update yet → `Update` (once);
   - else nothing (keep the first good reading; no flicker).
3. A settled subtitle not similar to the one showing → `Clear(old)` then `Show(new)` —
   but only after the old one's `minDisplayMs` has passed; until then hold the new one and
   emit both when the time comes (`tick`).
4. A settled subtitle equal (≥ 0.95) to one cleared less than `repeatWithinMs` ago → `Show`
   with the **same id** and `reused = true` (the pipeline will reuse its translation).
5. `onEmpty`: count consecutive empty reads; when the count ≥ `clearAfterEmptyReads` and the
   first of them was ≥ `clearAfterMs` ago and `minDisplayMs` has passed → `Clear`.
   A non-empty reading resets the count.

**Tests.** One per rule; plus a scripted 10-second timeline (show, noise, update, gone,
repeat) whose event list is asserted exactly.

---

### G2.8 · Translation cache and protected terms (M)

**Do.** `TranslationCache.kt` and `TermProtection.kt`:
```kotlin
class TranslationCache(private val capacity: Int = 2_000) {
    data class Key(val text: String, val source: String, val target: String, val translator: String, val glossaryHash: Int)
    fun get(key: Key): String?
    fun put(key: Key, translation: String)
}
data class GlossaryEntry(val source: String, val target: String, val keep: Boolean = false)
class TermProtection(entries: List<GlossaryEntry>) {
    val hash: Int
    /** Replaces glossary terms with ⟦1⟧, ⟦2⟧ … (U+27E6, U+27E7). */
    fun protect(text: String): Protected
    data class Protected(val text: String, val terms: List<GlossaryEntry>)
    /** Puts targets back. Returns null if any placeholder is missing, duplicated or altered. */
    fun restore(translated: String, protected: Protected): String?
}
```
1. Cache: least-recently-used eviction (`LinkedHashMap` with access order is fine in common
   Kotlin? It is not available in common; implement a small LRU with a `HashMap` plus a
   doubly-linked list, or `LinkedHashMap` + remove/re-insert on get). Key text is
   `TextSimilarity.normalize`d.
2. Protection: case-insensitive, whole words only (a match must not have a letter or digit
   right before or after), longest entries first, non-overlapping, at most 2,000 entries,
   each source 1..100 chars.
3. `keep = true` restores the original source spelling; otherwise the `target`.
4. Pipeline rule (used in G2.9): if `restore` returns null, translate the **unprotected**
   text instead and then, for `keep` entries only, replace any case-insensitive occurrence of
   the source term in the translation with the source; record `glossaryFailed += 1`.

**Tests.** LRU evicts oldest; `get` refreshes. `"Lamar met Franklin"` with Lamar→لامار and
Franklin keep → `"⟦1⟧ met ⟦2⟧"` and back. Overlap: entries "Los" and "Los Santos" on
"Los Santos" → one placeholder. Missing placeholder → null. Word boundary: "Lamarr" is not
replaced.

---

### G2.9 · The pipeline (L)

**Goal.** Join everything: frames in, caption events out.

**Depends on.** G2.1–G2.8.

**Read first.** `hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/HearthPipeline.kt`
(how the existing pipeline uses coroutines, cancellation and errors).

**Do.** `GamePipeline.kt`:
```kotlin
class GameFrame(val argb: IntArray, val width: Int, val height: Int, val timestampMs: Long,
    val sequence: Long, val region: PixelRect, val fullWidth: Int, val fullHeight: Int)
interface LineReader { suspend fun read(frame: GameFrame): List<TextLine>; fun cancel(); fun close() }
data class ContextLine(val original: String, val translation: String?)
fun interface GameTranslator { suspend fun translate(text: String, context: List<ContextLine>): String }
enum class CaptionSource { OCR, SPEECH }
data class GameCaption(val id: String, val original: String, val translation: String?, val speaker: String?,
    val box: FrameBox?, val source: CaptionSource, val firstSeenMs: Long, val shownAtMs: Long)
sealed interface GameEvent {
    data class Show(val caption: GameCaption) : GameEvent
    data class Update(val caption: GameCaption) : GameEvent
    data class Clear(val id: String) : GameEvent
    data class Problem(val message: String, val fatal: Boolean) : GameEvent
}
data class GameSettings(
    val speakerStyle: SpeakerStyle = SpeakerStyle.PREFIX_COLON,
    val maxLines: Int = 3,
    val glossary: List<GlossaryEntry> = emptyList(),
    val sourceLanguage: String, val targetLanguage: String,
    val translatorKey: String,               // for the cache key, e.g. "marian-local:ct2-quickmt-en-ar"
    val showOriginalWhileTranslating: Boolean = false,
    val lateDropMs: Long = 2_000,
)
class GameSubtitlePipeline(
    reader: LineReader, translator: GameTranslator?, settings: GameSettings,
    scope: kotlinx.coroutines.CoroutineScope, clock: () -> Long,
    gate: ChangeGate = ChangeGate(), cleaner: LineCleaner = LineCleaner(settings.maxLines),
    voter: ReadingVoter = ReadingVoter(), tracker: SubtitleTracker = SubtitleTracker(),
) {
    val events: kotlinx.coroutines.flow.SharedFlow<GameEvent>       // replay 0, buffer 64, SUSPEND
    val captions: kotlinx.coroutines.flow.StateFlow<List<GameCaption>> // at most 3, newest last
    /** Never blocks. Keeps only the newest frame while a read is running. Returns false if this frame replaced an unread one. */
    fun offer(frame: GameFrame): Boolean
    fun forceRead()
    /** Stops workers, cancels and joins the reader and translator, then closes the reader. */
    suspend fun close()
}
```
Behaviour:
1. **Reading worker** (one coroutine): takes the newest frame from a `Channel(CONFLATED)`;
   computes the signature; asks the gate; if read: `reader.read` → cleaner → `SpeakerSplit`
   → voter → tracker. Empty readings go to `voter.tick` and `tracker.onEmpty`. Also call
   `tick` on both with the frame time when no read happens.
2. **Translation worker** (one coroutine): receives `Show`/`Update` subtitles from the
   tracker. Keeps **one in flight and one waiting**; a newer request replaces the waiting one
   (record `skippedTranslations`). For each: cache lookup → (protect → translate with the last
   4 `ContextLine`s of this session → restore, rule G2.8.4) → cache put.
3. **When to emit Show:** if `translator == null` or `showOriginalWhileTranslating`, emit at
   once with `translation = null` (then `Update` when the translation arrives). Otherwise emit
   `Show` when the translation is ready. `reused` tracker shows use the cached translation
   immediately.
4. **Late results:** if the subtitle was cleared more than `lateDropMs` before its translation
   arrives, drop it (record `lateDrops`); never show it.
5. **Errors:** a reader exception → `Problem(message, fatal = false)`, wait 1 s, continue; five
   in a row → `Problem(..., fatal = true)` and stop. Translator exception → `Problem` (not
   fatal) and show the original with `translation = null`. Messages are the real exception
   messages, prefixed `"Reading failed: "` / `"Translation failed: "`.
6. **Metrics** (`val metrics: StateFlow<GameMetrics>`): reads, skippedFrames, lateDrops,
   skippedTranslations, glossaryFailed, last 50 latencies (`shownAtMs − firstSeenMs`) with
   p50/p95.
7. **Close:** cancel both workers, `reader.cancel()`, join, `reader.close()`. After `close`,
   `offer` returns false and no events are emitted.

**Tests** (`GameSubtitlePipelineTest.kt`), with a `FakeReader` returning scripted lines per
frame sequence and counting calls, a `FakeTranslator` with a controllable delay
(`CompletableDeferred`), and a manual clock; run with `kotlinx.coroutines.test.runTest`:
1. A subtitle visible for 2 s → exactly one Show with translation, then Clear.
2. 30 identical frames → the reader is called at most 2 times (first + confirm).
3. Noisy reading then two clean ones → Show uses the clean text.
4. Translation slower than the subtitle + `lateDropMs` → no Show; `lateDrops = 1`.
5. Same line again after 2 s → `reused`, translator called once in total.
6. Reader throws once → `Problem(fatal=false)` then normal Show. Five times → fatal and stopped.
7. While a translation is in flight, three new subtitles arrive → only the newest of the
   waiting ones is translated; `skippedTranslations = 1`.
8. `close()` during a read → `reader.cancel()` called, no events after, `close()` returns.
9. Glossary placeholder dropped by the translator → fallback path used, `glossaryFailed = 1`.
10. Latency recorded equals `shownAtMs − firstSeenMs`.

**Done when.** All tests pass on `:hearth-core:desktopTest`, and the Android gate compiles
(`hearth-core` is shared).

---

### G2.10 · Game captions as a pipeline session (S)

**Goal.** Existing outputs (OBS page, service, future LAN stream) observe a
`PipelineSession`. Expose Game mode the same way.

**Read first.** `hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/PipelineContract.kt` (`PipelineSession`, `PipelineSnapshot`,
`CaptionSegment`); `desktop-integration/src/main/kotlin/com/sal7one/hearth/integration/DesktopIntegrationServer.kt` `fun observe(session: PipelineSession)`.

**Do.** `GameSession.kt` in core: `class GameSession(id: String, pipeline: GameSubtitlePipeline, scope) : PipelineSession`.
`state` maps `pipeline.captions` to `PipelineSnapshot(status = RUNNING, segments = captions.map { CaptionSegment(it.id, it.original, it.translation, final = true, startMs = it.firstSeenMs, endMs = it.shownAtMs) })`.
On fatal `Problem` → `FAILED` with the message. `cancel()` calls `pipeline.close()`.

**Tests.** Snapshot follows captions; fatal problem → FAILED with the message; `cancel` closes.

---

### G2.11 · Performance check (S)

**Do.** `hearth-core/src/desktopTest/kotlin/com/sal7one/hearth/core/game/GamePipelinePerformanceTest.kt`:
1. `LumaSignature.of` on a 1344×227 array: after 50 warm-up runs, the mean of 200 runs is
   under 2 ms.
2. Pipeline with a reader that returns nothing, fed 300 identical frames: total time spent in
   `offer` + worker for unchanged frames, divided by 300, is under 5 ms (5% of a 100 ms frame
   interval, target T6).

Print the measured values. If the machine is much slower (CI), allow a factor set by
`HEARTH_PERF_FACTOR` (default 1).

---

## E3 · Video sources

### G3.1 · Frame sources in Kotlin (M)

**Depends on.** G0.3, G2.1, G2.9 (for `GameFrame`).

**Do.** `desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/game/FrameSources.kt`:
```kotlin
sealed interface SourceState {
    data object Starting : SourceState
    data class Streaming(val hello: HvfHello, val droppedFrames: Long) : SourceState
    data class Lost(val message: String) : SourceState
    data class Failed(val message: String) : SourceState
    data object Stopped : SourceState
}
interface FrameSource : AutoCloseable {
    val state: kotlinx.coroutines.flow.StateFlow<SourceState>
    val frames: kotlinx.coroutines.flow.Flow<GameFrame>                    // cold until start
    val audio: kotlinx.coroutines.flow.Flow<com.sal7one.hearth.core.PcmFrame>
    val preview: kotlinx.coroutines.flow.StateFlow<PreviewImage?>
    suspend fun start(); suspend fun setArea(area: NormRect); suspend fun setRate(fps: Int); suspend fun setPreview(on: Boolean); suspend fun stop()
}
class PreviewImage(val argb: IntArray, val width: Int, val height: Int, val fullWidth: Int, val fullHeight: Int)
class HelperFrameSource(command: List<String>) : FrameSource
class HvfFileSource(path: java.nio.file.Path, private val realtime: Boolean) : FrameSource
```
`HelperFrameSource`:
1. Starts the process with `ProcessBuilder(command)`; standard error is read on its own thread
   into a bounded buffer (last 4 KiB).
2. A reader thread runs `HvfReader` on standard output. FRAME → `GameFrame` (via
   `bgraToArgb`, timestamp micros/1000) into a `Channel(CONFLATED)`; PREVIEW → `preview`;
   AUDIO → a `Channel(capacity = 16, onBufferOverflow = DROP_OLDEST)` with a drop counter;
   STATUS `lost` → `Lost`; `error` → `Failed(message)`.
3. Control lines are written by a single writer (`Mutex`), flushed each time; `setArea` sends
   `REGION` in full-frame pixels computed from the HELLO size.
4. `stop()`: send `STOP`, wait up to 2 s for exit, then destroy the process tree (the helper's
   children too, like `EngineWorker.destroyTree` in `desktop-service`), join threads.
5. Exit code ≠ 0 without `STOP` → `Failed(last stderr line or "The capture helper stopped (exit N)")`.

`HvfFileSource` replays a file: crops each whole-frame FRAME to the current area in Kotlin;
in `realtime` mode waits until each frame's timestamp (relative to the first); emits END as
`Stopped`.

**Tests** (`FrameSourcesTest.kt`): use a tiny fake helper — a Kotlin `main` in the test source
set started with `java -cp` (pattern: `desktop-service/src/test/kotlin/com/sal7one/hearth/desktop/service/FakeWorker.kt`)
that writes HVF1 with `HvfWriter` and reads control lines. Check: frames arrive; `setArea`
reaches the fake as `REGION`; `stop` ends it; a fake that exits 1 with a stderr line yields
`Failed` with that line; `HvfFileSource` crops correctly.

---

### G3.2 · Windows window capture helper (L)

**Goal.** `hearth-window-capture.exe`: lists windows and streams a chosen window's pixels as
HVF1, using Windows Graphics Capture.

**Depends on.** Protocol only (`protocols.md` section 1).

**Read first.** `desktop-media/src/main/cpp/system_audio_windows.cpp` (process structure,
owner watchdog, control thread, stdout in binary mode, error handling style);
`desktop-media/src/main/cpp/CMakeLists.txt`; Microsoft documentation "Screen capture"
(Windows.Graphics.Capture) and `IGraphicsCaptureItemInterop`.

**Do.**
1. New files `desktop-media/src/main/cpp/hvf_writer.h` (record framing + latest-frame queue,
   header-only, used by all helpers) and `desktop-media/src/main/cpp/window_capture_windows.cpp`.
2. CMake (inside the `elseif(WIN32)` block): `add_executable(hearth-window-capture window_capture_windows.cpp)`,
   C++20, link `d3d11 dxgi dwmapi windowsapp`. Static runtime is already set for the project.
3. `list`: `EnumWindows`; keep windows that are visible, not cloaked
   (`DwmGetWindowAttribute(DWMWA_CLOAKED)`), have a title, are at least 320×240, are not tool
   windows, and do not belong to the helper's owner process. Process name from
   `QueryFullProcessImageNameW` (file name only). Output JSON per `protocols.md` 1.1, UTF-8,
   escaped correctly (write a small escaping function and test it).
4. `--probe`: `GraphicsCaptureSession::IsSupported()`.
5. `capture --owner <pid> --source hwnd:0x…` (also `monitor:<n>`):
   - `winrt::init_apartment(multi_threaded)`; D3D11 device with BGRA support; wrap it as
     `IDirect3DDevice` (`CreateDirect3D11DeviceFromDXGIDevice`).
   - Item from `IGraphicsCaptureItemInterop::CreateForWindow` (or `CreateForMonitor`).
   - `Direct3D11CaptureFramePool::CreateFreeThreaded(device, B8G8R8A8UIntNormalized, 2, size)`;
     session from the pool; `IsCursorCaptureEnabled(false)` and, where the API exists
     (check with `ApiInformation::IsPropertyPresent`), `IsBorderRequired(false)` — ignore a
     failure of the latter.
   - On `FrameArrived`: if the content size changed, `Recreate` the pool and send a new
     HELLO? **No** — HELLO is once; instead send `STATUS {"state":"streaming","message":"size WxH"}`
     and use the new size in frame headers. Rate-limit to `RATE`. Copy only the region with
     `CopySubresourceRegion` into a CPU-readable staging texture of the region size, `Map`,
     copy rows (respect `RowPitch`), `Unmap`, push to the latest-frame queue with
     `SystemRelativeTime` converted to microseconds.
   - Preview: when on, every 500 ms copy the whole frame to a staging texture and box-downscale
     to ≤ 960 wide on the CPU.
   - `item.Closed` → `STATUS lost "The game window was closed"`, exit 1.
   - Owner watchdog: same as the audio helper (`OpenProcess(SYNCHRONIZE)`, wait, exit).
   - If no frame arrives within 3 s, send `STATUS {"state":"streaming","message":"No picture yet. Games in exclusive full screen may not be capturable; switch the game to borderless or windowed."}`.
6. A small host test `desktop-media/src/main/cpp/hvf_writer_test.cpp` (added to CTest like
   the existing resample test) for record framing and the latest-frame queue (drop-oldest,
   counts).

**Tests.** CTest for `hvf_writer`. Integration (Kotlin, G3.3) covers real capture.

**Run.** `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/desktop/build-media.ps1`
(after G3.5 copies the helper).

**Done when.** `hearth-window-capture --probe` prints `AVAILABLE=1` on Windows 10 2004+;
`list` shows the open windows as valid JSON; `capture` of a test window streams frames
(checked in G3.3); CTest passes.

**Do not.** Use GDI `BitBlt` as the main path (slow, misses GPU-composed games), `DXGI Desktop
Duplication` (whole desktop, needs more permissions), or any third-party library.

---

### G3.3 · Window capture from Hearth (M)

**Depends on.** G3.1, G3.2, G3.5.

**Read first.** `desktop-media/src/main/kotlin/com/sal7one/hearth/desktop/media/DesktopSystemAudioRecorder.kt` (`SystemAudioHelper`: how
the bundled helper is extracted to a hash folder and started).

**Do.**
1. `desktop-media/src/main/kotlin/com/sal7one/hearth/desktop/media/WindowCaptureHelper.kt`:
   same extraction pattern for `/media/windows-x64/hearth-window-capture.exe`
   (`/media/macos-arm64/hearth-window-capture` on Mac); `probe()`, `list(): List<CaptureWindow>`
   (parse JSON; refuse > 256 entries), `command(source: String, ownerPid: Long): List<String>`.
2. `data class CaptureWindow(val id: String, val title: String, val process: String, val pid: Long, val width: Int, val height: Int)`.
3. Integration test `WindowCaptureIntegrationTest.kt` in `desktop-media/src/test`: skipped if
   headless or the helper is not packaged. Opens an AWT `Frame` titled
   `"Hearth capture test <uuid>"` 800×600, paints a 200×100 pure red rectangle at (300, 400),
   finds the window with `list()`, starts a `HelperFrameSource` (move G3.1's class to be usable
   here, or put this test in `desktop-runtime`, which depends on `desktop-media`), sets the
   area to the rectangle (normalized), and asserts that within 3 s a frame arrives whose pixels
   are ≥ 90% red (R > 200, G < 60, B < 60).

**Done when.** The integration test passes on the owner's Windows PC (paste output).

---

### G3.4 · macOS window capture helper (L) — for the Mac session

**Goal.** Same helper on macOS using ScreenCaptureKit: `SCShareableContent` for `list`,
`SCContentFilter(desktopIndependentWindow:)`, `SCStream` with `kCVPixelFormatType_32BGRA`,
`minimumFrameInterval` from `RATE`, `showsCursor = false`. Same HVF1 output, same control
lines. File `desktop-media/src/main/cpp/window_capture_macos.mm` next to
`system_audio_macos.mm` (which already uses ScreenCaptureKit; copy its permission handling).
Screen Recording permission missing → `STATUS error` with the System Settings path.

**Done when.** The G3.3 integration test passes on macOS.

---

### G3.5 · Packaging the helper (S)

**Do.**
1. `scripts/desktop/build-media.ps1`: copy `hearth-window-capture.exe` to
   `desktop-media/native-libs/windows-x64/` (same as the audio helper line).
   `scripts/desktop/build-media.sh`: the Mac binary.
2. Make sure the Gradle resource copy for `desktop-media` includes the new file (read how
   `hearth-system-audio.exe` gets into `/media/windows-x64/`).
3. `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/DesktopSelfCheck.kt`: probe
   the helper like the system-audio helper and write `window-capture=` to the report.
4. `scripts/desktop/check-packaged.py`: require the `window-capture=` line to say `available`.
5. A Python unit test (`scripts/desktop/test_media_helpers.py`) that, given a built helper,
   checks its PE imports are only Windows components (reuse `pe_imports` from
   `scripts/desktop/stage-windows-crt.py`; allow `d3d11.dll dxgi.dll dwmapi.dll user32.dll
   kernel32.dll ole32.dll combase.dll oleaut32.dll` and `api-ms-win-*`). Skip when not built.

**Done when.** `check-packaged.py` passes with the helper inside the packaged app.

---

## E4 · Game mode on the desktop

### G4.1 · Game profiles (M)

**Do.**
1. Core: `GameProfile.kt` data class with the fields of `protocols.md` section 3 and an
   `init` that enforces every rule there (`IllegalArgumentException` naming the field).
2. `desktop-data/src/main/kotlin/com/sal7one/hearth/desktop/data/GameProfiles.kt`:
   `object GameProfileCodec { fun encode(p: GameProfile): String; fun decode(text: String): GameProfile }`
   (refuse unknown fields, ≤ 64 KiB) and
   `class GameProfileStore(dataDirectory: Path) { fun list(): List<GameProfile>; fun save(p); fun delete(id); fun forExecutable(name: String): GameProfile? }`
   storing `game-profiles/<id>.json` with the atomic write helper used by
   `DesktopSettingsStore` (`DesktopSettingsStore.writeAtomic`). At most 200 files; files that
   fail to decode are listed in `problems: List<String>` and skipped (never deleted).
3. `translation` field: encode/decode with the same shape as `SetupCodec`'s route objects
   (reuse its code; do not duplicate validation).

**Tests.** Round trip; each rule refused; unknown field refused; 64 KiB limit; corrupt file
reported not deleted; `forExecutable("gta5.EXE")` matches case-insensitively.

---

### G4.2 · The Game screen (L)

**Goal.** One screen to choose a source, mark the area, pick languages and start.

**Read first.** `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/ui/Destinations.kt`;
the whole folder `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/ui/screens/reading/`
(state / mapper / screen / actions / copy split — follow it exactly);
`desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/ui/HearthDesktopRoot.kt` (how
screens are wired and how `DesktopScreenReadingController` is owned).

**Do.**
1. Add `GAME("game", "Game mode", navLabel = "Game")` to `DesktopScreen` (after `READING`).
2. Create `ui/screens/game/` with `GameState.kt`, `GameStateMapper.kt`, `GameScreen.kt`,
   `GameActions.kt`, `GameCopy.kt` (all user text lives in `GameCopy`).
3. Sections, top to bottom:
   - **Source:** list of capturable windows (from `WindowCaptureHelper.list()`, refresh
     button, Hearth's own windows excluded), each row "Title — process.exe". Later sources
     (capture card, PlayStation, Xbox) appear as disabled rows with "Not set up yet" until
     their tickets ship.
   - **Subtitle area:** the preview image (PREVIEW records, ≤ 2 per second) with a draggable,
     resizable rectangle in normalized coordinates; preset buttons from `AreaPreset`;
     "Reset". While this section is open, preview is on; otherwise off.
   - **Reading:** game language picker; the matching OCR card (`OcrScript.forLanguage`) with
     its install state and a "Get model" button using the existing model download flow;
     a clear message when the language has no reader.
   - **Translation:** the translator saved in Hearth (name shown), target language, a
     "Translate" switch, "Show original too" switch.
   - **Display:** placement `Caption window | Over the subtitle | Above | Below` (cover modes
     after G4.4).
   - **Profile:** profile picker, "Save as profile", delete, import, export.
   - **Start / Stop**, status line ("Reading GTA5.exe · 12 lines · median 540 ms"), and the
     last 5 captions with a copy button each.
4. Errors from the source, reader or translator appear in the screen, in full.

**Tests.** State mapper tests (`GameStateMapperTest`) for: no windows found, model missing,
language without reader, running with metrics, failed source. Add a preview to
`DesignPreviewRenderTest` like the other screens.

---

### G4.3 · Running Game mode (L)

**Do.** `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/GameModeController.kt`,
owned by `HearthDesktopRoot` like `DesktopScreenReadingController`:
1. `start(profile/settings, window)`: create `HelperFrameSource` for the window, the
   `DesktopPaddleLineReader` for the language, a `GameTranslator` that calls the existing
   desktop engines' `translate` with the saved translation selection (null when "Translate" is
   off), the `GameSubtitlePipeline`, and a `GameSession` (G2.10).
2. Pump `source.frames` into `pipeline.offer`. Pump `pipeline.captions` into the floating
   overlay: map to `CaptionSegment`s and feed the same path live captions use
   (`overlayCaption` in `DesktopPresentation.kt`). Game captions take the overlay while Game
   mode runs; when it stops, the overlay returns to live captions.
3. Starting Game mode stops screen reading (same rule screen reading uses toward itself).
   Live captions may keep running; their lines are hidden from the overlay while Game mode runs
   (G6 merges them properly).
4. `stop()`: stop the source, close the pipeline, cancel the session; all joined.
5. If the integration server is running, call `observe(gameSession)` so OBS shows game
   captions (read `docs`/README in `desktop-integration`).

**Tests.** Controller test with a `HvfFileSource` of synthetic frames (written with
`HvfWriter` + G0.2 renderer), a fake reader returning the rendered text, and a fake
translator: start → overlay receives the translated caption → stop joins everything.

**Done when.** On the owner's Windows PC, with a video of subtitles playing in a window (any media
player showing a subtitled video), Game mode shows translations in the caption window. Report
the median latency from the status line.

---

### G4.4 · Showing the translation over the original subtitle (L)

**Goal.** "Over the subtitle" placement: a click-through window exactly over the game's
subtitle, covering it with the translation.

**Read first.** `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/platform/NativeOverlayWindow.kt`
(click-through, always-on-top, native access); `docs/desktop.md` "Floating captions".

**Do.**
1. `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/platform/CoverWindow.kt`: an undecorated, always-on-top, click-through, non-focusable
   window. One per visible caption (at most 3).
2. Position: the captured window's bounds in screen coordinates. On Windows use
   `DwmGetWindowAttribute(DWMWA_EXTENDED_FRAME_BOUNDS)` (what Windows Graphics Capture
   captures) through the same native-access mechanism `NativeOverlayWindow` uses; convert
   physical pixels to AWT logical coordinates with the scale of the monitor that contains the
   window. Box on screen = bounds + `FrameBox` × bounds size. Refresh bounds every 500 ms
   while running; move covers when bounds change.
3. Look: background black at 85% opacity (setting), white text, font size fitted so the text
   fits the box's width in at most `maxLines` lines (shrink to 12 px minimum; if still too
   long, grow the box upward). Right-to-left targets (`ar fa ur he`) render right-aligned
   with RTL run direction.
4. `Above`/`Below`: same window placed directly above/below the box, not covering it.
5. Covers hide when the game window is minimized or another window is in front of it (check
   `GetForegroundWindow` belongs to the game's process; if not, hide).

**Tests.** Pure geometry tests for the mapping (bounds × box → screen rectangle, DPI 100% and
150%, box at edges). Text fitting tests with a fixed font metrics fake.

**Done when.** On the owner's Windows PC with a subtitled video in a window, the translation covers the
original subtitle and follows the window when moved (report a screenshot description; do not
commit screenshots).

---

### G4.5 · Profiles chosen automatically (S)

**Do.** When the user picks a window whose process name matches a profile's `executables`,
load that profile and show "Using profile <name>". With no match, "Save as profile" is
pre-filled with the window title and the process name.

**Tests.** Mapper/controller tests for match, no match, two profiles matching (first by name,
and a warning).

---

### G4.6 · OBS and other observers (S)

**Do.** Verify (and fix if needed) that `observe(gameSession)` makes the OBS page show game
captions: extend the integration server tests with a `GameSession` built from a scripted
pipeline, connect to `/overlay/events`, and assert a caption event with the translated text.

---

### G4.7 · Hotkeys (S)

**Read first.** `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/platform/SystemOverlayShortcuts.kt`, `desktopApp/src/desktopMain/kotlin/com/sal7one/hearth/desktop/ui/screens/overlay/OverlayShortcuts.kt`.

**Do.** Register, with the existing mechanism and the same conflict reporting:
`Ctrl+Alt+G` (macOS `Cmd+Option+G`) start/stop Game mode with the last source and profile;
`Ctrl+Alt+F` force a read now; `Ctrl+Alt+T` (already "show original") keeps working for game
captions. Document them in `docs/desktop.md` and the Game screen.

---

## E5 · Translation quality

### G5.1 · Earlier lines as context (M)

**Goal.** Translators that accept free text (chat-style cloud models) receive the previous
lines as context, which fixes pronouns and tone.

**Read first.** `desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopCloud.kt`
(how cloud translation requests are built); `desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopEngines.kt` `translate`.

**Do.**
1. Desktop: `DesktopGameTranslator(engines, selection, source, target) : GameTranslator`.
   For selections whose provider builds a chat prompt (find them in `DesktopCloud.kt`), add a
   context block before the text:
   `"Earlier lines of the same scene, for context only (do not translate them):\n- <original> => <translation>\n…\n\nTranslate only this line:\n<text>"`.
   At most 4 lines, each ≤ 300 characters. For every other engine, call the plain `translate`.
2. Never send context to a provider the user did not choose; context lines are the game's own
   text already being sent to that provider.

**Tests.** With the repository's existing fake-HTTP pattern for cloud tests (find one in
`desktop-runtime/src/test`), assert the request body contains the context block and at most
4 lines; non-chat engines receive exactly the original `translate` call.

---

### G5.2 · Context for the local TranslateGemma model (M, investigation first)

**Read first.** `common-jni/src/main/cpp/translation/text_model.h` (`rawPrompt`: "Raw
translation prompt requires a Gemma 3 model"), `DesktopEngines.kt` `promptMode` handling.

**Do.**
1. Find out exactly what the native code does with the input text in raw mode (is it used
   as the whole prompt, or inserted into a template?). Write your finding in the ticket report.
2. If raw mode passes the text as the prompt without changes, build the Gemma chat prompt with
   the context block (G5.1 wording) in Kotlin for TranslateGemma selections.
3. **Stop condition:** if context needs a change to the shared native translation code, stop
   and report. Do not edit `common-jni/src/main/cpp/translation/*`.

---

### G5.3 · Glossaries (M)

**Do.**
1. In the Game screen's Profile section, a glossary table (source, target, keep) with add,
   edit, delete, and import/export.
2. Import formats: the profile JSON's `glossary` array, and CSV with header
   `source,target,keep` (UTF-8, optional BOM, quotes and escaped quotes, CRLF or LF; `keep`
   is `true/false/1/0/yes/no` or empty = false). Limits from `protocols.md` section 3.
   Errors name the line number.
3. Export writes the same CSV.

**Tests.** CSV parser table test (quotes, commas in quotes, BOM, CRLF, empty keep, bad keep
value → error with line number, > 2,000 rows → error).

---

### G5.4 · Which language pairs work (S)

**Do.** In the Game screen, the language pickers only offer pairs that work: the game language
must have an OCR reader (`OcrScript.forLanguage`) and the saved translator must support
source → target (use `EngineDescriptor.languages`, and for CTranslate2 cards their
`sources`/`targets` options). When a pair is not supported, say which model would support it
and link to the Models screen with that card highlighted.

**Tests.** Mapper tests: English→Arabic with QuickMT en-ar → OK; Japanese→English with QuickMT
en-ar → not supported, suggestion shown; language without reader → message.

---

## Milestone 1 acceptance

All of these, written into your milestone report:

1. All tickets G0.1–G5.4 merged; gates green.
2. On the owner's Windows PC: a subtitled video in a media player window and one real PC game (owner
   chooses) translated live into Arabic, with the caption window and with "Over the subtitle".
3. If the owner provided corpus clips: `report.json` numbers for T2–T5.
4. `docs/game-mode/results.md` created with the numbers and what was not tested.
