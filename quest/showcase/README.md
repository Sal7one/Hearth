# Hearth Quest café

Open the generated `dist/index.html` in a WebGL 2 browser. **Play tour** runs
a 17-second sequence with a room scan, speaking guests and a Mandarin
conversation. Escape returns to your previous selection. Try headphones
for the left, centre and right voices when the soundtrack is included.

## Explore

- Drag to orbit, pinch or scroll to zoom, then select an object. Change
  languages to see Spanish, Mandarin, Russian or Arabic. A local voice in
  the selected language is required for the speaker button.
- Pick **Daily hunt** for five questions or **Talk to Pip** for a café
  conversation. The simulator uses scripted answers and sample vocabulary.
  Progress, free chat and Anki import belong to the [headset app](../README.md).
- The moon changes the lighting. Display settings change the panel size
  and let you compare Bubble, Capsule and Tile overlays. Press H for a
  clean view and Escape to restore the controls.
- **Scan room** sweeps the generated café. **People** stages a conversation.
  Tap a guest to hold the turn and **Names** to change the labels.
  **Quest UI** shows the headset's Compose components with synthetic inputs.
  Only the headset uses Space Setup and MRUK to read a physical room.

## Try local media

In **People**, choose **Open video** or, with everyone's agreement, **Camera**.
Live capture requires a secure browser context and explicit permission.
Choose camera only to leave the microphone off. Tap up to three mouth
positions. The marks stay fixed in the picture. Clear and position them
again if anyone moves. Tap a tag to assign a speaker or tap it again to
allow estimates.

Type one subtitle and press Enter. For a file you can also import UTF-8
SRT or WebVTT with up to 5,000 cues in 1 MB. The latest starting cue wins
during overlaps. Submitting a typed line replaces the track. This viewer
does not transcribe or translate local media. Stop or switch away to
release capture and clear the local markers. No audio or video is uploaded.

When an audio track is available, speech-band activity and relative motion
near the marks can suggest a speaker. Ambiguous captions stay centred.
Head movement, a moving camera, noise or overlapping speech can mislead the
estimate. The simulator uses neither identity recognition nor acoustic
direction finding. [SonicCam-64](https://github.com/jlcjak/sonic_camera)
is a separate hardware reference. No array input or repository code is used.

## Rebuild

Use Node 24 and npm. The browser build works without the optional gallery
or audio. To include the 16 headset panels, run this from the Hearth root
with the [Quest build prerequisites](../README.md#build-and-verify).

```powershell
$env:HEARTH_QUEST_PREVIEWS = Join-Path $PWD 'build/quest-0.3/previews'
.\gradlew.bat -PhearthQuest=true :quest:testOfflineDebugUnitTest --rerun
```

From `quest/showcase`, build and test the single-file site. The browser
test uses installed Chrome or `CHROME_PATH` in offline mode and stubs
media permission requests.

```powershell
npm ci
# Optional stereo mix on Windows
powershell.exe -NoProfile -File .\soundtrack.ps1 -MixOnly
npm run build
node --test local.test.mjs
npm test
```

The soundtrack uses Windows PowerShell, System.Speech with Microsoft Zira
Desktop and David Desktop, and original synthesized effects. Capture and
mixing use an external encoder on the developer machine. Set `FFMPEG_PATH`
or install `imageio-ffmpeg` in the active Python environment. Neither app
ships an encoder. Render both cuts before combining the mix.

```powershell
node capture.mjs
node capture.mjs --portrait
powershell.exe -NoProfile -File .\soundtrack.ps1
$env:HEARTH_TEST_CLIP = '../../build/quest-0.3/Hearth-Quest-Spatial.mp4'
npm test
```

The final videos are `Hearth-Quest-Spatial.mp4` at 1600 × 900 and
`Hearth-Quest-Short.mp4` at 1080 × 1920 under `build/quest-0.3` in the
Hearth root. Both are 24 fps with stereo AAC. The intermediate videos are
silent. Use `--posters-only` for stills or `--renderer swiftshader` for
software rendering. The optional clip test exercises manual placement,
typed subtitles, timed cues and teardown without a camera or microphone.

The café, characters, shaders and animation are generated from the source
in `src/`. The build embeds the license texts for Three.js, Lucide, DM Sans
and Fredoka in the HTML. Hearth code uses the [repository license](../../LICENSE).
