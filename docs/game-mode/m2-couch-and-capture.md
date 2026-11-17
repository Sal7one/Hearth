# Milestone 2 · Couch and capture

Result: Game mode also captions spoken dialogue from the game's own audio; captions can be
shown on a phone, tablet or browser on the same network and on the TV itself through the
Hearth TV Display app; consoles work through a capture card.

Read [`README.md`](README.md) and [`protocols.md`](protocols.md) section 2 first. Milestone 1
must be merged.

---

## E6 · Captions from the game's own audio

GameTranslator cannot do this. A lot of game dialogue has no subtitle (radio chatter, crowd
lines, players who turn subtitles off). Hearth already turns PC audio into captions; these
tickets point that at **only the game's process** and merge it with the subtitle reader.

### G6.1 · Capture only the game's audio on Windows (M)

**Read first.** `desktop-media/src/main/cpp/system_audio_windows.cpp` (today it captures
everything **except** Hearth with `PROCESS_LOOPBACK_MODE_EXCLUDE_TARGET_PROCESS_TREE`);
`desktop-media/src/main/kotlin/com/sal7one/hearth/desktop/media/DesktopSystemAudioRecorder.kt`;
`desktop-runtime/src/main/kotlin/com/sal7one/hearth/desktop/runtime/DesktopPcmCapture.kt`.

**Do.**
1. Helper: add a command `capture-process <owner-pid> <game-pid>` that uses
   `PROCESS_LOOPBACK_MODE_INCLUDE_TARGET_PROCESS_TREE` with `TargetProcessId = game-pid`.
   Everything else (HSA1 output, resampling, silence fill, STOP, owner watchdog) is the same
   code path. The existing `capture <pid>` command must behave exactly as before.
2. Process loopback needs Windows build 20348 or later. On older builds `capture-process`
   exits 1 with `"Capturing one program's audio needs Windows 10 21H2 or later"`. Do **not**
   fall back to whole-PC audio silently.
3. `--probe` adds the line `INCLUDE_PROCESS=1|0`.
4. Kotlin: `DesktopSystemAudioRecorder.forProcess(dataDirectory, gamePid)` and
   `class DesktopGameAudioCapture(dataDirectory: Path, gamePid: Long) : DesktopPcmCapture`.
5. macOS (Mac session, separate commit): the same command in `system_audio_macos.mm` using an
   `SCContentFilter` that includes only the game's `SCRunningApplication`.

**Tests.**
- Kotlin unit test: the command line built for `forProcess` is
  `[helper, "capture-process", <hearth pid>, <game pid>]`.
- Opt-in integration test (`HEARTH_GAME_AUDIO_SMOKE=1`): start a child Java process that plays
  a 2-second 440 Hz tone at low volume with `javax.sound.sampled`; capture with its pid; assert
  the captured RMS is clearly above silence and that a second capture of an idle process
  (e.g. another child that plays nothing) stays near silence.

**Done when.** Both tests pass on the owner's Windows PC; `capture <pid>` regression tests still pass.

---

### G6.2 · Merging subtitles and speech (M)

**Do.** Core, `CaptionMerger.kt`:
```kotlin
class CaptionMerger(
    private val overlapToMerge: Double = 0.5,
    private val windowMs: Long = 1_500,
    private val minDisplayMs: (Int) -> Long = { (1_200L + 45L * it).coerceIn(1_200L, 6_000L) },
) {
    /** Subtitle events from the pipeline (already translated). */
    fun onSubtitle(event: GameEvent, nowMs: Long): List<GameEvent>
    /** A final speech segment with its translation (null when translation is off). */
    fun onSpeech(original: String, translation: String?, startMs: Long, endMs: Long, nowMs: Long): List<GameEvent>
    fun tick(nowMs: Long): List<GameEvent>
}
```
Rules:
1. Subtitle events pass through unchanged.
2. A speech segment whose time range overlaps (±`windowMs`) a subtitle that was visible, and
   whose `TextSimilarity.tokenOverlap` with that subtitle's original is ≥ `overlapToMerge`, is
   dropped (the subtitle is more accurate).
3. Otherwise the speech segment becomes `Show(GameCaption(id = "s<n>", source = SPEECH, box = null, …))`
   and is cleared after `minDisplayMs(text length)` via `tick`.
4. If a subtitle arrives that matches a visible speech caption (same overlap rule), emit
   `Clear(speech id)` before passing the subtitle's `Show` (subtitles often appear a moment
   after the voice).
5. At most 3 captions visible in total; a fourth clears the oldest.

