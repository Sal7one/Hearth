# Screen translation for websites, apps and manga

Added in Hearth 0.13.0; permission reduction in 0.13.1; positioned translations in 0.14.0. Open **Home → Screen translation**, the **Screen translation** Quick Settings tile or the Camera shortcut. This is a distinct
cross-app overlay, separate from live audio captions. Starting either capture
feature stops the other; Android's projection session is never reused after stop.

## Use it

1. In **Screen translation**, choose **Websites & apps** or **Japanese manga**.
   Websites/apps uses a generic PaddleOCR reader matching the chosen script
   (Latin, Arabic, CJK or Cyrillic); it does not silently run a Koharu model.
   Manga provides the compact detector, Koharu masks or Koharu with cleanup.
   Each workflow remembers its last reader and source language in DataStore;
   switching workflows is an explicit action. Translator, destination and the
   translate toggle remain shared with Camera. Then choose **Text in image** and
   **Translate to**.
   Changing the text language selects a compatible OCR reader if needed. **Reader · Change**
   chooses/downloads Paddle, Manga or Meiki without a detour into Camera. Manga and
   Meiki read Japanese; translation destinations come from the selected translator.
   **Reading settings** selects the local/cloud translator and timing. Camera and
   reading share these saved choices.
2. Choose **I tap** or **Page changes**, then **Start screen translation**. Grant display-over-apps and screen-sharing access.
   Reading does not request the camera or microphone.
3. Open the website, app or manga reader. **Translate** reads the visible page; **Draw area** captures a still
   page and lets you circle/drag a bounding rectangle. The standalone Manga OCR bubble reader requires a selected
   bubble; the compact/Koharu page bundles find regions automatically. Center/Whole image offer button
   alternatives to drawing. A page or manual area is reused for this session, and rotation clears it.
4. Translations appear **over detected text in the actual reader**, with a transparent
   background outside the text boxes. The reader remains live; no screenshot viewer
   replaces it. With **🔒 Scroll through** enabled, taps and scrolling pass through the text layer,
   including **Match page colours (replace text)** and Koharu image cleanup. This choice remains
   editable while replacement is visible; the eye button is optional.
   The separate movable lock stays touchable: 20 dp glyph, 32 dp visible circle,
   48 dp touch target. Tapping it reveals the expanded controls. Open the lock to tap a box for its
   full text/read-aloud controls; close it again to scroll. The pass-through choice is saved and is also
   available directly on the setup page.
5. Page-change mode checks visual movement at an adjustable interval (250 ms by
   default; 200–1,000 ms). Movement clears old placements and invalidates translation
   work. After the adjustable settling delay, OCR finds new box positions and the
   current text is translated. This detects visual changes, not exact scroll events
   or instantaneous tracking. Existing manual-mode choices remain manual.
6. The **⋯** panel offers full source/translation, retry, drawing, clear, session
   history, text size, Android or custom voice, pause and stop. **Read page** closes
   controls and captures the current view again. The notification opens controls
   and also offers Translate, Pause/Resume and Stop. Rotation clears old coordinates.

Android Share also accepts an image into Camera or text into Type to translate.
Shared text starts in manual mode, so the user chooses when to translate it.
Model import accepts multiple ONNX files in one picker selection. Downloads retain
original files in Downloads/Hearth/models or the folder selected in Downloads.

## Save a live subtitle area

Choose **Websites & apps → Live subtitles** and draw a tight region around visible
subtitles. Open the overlay's **⋯ → Saved subtitle areas**, name the selection
and choose **Save current area**. Select a named area there to switch regions.
Hearth reuses the last saved area you used when you start another live session
with a matching capture shape. Draw a new region to use it for this session.

For video, use **Live subtitles** instead of the page-change trigger. Start
with a strip just large enough for two lines. Include the full text at both
ends. Avoid the channel logo, clock and player controls. A region that includes
the whole picture gives small letters fewer pixels in the detector input.
Choose the matching Paddle reader and the actual subtitle language. For
English ↔ Arabic choose **QuickMT** for the matching direction. Android
uses INT8 computation for these two models. Check the selected model in Reading
settings. The [local presets](setup-bundles-and-portable-workflows.md) also
set the shared translator.

In live mode a new image wakes the reader, normally at most once per 90 ms.
The thermal policy can extend that interval. A small sample of the selected
strip looks for new high-contrast strokes, including a second line below text
that is still visible. If the letters stay in place, background motion alone
usually waits for the 700 ms rescan. A changed box is checked against its
original pixels before a translation can appear. The reader keeps one latest frame.
For one or two clear bands of large subtitles, detection starts with a 640-pixel
long side. Small or cluttered text uses 960. If the fast pass misses a band or a
line scores below 0.85, the current frame gets a 960-pixel retry. Recognition
always crops letters from the original pixels.

