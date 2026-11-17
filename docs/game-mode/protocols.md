# Game mode protocols and formats

Every format here is exact. Code and tests must match it byte for byte. If you need to
change a format, change this file in the same commit and bump its version number.

All integers are **little-endian**. All text is **UTF-8**. All JSON is a single object,
at most the size stated, with no extra fields accepted by readers unless stated.

---

## 1. HVF1: frames from a helper to Hearth

A helper (window capture, capture card, console) is a separate process. Hearth starts it,
writes **control lines** to its standard input, and reads **records** from its standard
output. Standard error carries at most one human-readable line per failure; Hearth shows
the last line to the user when the helper exits with a non-zero code.

### 1.1 Starting a helper

```text
<helper> --probe
<helper> list
<helper> capture --owner <pid> [source arguments]
<helper> record  --owner <pid> [source arguments]     (same as capture; for building the corpus)
```

- `--probe` prints key=value lines and exits 0 (`HEARTH_VIDEO_PROTOCOL=1`, `AVAILABLE=1|0`,
  `REASON=<text>` when unavailable). It must finish within 2 seconds and open no device.
- `list` prints one JSON array on stdout and exits 0. Each element is a source the helper
  can open. Window capture: `{"id":"hwnd:0x1A2B3C","title":"...","process":"GTA5.exe","pid":1234,"width":1920,"height":1080}`.
  Capture card: `{"id":"device:<symbolic link>","name":"Elgato HD60 X","formats":["1920x1080@60"]}`.
  At most 256 elements; titles cut to 200 characters.
- `capture --owner <pid> --source <id>` starts streaming. `--owner` is Hearth's process ID;
  the helper exits within 1 second after that process ends (same watchdog as
  `hearth-system-audio`).

### 1.2 Stream layout

```text
"HVF1"                    4 bytes, once
record*                   until END or the pipe closes
record := type:u8  length:u32  payload[length]
```

`length` ≤ 16,777,216 (16 MiB). A reader that sees a larger length, an unknown `type`, or a
truncated record stops with the error `Invalid video helper stream: <reason>`.

| type | Name | Payload |
| --- | --- | --- |
| 1 | HELLO | JSON ≤ 4 KiB: `{"protocol":1,"source":"window\|capture-card\|ps5\|xbox","width":W,"height":H,"fps":F,"audio":true\|false}`. Exactly once, first. |
| 2 | FRAME | Frame header (below) + pixels of the current **region** only. |
| 3 | PREVIEW | Frame header + the **whole** frame scaled so its width ≤ 960. Only while preview is on, at most 2 per second. |
| 4 | AUDIO | PCM16 mono 16 kHz, 2..3,200 bytes, even length. Only if HELLO said `"audio":true`. |
| 5 | STATUS | JSON ≤ 4 KiB: `{"state":"connecting\|streaming\|paused\|lost\|error","message":"..."}`. Any time. |
| 6 | END | Empty. Normal end after `STOP` or end of a recorded file. |

Frame header (24 bytes) then pixels:

| Offset | Field | Type | Meaning |
| --- | --- | --- | --- |
| 0 | sequence | u64 | Starts at 1, +1 per FRAME (PREVIEW has its own counter). Gaps mean dropped frames. |
| 8 | timestampMicros | u64 | Monotonic capture time in microseconds since the helper started. |
| 16 | fullWidth | u16 | Width of the whole source frame. |
| 18 | fullHeight | u16 | Height of the whole source frame. |
| 20 | format | u8 | 1 = BGRA8 (B, G, R, A per pixel). No other value in version 1. |
| 21 | reserved | u8×3 | Zero. |

Then for FRAME: `x:u16 y:u16 width:u16 height:u16` (8 bytes, the region in full-frame pixels)
followed by `width × height × 4` bytes. For PREVIEW: `width:u16 height:u16` followed by
`width × height × 4` bytes. Region width and height are 1..4096; the region lies inside the
full frame.

### 1.3 Control lines (Hearth → helper, standard input)

ASCII, one command per line ending in `\n`, at most 128 bytes.

| Command | Meaning |
| --- | --- |
| `REGION x y w h` | Crop to this rectangle in full-frame pixels. `REGION 0 0 0 0` means the whole frame. Takes effect on the next frame. |
| `RATE n` | Send at most `n` FRAME records per second (1..30). Default 10. |
| `PREVIEW on` / `PREVIEW off` | Start or stop PREVIEW records. Default off. |
| `STOP` | Finish: send END and exit 0. |

An unknown or malformed command makes the helper write `STATUS error` and exit 2. Closing
standard input is the same as `STOP`.

### 1.4 Rules every helper keeps

