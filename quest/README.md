# Hearth Quest

This is a separate ARM64 Android app for Quest 3. It runs the
[English–Arabic example](../docs/handoff/quest-3/session.jsonl) in an immersive
passthrough activity. The five seconds of dialogue are prerecorded **events**.
The APK has no network, microphone or camera permission. It needs no PC service,
provider account or phone installation.

## Try it

1. Open **Hearth Quest** and choose **Play demo**. “Where is the cup?” and
   “On the shelf.” each gain an Arabic translation in place. Pause, resume,
   stop or replay the sample. The voice indicator in this sample is simulated.
2. Move the panel with a grab. The top row lets you recenter it, lock its
   position and adjust the distance, contrast, text size and visible languages.
3. Choose **Label “cup”**, correct either field, then choose **Save & place**.
   For a different phrase, choose **Label** and **Clear**. Enter both languages
   yourself. **Save card** keeps a word without a room position.
4. Move the floating word over a wall or shelf and tap **Pin**. Room access
   is optional. With permission and a mapped surface, Hearth stores the label
   relative to that surface on the headset. Without a match, the position lasts
   for this session. Use **Move** to try again. A word stays at its resting
   place if someone picks up the object.
5. Tap the speaker for an installed offline Arabic voice. The app reports if
   none is available. Use **Review** to hide the answer, try saying it and
   reveal it. **Practise again** and **I knew it** move the card to the back.
   Detaching a word keeps the card. Deleting the card removes its placement.

Up to 256 cards are stored locally outside backup. One spatial label is shown
at a time. A saved placement contains a card ID, room and surface identifiers,
and a relative pose. The app hides an unresolved label. It never saves a room
mesh, raw image or recording. Replay pauses on headset removal or backgrounding.

## Build and check

From the Hearth root with JDK 17, JDK 21 for unit tests and Android SDK 36
available, run the following in PowerShell.

```powershell
.\gradlew.bat -PhearthQuest=true :quest:assembleDebug :quest:testDebugUnitTest :quest:lintDebug :hearth-core:desktopTest :hearth-core:testDebugUnitTest
```

The debug-signed APK is `quest/build/outputs/apk/debug/quest-debug.apk`.
The opt-in flag keeps the Quest module out of phone and desktop builds.
The app uses [Meta Spatial SDK 0.15.0 and MRUK](https://github.com/meta-quest/Meta-Spatial-SDK-Samples/tree/main/MrukSample).
It renders Compose panels and loads the same JSONL file the shared replay tests read.

For PNGs of the actual panel content set `HEARTH_QUEST_PREVIEWS` to an absolute
output directory and rerun `:quest:testDebugUnitTest --rerun` with the flag.
The host UI test uses a stand-in for room tracking. It checks replay, layout
controls, editing, saving, placement commands and hiding both copies of the answer.

## Hardware checks still open

- Verify passthrough, hand and controller grabs, the headset keyboard and text
  size at each distance. Check the panel starts below eye level.
- Test denied room access, an unmapped room and a mapped wall. Reopen the app,
  leave the room and return. A lost surface must never show a misplaced word.
- Check voice availability, immediate stop, headset removal, frame pacing,
  comfort, battery and thermal telemetry. No hardware measurements are available.
- Live speech, paired networking, object recognition and camera crops are outside
  this build. See the [interaction brief](../docs/handoff/quest-3/meta.md).
