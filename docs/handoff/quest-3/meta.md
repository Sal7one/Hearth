# Quest 3 interaction brief

The [Quest 0.5.0 development build](../../../quest/README.md) includes continuous
English subtitles with local translation, single-face placement and optional
hands-free Start and Stop. Quest + adds OpenAI, OpenRouter and ElevenLabs
speech recognition and reading voices. Four optional text translators share the Android protocols. Both
editions include Space Setup, an MRUK room map, movable name tags, an experimental speaker estimate
and independent panel sizing. The [browser simulator](../../../quest/showcase/README.md)
has a synthetic 3D café, a local media mode and a gallery of host-rendered
panels. Hardware validation is pending. The original brief below describes
the earlier handoff and future paired PC inference.

[Windows handover](../../HANDOVER-WINDOWS-2026-12-21.md) · [Live contract](live-protocol.md) · [Demo events](session.jsonl)

**Meta agent handoff.** Build the headset experience against the synthetic
events first. The PC team owns transport, provider settings, model work
and cancellation. No Quest module ships in the reviewed version.

## Subtitles in a room

Use an immersive passthrough activity. Treat a caption panel in the Hearth
experience as the first deliverable. Overlaying other XR apps needs separate
platform evidence. Use the Kotlin [Meta Spatial SDK room sample](https://developers.meta.com/vr/documentation/android-apps/spatial-sdk/spatial-sdk-sample-mruk/)
to explore controller or hand rays against room surfaces. Where room data
is unavailable, keep captions and vocabulary accessible from the panel.

1. Open a compact menu with **Listen**, **Label** and **Review**. Keep
   mute, stop and connection state reachable during capture. Show which
   audio or text goes to the PC or a selected provider before starting.
2. Begin with a movable panel below eye level. Let the wearer recenter,
   pin in the room, change distance, font size and contrast, or choose
   original, translation or both. Avoid a panel fixed over a face.
3. Replace a partial in the same slot. Show a final immediately, then
   update its translation in place. Preserve reading order and keep the
   latest two turns legible. Use independent text direction for Arabic
   and English. Avoid pushing a whole panel across the room on each word.
4. Keep read-aloud off until selected. Show when audio is playing. Provide
   instant stop. Check for headset speaker audio returning to the mic.
   Avoid recording synthesized translations as a new speaker.
5. Default to anonymous captions. A speaker number is session-local and
   supplies no position. A wearer may attach a badge to a chosen seat
   or enter a temporary name. Clear that association on a session reset.
   Never infer a real identity, gaze target or moving face from an audio
   speaker ID.

**Try the trace.** Read UTF-8 JSON lines and dispatch at `atMs` since demo
start. Create a local pending selection `word-1` revision 1 before 2,450 ms.
The first question should gain its translation once. While that voice
plays, “On the shelf.” should appear and translate. The voice error leaves
both captions readable. The cancelled second label must never pop up.
These are mock inputs, with no simulated mic, engine or audio output needed.

The desktop [integration snapshots](../../../desktop-integration/README.md)
on this branch also include an optional speaker number. Their legacy
`original` display value already includes the speaker prefix when present.
In the proposed Quest events, send the original words and speaker field
separately to avoid a double badge.

## Labels that help someone learn

```mermaid
flowchart TD
    A["Point at a wall, shelf or object"] --> B{"Surface hit?"}
    B -->|No| C["Save a word card without a position"]
    B -->|Yes| D["Keep hit pose and selection revision locally"]
    D --> E{"Where does the word come from?"}
    E -->|Typed or spoken term| F["Translate the confirmed term"]
    E -->|Printed text| G["One approved crop for OCR"]
    E -->|Unlabelled item| H["Optional object suggestion from PC"]
    G --> F
    H --> F
    F --> I["Edit both languages and confirm"]
    I --> J["Save local anchor and word card"]
    J --> K{"Anchor found on return?"}
    K -->|Yes| L["Reveal, pronounce or quiz"]
    K -->|No| M["Hide spatial label and offer re-pin"]
    M --> D
```

**Start without raw camera access.** A learner points to the shelf and
types “cup” or confirms the spoken word. Send only the word and language
pair for translation. Offer a correction, optional short example, and
a tap to hear `كوب`. In review mode hide the answer until the learner
tries it. The wearer can also pin a wall note such as “Turn off the light.”

**Use two kinds of persistence.** Store the card separately from its
position. Suggested fields are local card ID, term, source and target
language, corrected translation, optional example and review progress.
A placement adds local anchor UUID, pose offset, normal and display scale.
Resolve on entry, hide on tracking loss, let the wearer move or detach a
card and erase stored anchors when deleted. A mug can move away from the
shelf. A fixed world anchor cannot track it. Attach the label to a resting
place or let the wearer re-pin it. Keep room geometry and the anchor map
on the headset. See [Meta spatial anchor storage and removal](https://developers.meta.com/vr/documentation/native/android/openxr-lsa-overview/).

## Optional camera path

Ordinary [passthrough](https://developers.meta.com/vr/essentials/horizon-os-passthrough/)
does not give the app raw frames. For a user-initiated crop, check
[Horizon OS camera support and permission](https://developers.meta.com/vr/documentation/android-apps/features-overview/)
and [Meta's camera data requirements](https://developers.meta.com/vr/documentation/unity/unity-pca-overview/)
on the actual SDK and headset before enabling any transfer. Use the
headset-camera capability and request only the access needed. If a
permission is refused, preserve manual labels and live captions.

- Keep the camera ID, capture timestamp, pose, intrinsics, crop rectangle,
  rotation, scale and selection revision together on Quest. Project the
  hit into the actual camera frame, clip the crop and preview what would
  leave the device. Reject stale or off-camera selections.
- If allowed and explicitly requested, send one small downscaled crop to
  the paired PC. Avoid full-room uploads and continuous inference. Send
  dimensions and a transient request ID. Keep faces, room maps, depth,
  anchors and unrelated text out. Release the frame and camera promptly.
- For printed text, reuse the PC PaddleOCR reader behind a new route. Return
  words, confidence and boxes in crop pixels. Reverse the crop transform
  before raycasting into the scene. A 2D box alone has no world depth.
- For a plain cup, use manual naming or a separately advertised vision
  model. Ask for confirmation of ambiguous suggestions. Translate only
  once per confirmed term. Ignore a reply after the pointer selection
  changes, the room changes or the user cancels. Keep crops ephemeral.
- Prefer an independent, lightweight XR client consuming `hearth-core`.
  [Android's preview](../../../app/src/main/java/com/sal7one/transiber/ocr/CameraPreview.kt#L38-L55)
  expects a phone camera. Screen capture uses MediaProjection. Neither
  supplies a calibrated Quest ray. The existing Android overlay also
  expects WindowManager and an exclusive native engine lease.

## Keep the headset cool

Render tracking at headset cadence. Update glyphs only when text or layout
changes. Give the PC audio and inference work. Never attach a camera,
recognizer, translator or network request to the render loop. Use compact
decoded audio buffers with a short playout cap. Hide inactive label panels,
limit visible cards, and stop unused streams on removal or backgrounding.

| Condition | Response |
| --- | --- |
| Network slow | Keep original captions, expire obsolete voice and suggestions, show a reconnect control. |
| Thermal pressure rises | Suspend optional vision, reduce decorative updates, retain tracking and microphone controls. |
| Sustained severe pressure | End optional work, pause capture as needed, show the reason and require explicit resume. |
| PC unavailable | Keep existing cards usable. Offer another approved connection. Never load a large fallback model automatically. |

Validate against [OVR Metrics Tool counters](https://developers.meta.com/vr/documentation/native/android/ts-ovrstats/)
and the [measurement plan](live-protocol.md#what-to-measure). Report missing
thermal telemetry explicitly. A successful desktop replay says nothing
about tracking stability, headset temperature or comfort.