1. **Latest frame wins.** Capture never waits for the pipe. Keep at most 2 frames waiting;
   when full, drop the oldest. Count drops and report them every 10 seconds in
   `STATUS {"state":"streaming","message":"dropped N frames"}` when N > 0.
2. **No frame without change of time.** Timestamps strictly increase.
3. **Bounded memory.** Under 300 MB resident at 4K sources.
4. **Exit codes:** 0 normal end, 1 failure (reason on stderr), 2 bad command line or control line.
5. **Static C runtime** on Windows (`/MT`), no DLLs beyond Windows components (checked by
   `scripts/desktop/windows_stages.py` `require_system_imports` style checks in G3.5).

### 1.5 Recorded clips

A clip is an HVF1 stream saved to a file with the extension `.hvf`, written by
`<helper> record ... > clip.hvf`. Recorded clips use `REGION 0 0 0 0` (whole frame) and
`RATE 10` so the corpus can test any region later. A 60-second 1080p clip at 10 fps is about
4.9 GB uncompressed; record at most 60 seconds per clip.

---

## 2. LAN caption stream (read-only)

Off by default. When the user turns on **Show captions on other devices**, Hearth listens
on all IPv4 interfaces on port **47630** (configurable 1024..65535). It serves only the
routes below. It never accepts audio, text, settings or commands from the LAN.

### 2.1 Pairing

- Each paired device has its own **display token**: 32 random bytes, base64url without
  padding (43 characters). Tokens are stored in Hearth's desktop credential store, never in
  settings JSON or logs. At most 8 paired devices; revoking deletes the token.
- **Browser pairing:** Hearth shows a QR code of
  `http://<pc-lan-ip>:47630/display/#t=<token>`. The page posts the fragment's token to
  `/display/connect`, receives an `HttpOnly; SameSite=Strict; Path=/display` cookie and
  removes the fragment from its address (same pattern as the OBS page in
  `desktop-integration/src/main/kotlin/com/sal7one/hearth/integration/OverlayPage.kt`).
- **TV app pairing:** the TV app's pairing screen shows its own address and port
  (e.g. `192.168.1.50:47631`) and a 6-digit code. On the PC the user types both into Hearth's
  "Pair a TV" dialog. Hearth then sends
  `POST http://<tv>:<port>/pair` with JSON `{"code":"123456","stream":"http://<pc-ip>:47630/display/events","token":"<token>","name":"<pc name>"}`.
  The TV accepts only while its pairing screen is open (5 minutes), only the code it shows,
  at most 5 wrong codes before it shows a new code. No network discovery is used in
  version 1 (nothing to type on the TV; the PC keyboard does the typing).

### 2.2 Routes

| Route | Method | Auth | Response |
| --- | --- | --- | --- |
| `/display/` | GET | none | The second-screen HTML page (static, no inline secrets). |
| `/display/app.js` | GET | none | Its script. |
| `/display/connect` | POST | body `{"token":"..."}` | 204 + cookie, or 401. Body ≤ 1 KiB. |
| `/display/events` | GET | cookie or `Authorization: Bearer <token>` | `text/event-stream` (2.3). |
| anything else | any | — | 404. Methods other than listed: 405. |

Limits: 16 open event streams in total, 4 per token; request headers ≤ 8 KiB; idle
connections closed after 60 s without a read. Every response carries
`Cache-Control: no-store`. The listener stops by itself 2 hours after the last viewer
disconnects, and when the user turns the feature off (all streams closed at once).

### 2.3 Events

Server-sent events. Each event has `id:` (a counter), `event:` and one `data:` line of JSON
(≤ 8 KiB). A comment line `: ping` every 15 seconds keeps connections alive. A client that
reconnects with `Last-Event-ID` receives the current caption state, not a replay.

```text
event: caption
data: {"id":"g42","text":"يفتح المتحف في التاسعة.","original":"The museum opens at nine.","speaker":"FRANKLIN","source":"ocr|speech","box":{"left":0.21,"top":0.82,"right":0.79,"bottom":0.9},"rtl":true,"final":true}

event: clear
data: {"id":"g42"}

event: style
data: {"fontScale":1.0,"background":0.72,"position":"cover|above|below|bottom","showOriginal":false}

event: status
data: {"state":"running|paused|stopped","message":"..."}
```

- `box` is the subtitle's place in the game picture (0..1), or `null` for speech captions.
- `original` and `speaker` may be `null`. `text` is never empty; a caption with nothing to
  show is a `clear`.
- At most 3 captions are visible at once; a fourth `caption` implies `clear` of the oldest.

---

## 3. Game profile (JSON)

Stored by `desktop-data` (G4.1) as one file per profile under the Hearth data folder in
`game-profiles/<id>.json`, at most 64 KiB, at most 200 profiles. Export/import uses the same
format.

