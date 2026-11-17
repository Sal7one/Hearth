# Milestone 3 · Consoles

Result: PS5 and Xbox games are first-class sources for Game mode.

There are three routes to a console's picture. Try them in this order (decision D6):

| Route | How | Needs | Risk |
| --- | --- | --- | --- |
| **A. Official remote-play app + window capture** | The console streams to Sony's *PS Remote Play* or Microsoft's *Xbox* app on the same PC; Hearth captures that window (G3.2). | The official app, the user's own sign-in in it. | Lowest: no reverse engineering, no extra licence. Works only if the app's window can be captured. |
| **B. Capture card** | Milestone 2, E9. | A capture card with HDMI passthrough. | Low. Costs hardware. |
| **C. Hearth's own console helper** | `helpers/hearth-console` speaks the console's remote-play protocol (PS5 via chiaki-ng). | AGPL-3.0 helper (decision D1), console registration. | Highest: unofficial protocol, separate licence, more maintenance. Only if A fails and the owner agrees. |

Read [`README.md`](README.md) first. Milestones 1 and 2 must be merged (route A needs G3.2;
showing captions on the TV needs E7/E8).

**The agent never signs in to PlayStation Network, Microsoft or any account, and never types a
password, PIN or account ID on the owner's behalf.** The owner signs in to the official apps
and enters console PINs themselves. Ask the owner to do those steps and wait.

---

## E10 · PlayStation 5

### G10.0 · Can the official PS Remote Play app be captured? (S, needs the owner)

**Goal.** Decide whether route A works for PS5.

**Do.**
1. Write exact steps for the owner in your report:
   - Install **PS Remote Play** for Windows from playstation.com (the owner installs).
   - On the PS5: Settings → System → Remote Play → **Enable Remote Play**.
   - Optional, to keep the TV controller connected: add a second user on the PS5 and sign the
     PC app in with that account. (Verify whether this is needed; record the result.)
   - Start a game with subtitles on, start Remote Play on the PC.
2. When the owner has it running, use Hearth's window capture (`hearth-window-capture list`,
   then the Game screen) on the Remote Play window. Check:
   - Is the picture captured, or black (protected content)?
   - Does the TV keep showing the game while Remote Play runs? Does the TV's controller keep working?
   - Approximate extra delay of the Remote Play picture compared to the TV (owner's estimate).
   - Game mode results on a short scene (lines read correctly / total).
3. Record everything in `docs/game-mode/consoles.md` (create it) under "PS5 · official app",
   with the date, app version, Windows build and PS5 firmware if the owner provides them.

**Decision after this ticket.**
- **Captured:** route A is the PS5 route. Do G10.5 (UI) with route A only. Skip G10.1–G10.4
  unless the owner asks for a hidden (headless) connection.
- **Black / blocked:** report it and **ask the owner** whether to build route C (G10.1–G10.4)
  under decision D1. Do not start G10.1 without a yes in the chat.

---

### G10.1 · Console helper skeleton (M) — only after the owner says yes

**Goal.** A separate AGPL-3.0 program that will connect to a PS5 and write HVF1.

**Read first.** `protocols.md` section 1; `desktop-media/src/main/cpp/window_capture_windows.cpp`
and `hvf_writer.h` (structure to copy — it is our own Apache code, copying into an AGPL helper is
allowed); chiaki-ng's repository README and its `lib/` folder (public API in
`lib/include/chiaki/session.h`, `discovery.h`, `regist.h`).

**Do.**
1. Folder `helpers/hearth-console/` with:
   - `LICENSE`: full AGPL-3.0 text; `NOTICE`: "Hearth Console helper. Uses chiaki-ng
     (AGPL-3.0, https://github.com/chiaki-ng/chiaki-ng)." and the source-offer sentence
     "The complete source of this program is in the Hearth repository under helpers/hearth-console."
   - `README.md`: what it does, licence boundary (it is not part of Hearth's Apache code; Hearth
     talks to it only through HVF1), how to build.
   - `prepare.py`: clones chiaki-ng at a **pinned commit** (choose the latest release tag, record
     the full commit hash in the script) into `build/console-dependencies/chiaki-ng`
     (Git-ignored), like `scripts/desktop/prepare-dependencies.py` does for other sources;
     refuses a dirty checkout.
   - `CMakeLists.txt`: builds chiaki-ng's library only (GUI, CLI, tests off; its FFmpeg decoder
     **off**), then `hearth-console` executable linking it.
2. List chiaki-ng's library dependencies on Windows (OpenSSL or its alternative, Opus,
   protobuf/nanopb, others) and how each is obtained **pinned by version and hash**. No FFmpeg.
   If a dependency can only be had through an unpinned package manager, stop and report.
3. `hearth-console --probe` prints `HEARTH_VIDEO_PROTOCOL=1`, `AVAILABLE=1`.

**Done when.** The helper builds on Windows from a clean checkout with `prepare.py` +
CMake, `--probe` works, and the README states the licence boundary. Nothing under
`helpers/hearth-console` is linked into any Hearth module.

**Do not.** Copy chiaki-ng code into Hearth's modules; vendor chiaki-ng into Git (it is fetched
at a pin); add FFmpeg; add a GUI.