For English or Chinese, try **PP-OCRv6 Tiny**. For Arabic, **Arabic subtitles**
pairs the v6 Tiny detector with the v5 Arabic reader. The older readers remain
available. On a likely missing trailing clock, the Arabic subtitle path checks a
small digit crop again. This can recover a time like 9:30. Check the original
when timing matters because the translator can still add a time of day.
See the [subtitle replay](benchmarks/2026-12-14-caption-translation.md#live-screen-subtitles).

## Automatic reading

Motion checks read only a 64×128 grid from the capture plane, without creating
a full-screen Bitmap on every 250 ms check. They run with the overlay still visible and
exclude the handle, status bar, navigation region and current/previous translation
rectangles. Changes to Hearth's own painted text do not trigger a capture loop.
Movement is detected from the remaining visible reader content. Motion-only
frames do not hide/repaint the translation layer. Fresh OCR frames briefly hide
Hearth controls and translations so the model never reads its own output.
There is one latest-view OCR slot and a conflated translation queue. A newer view
invalidates older work before it can publish. Manual requests retry identical text.

Hearth 0.13.1 removes the optional Accessibility service and its scroll-distance,
scroll-count and Volume Up controls. Existing distance/count settings migrate to
Page changes with an explanation in setup. The adjustable settling delay remains.
This reduces sensitive access in downloaded APKs; manual/draw capture and visual
page-change detection need only overlay and user-approved screen sharing.
See [the installation fix and verification limits](validation-v27.md).

Screenshots live in memory and are not saved or sent to an OCR server. Models run
locally; cloud translation sends recognized text through the existing BYOK
connection. FOSS has no networking or delegated downloads. The screenshot surface
is detached between captures; each OCR capture hides Hearth windows and waits for a
fresh frame, avoiding OCR of its own output. Protected video, banking screens and applications that prohibit screen capture
cannot be translated; the service surfaces a black/protected-capture error. Model errors
and provider errors are surfaced. Projection revocation stops the service and
releases capture resources. A session cannot restart without fresh consent.

## Current limits

- Generic OCR uses text covers over line boxes. Koharu with cleanup supplies
  clipped background patches using the shared manga pipeline; its quality pass
  and model memory cost are higher. Replacement paints solid cleanup patches. With
  touch-through enabled, [Android 12+ limits the whole overlay opacity](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_NOT_TOUCHABLE)
  (normally 80%), so some source text can remain faintly visible. Turn touch-through
  off for fully opaque replacement and direct interaction with the translated boxes.
- Meiki/Paddle return line boxes; Manga uses the drawn bubble. Nearby consecutive
  lines in a single horizontal or vertical reading block are grouped before
  translation. Dense-page panel order remains future work. A small clipped cover
  margin handles detector-trimmed glyphs without scaling to a vertical column's length.
- Each grouped block is translated through the selected existing provider, retaining
  its union geometry and cross-line context. Separate blocks still require separate
  requests. Pages are bounded to 64 blocks and 3,000 characters; larger pages
  need a smaller selection. Identical text is cached within the session.
- Visual detection can miss tiny/low-contrast movement, especially when little
  unpainted page content remains, or react to animations.
  Faster sampling uses more battery. Placements clear on detected motion and refresh
  after settling; the app does not claim frame-perfect tracking while scrolling.
- Text fits down to 10 sp and may ellipsize inside tiny boxes. Unlock and tap a box,
  or use the full-text panel, for the complete result and accessible voice controls.
- The standalone Manga OCR reader reads one selected bubble and can hallucinate
  on non-text. Automatic manga bundles add a region detector before that reader.
  Meiki recognizes Japanese lines; vertical punctuation can be missed.
- Translator/destination settings are shared. Reader/source bookmarks are saved
  separately for websites/apps and manga; history is bounded and session-only.
  There is no persistent book library or glossary.
- The model cards remain experimental. Small generated fixtures and browser pages
  establish runtime integration, not broad manga-quality or thermal benchmarks.
- Exact scroll-distance/count triggers and global Volume Up shortcuts are unavailable.
  Normal reader swipes and page-turn keys are not intercepted.

## Extending

`OcrCatalog` owns pinned model assets and capabilities; `OcrModels` verifies imports
and opens `OcrEngine`. `CameraOcrController` owns bounded OCR/MT workers and stale
revision rejection, shared by camera and reading. `ReadingOverlayService` owns the
projection and windows. `ReadingTrigger` and `ReadingMotion` are Android-free and
have host tests. `OcrPageTranslation` preserves box identity and rejects stale work;
`OcrPageLayout` maps crop offsets and fitted-image geometry into `ReadingTranslationView`.
No Accessibility service is declared.
Reuse `ConversationTranslatorSnapshot` and `VoicePlayer`; do not add independent
credentials, downloads, translation engines or TTS implementations to the overlay.

## Hardware tests

`common-jni/src/androidTest/.../ocr/JapaneseOcrDeviceTest.kt` is an opt-in real-model
instrumentation suite for Paddle, Manga and Meiki. Build with
`./gradlew :common-jni:assembleDebugAndroidTest`, install that test APK, and stage
verified files in its **private** `files/ocr-smoke` directory using `adb shell run-as
com.sal7one.common_jni.test`. Android 16 scoped external storage can hide shell-created
external files from the test process; private staging avoids that discrepancy.
Run with `adb shell am instrument -w -r -e class
com.sal7one.common_jni.ocr.JapaneseOcrDeviceTest
com.sal7one.common_jni.test/androidx.test.runner.AndroidJUnitRunner`.
The suite skips if the opt-in directory is absent, and fails if a required file is
missing. Models/fixtures are not bundled in the app or committed as large assets.
See [validation](validation-v26.md) for results and known limits.

See [0.14.0 validation](validation-v28.md) for positioned-page checks.

Whole-page capture excludes Android status/navigation insets. Empty views clear
translations without opening controls, so scrolling through a blank page remains
uninterrupted. A drawn region stays at the same screen position until changed.

The inactive Quick Settings tile opens the same content chooser as Home; it no
longer bypasses setup to start a previously selected manga model on a website. An
active tile or notification recovers the existing controls. Automatic capture
waits for saved translator initialization, and pause/resume re-arms the settle
trigger even if the underlying page has not changed. Host tests/compilation cover
these changes; screen permission behavior and GPU/model throughput remain owner
device checks. No accessibility service or browser extension is required on Android.