**Tests.** One per rule, plus a scripted timeline: voice line with no subtitle → speech caption;
voice line with a matching subtitle 300 ms later → speech caption replaced by the subtitle;
non-matching subtitle → both visible.

---

### G6.3 · Speech in Game mode (M)

**Depends on.** G6.1, G6.2.

**Do.**
1. Game screen, Display section: switch **"Also caption spoken lines"**. Enabled only when a
   speech model is saved in Hearth (show which); otherwise a link to Speech settings.
2. When on: the controller starts `DesktopGameAudioCapture` for the game window's process
   (from the window list `pid`), runs the existing recognition path (`engines.recognize` with
   `PipelineInput.AudioStream`, the saved speech selection and the profile's language), sends
   final segments through the same `GameTranslator` (with the pipeline's cache) and into the
   `CaptionMerger`, whose output feeds the overlay, cover windows (speech captions use the
   caption window, never cover — they have no box) and the session.
3. Capture-card and console sources (G9, M3) provide audio through HVF AUDIO records instead;
   use `FrameSource.audio` when the source has audio.
4. Stopping Game mode stops recognition and joins it.

**Tests.** Controller test with a fake recognizer emitting scripted segments and a fake
subtitle source: merged events reach the overlay in the right order.

---

### G6.4 · Measuring spoken lines (S)

**Do.** Extend the corpus (`protocols.md` section 4) with an optional `audio.wav` per clip
(16 kHz mono PCM16, aligned to the first frame) and an optional `"spoken": true` flag on
`truth.json` entries that have no on-screen subtitle. `GameCorpusEvaluation` replays the audio
through the speech path when present and reports `spokenExpected`, `spokenCaptioned` in
`report.json`. Recording: run `hearth-system-audio capture-process` alongside the window
capture `record` (document the two commands in `docs/game-mode/corpus.md`, created here).

---

## E7 · Captions on other devices (LAN)

Decision D2 applies: off by default, read-only, paired devices only.

### G7.1 · The LAN caption server (L)

**Read first.** `protocols.md` section 2 (exact behaviour);
`desktop-integration/src/main/kotlin/com/sal7one/hearth/integration/DesktopIntegrationServer.kt`
(HTTP server style, `HttpFailure`, SSE writing, limits) and `IntegrationEvents.kt`;
`desktop-data/src/main/kotlin/com/sal7one/hearth/desktop/data/DesktopCredentialStore.kt`
(how secrets are stored on desktop).

**Do.**
1. Core: `DisplayCaption.kt`:
   `data class DisplayCaption(val id: String, val text: String, val original: String?, val speaker: String?, val box: FrameBox?, val source: CaptionSource, val rtl: Boolean)`
   and `fun GameCaption.toDisplay(targetLanguage: String): DisplayCaption` (text = translation
   ?: original; `rtl` for `ar fa ur he ps sd ug yi`).
2. `desktop-integration/src/main/kotlin/com/sal7one/hearth/integration/LanCaptionServer.kt`:
   ```kotlin
   class LanCaptionServer(port: Int = 47630, tokens: DisplayTokenStore, clock: () -> Long = System::currentTimeMillis) : AutoCloseable {
       fun start(); fun stop()
       fun show(captions: kotlinx.coroutines.flow.StateFlow<List<DisplayCaption>>, style: DisplayStyle): AutoCloseable
       val viewers: kotlinx.coroutines.flow.StateFlow<Int>
   }
   class DisplayTokenStore(credentials: …) { fun pair(name: String): String /*token*/; fun revoke(id: String); fun list(): List<PairedDisplay>; fun authenticate(token: String?): PairedDisplay? }
   ```
   - Bind `InetSocketAddress(port)` (all IPv4 interfaces) only in `start()`.
   - Routes, limits, cookie flow, events, ping, `Last-Event-ID` behaviour, idle auto-stop:
     exactly `protocols.md` section 2. Token comparison in constant time
     (`MessageDigest.isEqual`).
   - Events are computed by diffing the caption list: new id → `caption`, removed id →
     `clear`, changed text → `caption` with the same id.
   - The server never logs tokens or caption text.
3. Live captions (speech sessions from the Captions screen) can also be shown: an adapter
   from `PipelineSession` (`CaptionSegment` → `DisplayCaption` with `box = null`).

**Tests** (`LanCaptionServerTest.kt`, using a random free port and `HttpClient`):
no token → 401; wrong token → 401; bearer token → stream opens; browser cookie flow
(`/display/connect` then `/display/events` with the cookie); POST to `/display/events` → 405;
unknown path → 404; 17th stream → 503; 5th stream for one token → 503; caption added/changed/
removed → `caption`/`caption`/`clear` events; reconnect with `Last-Event-ID` → current state only;
ping after 15 s (injected scheduler/clock); auto-stop 2 h after the last viewer (injected
clock); `stop()` closes all streams within 1 s; revoked token is refused on the next request.

**Done when.** Tests pass; the server is not started anywhere yet (G7.3 adds the switch).

---

### G7.2 · The second-screen page (M)

**Do.**
1. `desktop-integration/src/main/resources/display/index.html` and `app.js` (served by
   `LanCaptionServer` from resources; no external scripts, fonts or CDNs).
2. Page: black background, large white text centred near the bottom (font size follows
   `style.fontScale` and the viewport width), speaker in a smaller line above, original text
   optionally below in grey, right-to-left for `rtl` captions, max 3 captions stacked.
3. Connection: read `#t=` from the address, POST `/display/connect`, then
   `history.replaceState` to remove the fragment; open `EventSource('/display/events')`;
   reconnect with backoff 1, 2, 4, 8, 15 s; show "Waiting for Hearth…" while disconnected.
4. Keep the screen awake with `navigator.wakeLock.request('screen')` when available (ignore
   failure). A fullscreen button.
5. Desktop: show a QR code of the pairing URL. Add `libs.zxing.core` (already in
   `gradle/libs.versions.toml`) to `desktopApp`, render the QR with ZXing's `QRCodeWriter`
   into an `ImageBitmap`.

**Tests.** Server test that `/display/` and `/display/app.js` are served with
`Cache-Control: no-store` and correct content types; a QR test that decodes the generated
matrix back (ZXing `QRCodeReader`) to the same URL.

**Done when.** On the owner's Windows PC, scanning the QR with a phone on the same Wi-Fi shows live
game captions (the owner tests; you prepare and describe the steps).

---

### G7.3 · "Show captions on other devices" in the app (M)

**Do.**
1. In the Game screen (Display section) and the Captions screen: a switch **Show captions on
   other devices**. Turning it on shows, before starting the server:
   "Devices on your network that have this link can see your captions. Nothing else on this
   PC is shared." with Continue / Cancel.
2. Panel when on: the PC's network addresses (non-loopback IPv4 from `NetworkInterface`, with
   the interface's display name; let the user choose if more than one), the QR, "Pair a TV"
   (G8.2), paired devices with Revoke, number of viewers, and Stop.
3. Windows shows a firewall prompt the first time Hearth listens. Explain it in the panel:
   "If Windows asks, allow Hearth on Private networks." Never change firewall rules from code.
4. Turning the switch off, closing Hearth, or 2 hours without viewers stops the server.

**Tests.** State mapper tests for off / confirming / on with viewers / port in use (shows
"Port 47630 is in use; choose another port" with a port field).

---

### G7.4 · Settings and documentation (S)

Persist the port and the chosen interface in the desktop UI preferences (not the token).
Write `docs/game-mode/second-screen.md`: what it does, privacy, firewall, troubleshooting.

---

## E8 · Hearth TV Display (Android TV app)

A small, separate app for the TV. It shows the TV's HDMI input (where the console is plugged in)
and draws Hearth's captions on top. It does no recognition or translation itself: the PC (or
later a phone) does that and streams captions over the LAN.

### G8.1 · The module (M)

**Read first.** `settings.gradle.kts`; `app/build.gradle.kts` (SDK levels: min 28, target 36,
signing, Kotlin setup); `app/src/main/AndroidManifest.xml` (TV launcher entries); `gradle/libs.versions.toml`.

**Do.**
1. New module `tv-display/`, included in `settings.gradle.kts` **inside** the block that is
   skipped for desktop-only builds.
2. `applicationId = "com.sal7one.hearth.tvdisplay"`, min SDK 28, target SDK 36, same Kotlin
   and Java versions as `app`. Build types `debug` and `qa` signed exactly like `app`'s
   (debug key; D7). No Compose (plain Views keep it small and fast on TVs).
3. Manifest: `LEANBACK_LAUNCHER` activity, `android.software.leanback` `required="false"`,
   `android.hardware.touchscreen` `required="false"`, a 320×180 banner. Permissions:
   `INTERNET`, `ACCESS_NETWORK_STATE`. Nothing else in this ticket.
4. One activity `DisplayActivity` with a black screen and the text "Hearth TV Display".

**Run.** `./gradlew :tv-display:assembleDebug :tv-display:testDebugUnitTest` (needs the Android SDK).

**Done when.** The APK builds; size under 5 MB; `aapt dump permissions` shows only the two.

---

### G8.2 · Pairing a TV with the PC (L)

**Goal.** The user pairs the TV with Hearth on the PC without typing on the TV.

**Design (update `protocols.md` section 2.1 in this commit if anything changes).**
- The TV's pairing screen shows the TV's network address and port, and a 6-digit code, e.g.
  "On your PC: Hearth → Show captions on other devices → Pair a TV → enter 192.168.1.50:47631 and code 482913".
- Hearth (PC) has a "Pair a TV" dialog: address field and code field. It sends the `POST /pair`
  defined in `protocols.md` section 2.1 to the TV.

**Do (TV).**
1. `PairingServer.kt`: a minimal HTTP/1.1 server on `ServerSocket(0)` (or 47631 if free),
   accepting only `POST /pair` with `Content-Length` ≤ 2 KiB and headers ≤ 8 KiB, one request
   per connection, 5-second read timeout. Open only while the pairing screen is shown, at most
   5 minutes. Wrong code: 401 and a new code after 5 wrong attempts. Correct: store and reply 204,
   close the server, go to the display screen.
2. Store `{stream URL, token, PC name}` encrypted: AES-GCM key in the Android Keystore
   (`KeyGenParameterSpec`, alias `hearth-display`), ciphertext in app-private preferences. Never
   log the token.
3. Unpairing from the TV's menu deletes it.

**Do (PC).** In the panel from G7.3: "Pair a TV" → address + code → `DisplayTokenStore.pair(name)`
→ send `POST /pair` with a 5-second timeout → show the result. On failure, revoke the new token.

**Tests.** TV JVM unit tests for the HTTP request parser (limits, malformed requests, wrong
method/path, wrong code counter) and the encrypted store (with a fake key provider). PC test for
the pairing client against a fake TV server.

---

### G8.3 · Showing the HDMI input (M, needs the owner's TV)

**Read first.** Android documentation for `android.media.tv.TvView`, `TvInputManager`,
`TvInputInfo.TYPE_HDMI` and `TvContract.buildChannelUriForPassthroughInput`.

**Do.**
1. `HdmiPicture.kt`: list `TvInputManager.tvInputList` entries of type HDMI with their labels.
   If none are visible to the app, report `Unavailable("This TV does not let apps show its HDMI inputs")`.
2. Full-screen `TvView` tuned to `buildChannelUriForPassthroughInput(inputId)` of the chosen
   input (remembered). Handle `onDisconnected`, `onVideoUnavailable` with the reason shown.
3. Settings menu (remote's Menu or a long press of OK): choose HDMI input, choose PC, unpair.

**Done when.** The owner installs the debug APK on their TV and reports whether the HDMI picture
shows. Record the TV model and result in `docs/game-mode/tv-display.md`. If it does not show,
G8.5 becomes the default mode.

**Do not.** Ask for system or signature permissions (`TV_INPUT_HARDWARE` etc.); a normal app
cannot get them.

---

### G8.4 · Drawing captions on the TV (M)

**Do.**
1. `CaptionStream.kt`: SSE client over `HttpURLConnection` (no new libraries): bearer token,
   `Last-Event-ID`, read timeout 45 s (pings come every 15 s), reconnect backoff 1, 2, 4, 8, 15 s,
   parse `caption`, `clear`, `style`, `status` exactly as `protocols.md` section 2.3; ignore
   unknown events; refuse data lines over 8 KiB.
2. `CaptionLayer.kt`: a `FrameLayout` above the `TvView` with up to 3 `OutlinedTextView`s (draw
   the text twice: a 4-px black stroke, then the fill). Placement: with a `box`, cover / above /
   below it in TV coordinates (the console picture fills the screen at 16:9; map normalized
   coordinates to the view size); without a box, bottom centre. Right-to-left text aligned
   right. Text size from `style.fontScale` × 3.2% of the screen height.
3. Captions disappear on `clear`; if the stream drops, all captions clear after 5 s.

**Tests.** JVM tests for the SSE parser (multi-line events, comments, ids, oversize line,
unknown event) and the placement math (box → pixels, edges, RTL).

---

### G8.5 · When the TV cannot show HDMI inside an app (M)

**Do.** Two fallback modes, chosen automatically when G8.3 reports `Unavailable`, also selectable:
1. **Captions only:** black screen with captions (works as a second screen next to the TV, or on
   a second TV).
2. **Over other apps:** if the user grants "Display over other apps" (on TVs that offer it:
   Settings → Apps → Special app access), a transparent `TYPE_APPLICATION_OVERLAY` window with
   the caption layer, so the user can watch HDMI with the TV's own input switcher. Explain
   exactly how to grant it; detect with `Settings.canDrawOverlays`.

**Done when.** Both modes work on an Android TV emulator image (captions only) and the owner
reports the overlay result on their TV.

---

### G8.6 · Building and shipping the TV app (S)

**Do.**
1. `docs/game-mode/tv-display.md`: what it is, install with a USB stick or the TV's file
   manager (the owner installs; we never use `adb` on the owner's devices), pairing, modes,
   troubleshooting, tested TVs.
2. Release asset name: `hearth-tv-display-<version>-qa.apk`, built on the Mac that holds the
   shared QA key (decision D7), listed in `SHA256SUMS`.

---

## E9 · Capture cards (any console, no account needed)

The console's HDMI goes into a capture card with HDMI passthrough to the TV; the PC reads the
card. This works for PS5, Xbox, Switch and anything else, with no remote-play account. PS5:
HDCP must be off for capture (PS5 Settings → System → HDMI → Enable HDCP).

### G9.1 · Windows capture-card helper (L)

**Read first.** `protocols.md` section 1; `window_capture_windows.cpp` (G3.2) and
`hvf_writer.h`; `system_audio_windows.cpp` (WASAPI capture, resampling with
`system_audio_resample.h`); Microsoft documentation for `MFEnumDeviceSources`,
`IMFSourceReader`, `MF_SOURCE_READER_ENABLE_VIDEO_PROCESSING`.

**Do.** `desktop-media/src/main/cpp/capture_card_windows.cpp` → `hearth-capture-card.exe`:
1. `list`: video capture devices (`MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_GUID`) with their
   symbolic link as `id`, friendly name, and native formats as `"WxH@fps"` (up to 32 per device);
   plus audio capture endpoints (`IMMDeviceEnumerator`, `eCapture`) as
   `{"id":"audio:<endpoint id>","name":"…"}`.
2. `capture --owner <pid> --source device:<link> [--audio audio:<endpoint id>] [--format WxH@fps]`:
   open with `IMFSourceReader`, enable video processing and request `MFVideoFormat_RGB32`
   (BGRX); default format: 1920×1080 at the highest frame rate ≤ 60 the device offers.
   Read samples on a worker thread; crop the region; force alpha to 0xFF; push to the latest-frame
   queue; HVF FRAME/PREVIEW as in G3.2.
3. Audio (when `--audio`): WASAPI shared-mode capture of that endpoint → downmix and resample
   with `system_audio_resample.h` → HVF AUDIO records (HELLO `"audio": true`).
4. Device unplugged → `STATUS lost "The capture card was disconnected"`, exit 1. All black
   frames for 5 s → `STATUS streaming "The picture is black. On PS5, turn off HDCP: Settings → System → HDMI."`.

**Tests.** CTest for the format chooser (pure function: list of formats → choice) and the
BGRX→BGRA conversion. Real device test is the owner's (no capture card on the build machine);
write exact manual steps in the ticket report.

---

### G9.2 · Capture cards in the Game screen (M)

**Do.** Add "Capture card" sources from `hearth-capture-card list`, an audio input picker
(defaulting to an endpoint whose name contains the card's name), the HDCP hint, and wire
`HelperFrameSource` with the card's command. Package the helper like G3.5 (self-check line
`capture-card=`).

**Tests.** Mapper tests; packaged check passes.

---

### G9.3 · macOS capture cards (L) — for the Mac session

AVFoundation (`AVCaptureDevice.DiscoverySession` for external video devices,
`AVCaptureVideoDataOutput` with `kCVPixelFormatType_32BGRA`, audio from the same device) in
`desktop-media/src/main/cpp/capture_card_macos.mm`; same HVF1 output and commands. Camera
permission prompt text in the app's `Info.plist` must already cover it (check
`desktopApp/build.gradle.kts` `infoPlist`; add `NSCameraUsageDescription` if missing).

---

## Milestone 2 acceptance

1. All E6–E9 tickets merged, gates green, packaged check passes with both helpers.
2. A game window with subtitles off produces speech captions; with subtitles on, subtitles win.
3. A phone shows live captions by scanning the QR.
4. The owner's TV runs Hearth TV Display in HDMI mode or a fallback mode, with live captions.
5. If the owner has a capture card: a console game through the card with captions on the TV.