---

### G10.2 · Finding and registering a PS5 (M)

**Do.**
1. `hearth-console list`: chiaki discovery on the LAN for 3 seconds; JSON array
   `[{"id":"ps5:<host-id>","name":"…","address":"192.168.1.20","state":"ready|standby"}]`.
2. `hearth-console register --address <ip>`: reads one JSON line from standard input
   `{"accountId":"<base64>","pin":"12345678"}` (never from the command line), performs
   registration, prints one JSON line with the registration result (keys needed to connect later)
   and exits 0; wrong PIN → exit 1 with "The PS5 refused the PIN. On the PS5 open Settings → System → Remote Play → Link Device for a new PIN."
3. Hearth side: a "Add PlayStation" wizard in the Game screen. The owner types their PSN
   account ID (with a link to instructions on how to find it — write the instructions in
   `docs/game-mode/consoles.md`; do not build a sign-in flow) and the PIN shown on the PS5.
   The registration result is stored with the desktop credential store
   (`DesktopCredentialStore`), never in profiles or settings JSON, never logged.
4. `wake`: `hearth-console wake --address <ip>` reading the stored registration from stdin.

**Tests.** Helper: argument and stdin JSON parsing tests (CTest). Hearth: the wizard's state
mapper; the credential store round trip with a fake store.

---

### G10.3 · Streaming the PS5 picture (L)

**Do.**
1. `hearth-console capture --owner <pid> --source ps5:<host-id>`; first stdin line is the
   stored registration JSON; after it, normal control lines (`REGION`, `RATE`, `PREVIEW`, `STOP`).
2. Ask the console for **H.264**, 1080p (720p if the console refuses), 60 fps.
3. Decode with the **Windows H.264 decoder MFT** (Media Foundation, hardware-accelerated when
   available; `MFTEnumEx` for `MFVideoFormat_H264` → NV12). Convert NV12 → BGRA for the region
   only (BT.709 limited range). Never FFmpeg.
4. Same latest-frame queue, HELLO (`"source":"ps5"`), FRAME, PREVIEW, STATUS as other helpers.
5. Connection lost → `STATUS lost` with chiaki's reason in words, exit 1.

**Tests.** CTest for NV12→BGRA conversion (known pixel values) and the frame-rate limiter.
Owner test with a real PS5: report frames arriving and Game mode results.

---

### G10.4 · PS5 audio (M)

**Do.** Decode the console's Opus audio with libopus (already a chiaki-ng dependency) to 48 kHz
stereo, downmix and resample to 16 kHz mono with `system_audio_resample.h`, and write HVF AUDIO
records (HELLO `"audio": true`). This feeds G6.3 (spoken lines).

**Tests.** CTest: an Opus test vector decodes to the expected sample count; resampler output
length for 1 s of 48 kHz is 16,000 ± 1 samples.

---

### G10.5 · PlayStation in the Game screen (M)

**Do.**
- **Route A** (always, if G10.0 found it works): a source row "PlayStation (Remote Play app)".
  It picks the PS Remote Play window automatically (process name as recorded in G10.0) and shows
  setup steps when the window is not open.
- **Route C** (only if built): "PlayStation (direct)" with discovery, the registration wizard,
  wake, and the helper source.
- Both feed the same pipeline, cover/overlay, LAN and TV outputs. For a console the useful output
  is the TV (E8) or a second screen (E7); make "Show captions on other devices" the suggested next
  step when a console source is chosen.

**Done when.** The owner plays a PS5 game with Arabic captions on the TV (or a second screen),
through route A or C. Recorded in `docs/game-mode/consoles.md`.

---

## E11 · Xbox

### G11.0 · Can the official Xbox app's remote play be captured? (S, needs the owner)

Same as G10.0, for the **Xbox app** on Windows (remote play from the owner's console) and, as a
bonus, **Xbox Cloud Gaming** in the app or a browser (cloud games need no console at all). The
owner signs in. Record results in `docs/game-mode/consoles.md` under "Xbox · official app".

**Decision after this ticket.** Captured → route A is the Xbox route; add an "Xbox (Xbox app)"
source row like G10.5. Not captured → G11.1.

---

### G11.1 · Research: a direct Xbox connection (S, no code)

**Do.** Without writing code, find the open-source projects that stream from an Xbox console
(Xbox "home streaming" over WebRTC with a Microsoft account device-code sign-in). For each:
licence, language, last activity, how sign-in works, whether it needs a browser engine or WebRTC
library, and the size of a helper built from it. Write a one-page recommendation in
`docs/game-mode/consoles.md` ("Xbox · direct options") and **ask the owner** before any build.
Until then, Xbox players use the capture card (E9).

---

## Other consoles

Nintendo Switch and older consoles have no remote-play app on PC: use a capture card (E9).
Write this in `docs/game-mode/consoles.md`.

---

## Milestone 3 acceptance

1. `docs/game-mode/consoles.md` records, for PS5 and Xbox, which route works and how well.
2. At least one route per console family delivers Game mode captions to the TV or a second
   screen, verified by the owner.
3. If route C was built: `helpers/hearth-console` builds from a clean checkout, has its
   `LICENSE`/`NOTICE`/`README`, and no Hearth module links it.