```json
{
  "format": "hearth.game-profile",
  "version": 1,
  "id": "gta-v",
  "name": "Grand Theft Auto V",
  "executables": ["GTA5.exe", "GTA5_Enhanced.exe"],
  "area": {"left": 0.15, "top": 0.74, "right": 0.85, "bottom": 0.95},
  "ocrLanguage": "en",
  "targetLanguage": "ar",
  "maxLines": 3,
  "speakerStyle": "prefix-colon",
  "placement": "cover",
  "glossary": [
    {"source": "Los Santos", "target": "Los Santos", "keep": true},
    {"source": "Lamar", "target": "لامار"}
  ],
  "translation": null
}
```

| Field | Rule |
| --- | --- |
| `id` | `[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?`, unique |
| `name` | 1..100 characters |
| `executables` | 0..16 file names, each 1..100 characters, no path separators; matching is case-insensitive |
| `area` | 0 ≤ left < right ≤ 1, 0 ≤ top < bottom ≤ 1, width ≥ 0.05, height ≥ 0.03 |
| `ocrLanguage` / `targetLanguage` | language codes as used elsewhere in Hearth (`[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8}){0,2}`) |
| `maxLines` | 1..4 |
| `speakerStyle` | `none`, `prefix-colon` (e.g. `FRANKLIN: text`), `line-above` (a short name line above the text) |
| `placement` | `cover`, `above`, `below`, `overlay` (Hearth's floating caption window) |
| `glossary` | 0..2,000 entries; `source` 1..100 chars; `target` 0..100 chars; `keep: true` means never translate `source` and show it unchanged |
| `translation` | `null` (use the translator saved in Hearth) or an `EngineSelection` in the same JSON shape `SetupCodec` writes |

Unknown fields are refused with `Unsupported game profile field: <name>`.

---

## 4. Test corpus

The corpus measures quality on real games. It is **never committed** (game footage is the
publisher's copyright). It lives at `build/game-corpus/` on the machine that runs the
evaluation.

```text
build/game-corpus/
  <clip-id>/                   e.g. gta-v-001
    clip.hvf                   HVF1 recording, whole frame, 10 fps, ≤ 60 s
    clip.json                  metadata (below)
    truth.json                 the subtitles a human saw (below)
    audio.wav                  optional: the game's own audio, 16 kHz mono PCM16, starting with the first frame (G6.4)
```

`clip.json`:

```json
{"game":"Grand Theft Auto V","source":"window","language":"en","area":{"left":0.15,"top":0.74,"right":0.85,"bottom":0.95},"notes":"night driving, two speakers"}
```

`truth.json` — one entry per subtitle, in order:

```json
[
  {"startMs": 1200, "endMs": 4100, "speaker": "FRANKLIN", "text": "You know what, man? Let's go."},
  {"startMs": 4300, "endMs": 7000, "speaker": null, "text": "Get in the car."}
]
```

- `startMs`/`endMs` are measured from the first frame of the clip, to the nearest 100 ms
  (the frame where the subtitle first and last appears).
- `text` is exactly what the game shows, lines joined with one space, without the speaker.
- An entry may add `"spoken": true` when the line is only heard, with no subtitle on screen
  (then `text` is what is said). Such entries count only for the speech measures (G6.4).

### 4.1 Evaluation report

`GameCorpusEvaluation` (G0.4) writes `build/game-corpus/report.json`:

```json
{
  "clips": 12, "expectedLines": 340, "captionedLines": 336, "exactLines": 325,
  "flickers": 0, "falseCaptions": 3,
  "spokenExpected": 40, "spokenCaptioned": 35,
  "latencyMs": {"p50": 520, "p95": 1180, "max": 2400},
  "cpuPercentOfOneCore": {"idle": 2.1, "active": 38.0},
  "perClip": [{"id": "gta-v-001", "expected": 30, "captioned": 30, "exact": 29, "latencyP50": 480}],
  "engines": {"ocr": "ocr-latin", "translation": "marian-local:ct2-quickmt-en-ar"},
  "machine": "Windows 11, 8-core CPU, NVIDIA RTX 30-series or newer", "date": "2026-11-20"
}
```

Matching rules: a caption **matches** an expected subtitle when its original text has
normalized similarity ≥ 0.9 (`TextSimilarity.ratio`, G2.3) and it first appears between
`startMs` and `endMs + 1500`. **Exact** means the normalized texts are equal. A
**flicker** is a caption for the same expected subtitle replaced by a different original
within 1,500 ms. A **false caption** matches no expected subtitle. **Latency** is the time
from `startMs` to the caption's first appearance with its translation.
