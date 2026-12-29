# Hearth Quest

A standalone ARM64 learning app for Quest 3 and 3S. Spanish is the default.
The globe switches to Mandarin Chinese with simplified text and pinyin,
Russian or Arabic. English is the prompt language. The headset remembers
your choice.

[Live presets](#live-presets) · [Native setup previews](../docs/screenshots/README.md#hearth-quest) · [Build both editions](#build-and-verify)

## Download for Quest 3 and 3S

The [0.7.0 prerelease](https://github.com/Sal7one/Hearth/releases/tag/quest-v0.7.0) includes
two debug-signed APKs for sideloading. Both bundle Vosk and SMaLL-100,
start offline and await headset testing.

| Edition | Download |
| --- | --- |
| **Hearth Quest +** · local and optional cloud services | [Quest + APK](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/hearth-quest-0.7.0-connected-debug.apk) |
| **Hearth Quest Offline** · no internet permission | [Offline APK](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/hearth-quest-0.7.0-offline-debug.apk) |

[USB setup and installation](#usb-testing-on-windows) · [SHA-256 checksums](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/SHA256SUMS) · [Model notices](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/MODEL-NOTICES.txt)

The [interactive café simulator](showcase/README.md) runs in a browser.
Its 3D café, family, scan sweep, day and night lighting and narrated tour
are simulations. **Quest UI** in the simulator shows the actual Compose
components rendered with sample data on the development machine.

## The dream

![A floating island at dusk: Pip the fox beside a hearth fire, word lanterns, a moon and a sky whale](dream/preview.jpg)

*Rendered in the desktop preview. Not a headset capture.*

Hearth opens into a floating island at dusk that grows out of your own
floor: a hearth fire, a blossom tree, a cottage, islands over a sea of
clouds and a whale that swims past every four minutes.

- **Every word you learn becomes a lantern.** Answer correctly in **Game** or
  mark a card as known and a new one rises from the fire. Point at a lantern
  and select it to see the word and hear it. Each language keeps its own sky
  of up to 40 lanterns on the headset. A network voice never plays by itself.
- **Pip sits beside you** and listens, thinks, talks and cheers along with
  the tutor. In your own room he visits on the **Tutor** page.
- **Your room comes back when you need it.** The dream melts away on the
  **Listen** page and while scanning, seating people or using a marked item,
  and at severe heat. It returns afterwards.
- The moon button in the footer switches between the dream and your room.
  **Settings → Surroundings** also turns the music and sounds off. All of it
  goes silent while a microphone is open.
- If the scenery cannot load, the panel says so and you stay in your room.

Stand up and move with care: you cannot see furniture inside the dream.
Horizon OS still shows your boundary.

Models, light and sound are made by the scripts in [`dream`](dream). Nothing
is downloaded, and nothing is sampled from other works. To rebuild with
Blender 5.2, run these from the repository root:

```powershell
blender -b --factory-startup --python quest/dream/build_world.py
blender -b --factory-startup --python quest/dream/build_things.py
blender -b --factory-startup --python quest/dream/build_pip.py
python quest/dream/sound.py
```

`quest/dream/preview` renders the same models with the same shader code in a
desktop browser. It is a preview and not a headset capture. Its room is a
stand-in. Comfort, frame rate and heat still need headset testing.

## Live presets

Open **Listen → Presets** or **Settings → Live setup**.

![Live setup in the native Quest app with Spanish selected](../docs/screenshots/quest/preset-headset.png)

*Native Compose preview from host tests. Headset timing and tracking still need testing.*

For a conversation with one English speaker, try **On headset → Español → Face follow**
and leave **Bilingual** on. Turn on **Head aim** for hands-free start and stop.
Choose **Apply preset**, review the route and press **Start live** once everyone agrees.
Only Start live requests sensors. Choose **Panel only** to leave the camera off.
The camera can follow one visible face but cannot decide who is talking.

All presets translate final English lines with the bundled SMaLL-100 model. You can
change the language to Chinese, Russian or Arabic or choose a different translator
in Listen. The headset loads the selected local recognizer and SMaLL-100 in parallel and waits for both
before capturing local speech. No PC is required.

| Preset | Speech model | What you need |
| --- | --- | --- |
| On headset | Vosk Small US English 0.15 | Nothing else. Both models are bundled in Live builds. |
| On headset → Choose speech | Parakeet 110M, Parakeet Unified English or Cohere Nano Q8 | One [verified GGUF file](../docs/models/gguf-speech.md#verified-files). Choose Cohere Nano (528 MB) for captions after each phrase. |
| On headset → Choose speech → Nemotron 3.5 | [NVIDIA Nemotron 3.5 ASR 0.6B Q8](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b/resolve/1c8deaecc64b91f034d73e08dd8b64625eb3395d/nemotron-3.5-asr-streaming-0.6b.q8_0.gguf) | One GGUF file (742 MB) for English drafts as you speak. No API key. |
| Live stream · Quest + | [Scribe v3 Live](https://elevenlabs.io/docs/api-reference/speech-to-text/v-1-speech-to-text-realtime) | An [ElevenLabs key](https://elevenlabs.io/docs/overview/administration/workspaces/api-keys) with speech-to-text access. Streams microphone audio including silence. |
| Short clips · Quest + | [GPT Transcribe](https://developers.openai.com/api/docs/guides/speech-to-text) | An [OpenAI API key](https://platform.openai.com/api-keys). Sends short audio segments. |
| OpenRouter · Quest + | [Nemotron 3.5 ASR 0.6B](https://openrouter.ai/nvidia/nemotron-3.5-asr-streaming-multilingual-0.6b-20260813) | An [OpenRouter key](https://openrouter.ai/settings/keys). Hearth sends clips through OpenRouter to its provider. |
| Meta speech | Horizon OS speech recognizer | A supported headset with on-device English recognition. |

For local English speech, open **Listen → Presets → On headset → Choose speech**.
Choose **Download** in Quest + or **Import GGUF** in either edition, then
**Use model → Apply preset → Start live**. Parakeet and Cohere show a line
after a pause or at the end of a speech window. Vosk and Nemotron can show
English drafts first. Translation starts when a line is final. Changing
speech models keeps the subtitle language separate.

On supported ARM64 CPUs with enough free memory, Hearth automatically tries
I8MM for the verified Q8 versions of Cohere Nano and Nemotron 3.5. Look for
**I8MM Q8** when the microphone starts. If that path is unavailable, Hearth
tries the dot product build on compatible CPUs and keeps the baseline CPU
build as a fallback. This happens locally in both editions.

For a headset without a file picker, open the app once, then copy your chosen
GGUF over USB. Keep the original filename. Run the command for your model.
For Quest + use `com.sal7one.hearth.quest.connected` in the destination path.

```powershell
adb push nemotron-3.5-asr-streaming-0.6b.q8_0.gguf /sdcard/Android/data/com.sal7one.hearth.quest/files/
adb push cohere-transcribe-2.0-nano-Q8_0.gguf /sdcard/Android/data/com.sal7one.hearth.quest/files/
```

Choose the matching model and **Import GGUF**. Hearth verifies the size
and SHA-256 before activating the local copy. Allow space for both copies
during import. Once installed, you can remove the file you copied over USB.
No provider key is required.
The [phone and PC comparison](../docs/benchmarks/2026-12-28-hex/) covers
Parakeet and Cohere. Headset performance still needs a Quest run.

Enter a key only in the matching provider’s masked field. Use a dedicated key
with a low spending limit where available. Setup checks the format locally.
The first request tests access and may cost money. Switching providers clears
an unfinished key. Removing the headset clears configured connections.
Stopping Live turns network speech and translation off for the next session.
The camera stays local.

For **Pip**, use **Settings → Plugins → Configure → Free chat** in Quest +.
The OpenAI and OpenRouter buttons fill in the chat endpoint and the appropriate
[GPT-6 Luna](https://developers.openai.com/api/docs/models/gpt-6-luna) model ID.
Enter the tutor key separately. You can edit the model or choose **Your PC / custom**
and enter an accessible HTTPS chat completions endpoint and its model ID.
This requires an existing service. Automatic discovery and paired PC speech
streaming are still future work. The built-in lessons work without a key.

## Live English to Spanish

1. [Download](#download-for-quest-3-and-3s) and [install](#usb-testing-on-windows)
   either edition. **Hearth Quest +** also includes the cloud speech providers.
2. With your partner's agreement, open **Listen**, select **Spanish**,
   **Hearth · Vosk**, **SMaLL-100** and **Face follow**. For hands-free
   use, enable **Head aim** once. Aim the dot at the middle of the panel,
   then hold it on **Start live** for two seconds. Moving off the button
   cancels the hold. A tap also works. Approve the microphone and headset
   camera prompts on first use, then select **Start live** again.
   The models unpack and verify locally on first use.
3. Face one person in good light. Wait for **Listening in English** and
   **Following one face** before speaking. English drafts appear as speech comes
   in. Spanish appears after pauses or a bounded speech window. Continue
   speaking without tapping per sentence. Try “Where did you leave the
   keys?” and “Do you want coffee or tea?” The Settings panel lets you
   choose Spanish alone or both languages before you start.
4. The desk moves lower during Live. Look down and aim at **Stop live**
   for two seconds or tap it. This restores the desk, cancels work and
   clears the conversation. Pausing
   the app, removing the headset or severe heat also stops Live. Restart
   explicitly. The browser simulator has no role in this path.

Head aim uses headset direction and works with the camera off. It saves
your preference and opens Listen first on a fresh launch. Face follow and
the choice of subtitle lines are saved too. Starting the app never turns
on the microphone. If a hold is interrupted by lost tracking or a system
prompt, point at the middle of the panel before trying again. Network
services still require explicit selection for each session.

The camera places a caption near one stable visible face. It cannot verify
who spoke. The microphone also hears the wearer, bystanders and TV audio.
If the camera is off, unavailable, loses the face or sees multiple faces,
read the main panel. When a face is reacquired, previous lines and their
late translations stay on the main panel. Only new turns appear by the face.
Live and manually assigned seats are separate modes.
No face recognition, speaker isolation or body tracking is implied.

### Speech and translation choices

| Speech in Listen | What happens |
| --- | --- |
| Hearth · Vosk | Continuous 16 kHz audio through Hearth's Android recorder and local English model. Uses neither a PC nor the OS speech service. |
| On headset · optional models | Install Parakeet, Cohere Nano Q8 or Nemotron 3.5 Q8 under **Presets → On headset → Choose speech** for local English speech. |
| Meta | Optional [English on-device recognition](https://developers.meta.com/vr/documentation/android-apps/speech-recognition/) on supported Horizon OS v210+ headsets. Automatically rearms between requests, so gaps are possible. |
| OpenAI | In Quest +, select [OpenAI transcription](https://developers.openai.com/api/docs/guides/speech-to-text) and enter an OpenAI API key. Uses `gpt-transcribe`. |
| OpenRouter | In Quest +, enter the separate [OpenRouter transcription](https://openrouter.ai/blog/tutorials/transcription-on-openrouter/) key. Choose Whisper Turbo, Whisper 1 or type another supported speech model ID. |
| ElevenLabs | In Quest +, choose [Scribe v3 Live or v2 Realtime](https://elevenlabs.io/docs/api-reference/speech-to-text/v-1-speech-to-text-realtime) and enter an ElevenLabs key. Streams continuous audio to ElevenLabs. |

Before starting cloud recognition, ask everyone in earshot. Your provider
may charge for audio and retain it. The camera stays local.

**ElevenLabs** uses the phone app’s streaming client. Once connected it
sends all microphone audio, including nearby speech and silence, as 16 kHz
mono PCM. Scribe v3 Live detects when a turn ends. V2 uses pauses in speech.
Drafts update the English line and each completed line goes to the chosen
translator. A dropped connection or full queue stops Live. Start a fresh
session to reconnect.

**OpenAI and OpenRouter** use a local speech activity estimate and send short WAV
clips, up to six seconds each, to the selected provider. Background sound
can trigger uploads. One request may
run and one wait. A network error or sustained backlog stops the session
without silently retrying, changing providers or uploading a final tail.

Select the same provider again to disconnect. Speech keys stay in memory
and clear when the headset comes off. Choose network speech explicitly for
each session.

Translation is independent. Use the included SMaLL-100 model even with
cloud speech. In Quest +, choose **Text service** and configure LibreTranslate,
Google Cloud Translation, Azure Translator or DeepL. Return to Listen and
select the enabled service to send each completed English line for translation.
Reconnecting leaves Live sharing off until you select the service again.
Hearth's [KMP conversation](../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/live/LiveConversation.kt)
keeps drafts separate from confirmed text, bounds recent history, and
applies a four-second translation deadline including queue time. Late text
cannot overwrite another turn. Translations can be wrong.

### Pronunciation and Pip

In Quest +, open **Settings → Plugins → Reading voice**. Choose OpenAI,
OpenRouter (Gemini voices) or ElevenLabs. Select a model and voice, enter a
synthesis key and enable it. ElevenLabs also accepts a voice ID from your account.
Changing voices within one provider reuses its session. Speech recognition
has a separate key. [OpenAI retires these REST models on January 6, 2027](https://developers.openai.com/api/docs/deprecations).

**Read aloud** and **Hear Pip** send the phrase to the chosen provider.
**Auto voice** sends each new tutor reply while enabled. Charges may apply.
Audio plays from memory. **Silence** cancels playback and pending audio
requests. Live subtitles stay silent. Select **Use local voice** to return
to an installed voice or remove the headset to clear session credentials.
See [platform coverage and extension points](../docs/engine-coverage.md).

### USB testing on Windows

Follow [Meta's device setup](https://developers.meta.com/vr/documentation/native/android/mobile-device-setup/?device=QUEST)
for the developer organization, account verification and USB driver. In the
Meta Horizon phone app select the headset, **Headset settings → Developer
Mode**. Enable it, connect a data-capable USB cable and accept **Allow USB
debugging** in the headset only for a trusted computer. File transfer alone
does not authorize ADB. No API key, account password or network ADB port
is needed for USB testing.

If you downloaded an APK, connect only your Quest and open a terminal in
the download folder. With Android Platform Tools on your PATH, run
`adb devices -l` and check that the headset is listed as `device`.
Run the command for your edition, then open Hearth Quest from **Unknown Sources**.

| Edition | Install command |
| --- | --- |
| Quest + | `adb install -r hearth-quest-0.7.0-connected-debug.apk` |
| Offline | `adb install -r hearth-quest-0.7.0-offline-debug.apk` |

To keep your progress when updating from 0.6.0, use the same edition
and leave the old app installed. If Android reports a signing mismatch,
check that both builds came from the same source before trying again.

If you have the source checkout, you can also use the Windows helper.
From the Hearth root, the first command checks ADB and the authorized
device. The second installs the local, checksum-verified Quest + package
and starts the app. It requires a single connected Quest 3 or 3S, preserves
app data, and leaves camera and microphone consent to the wearer.

```powershell
.\quest\tools\quest-live.ps1
.\quest\tools\quest-live.ps1 -Install -Edition connected
```

The helper expects the prepared APK and SHA256SUMS in `build/quest-0.7.0`.
For a prepared development build, put the two `hearth-quest-0.7.0-dev-<edition>-debug.apk`
files and their `SHA256SUMS` in `build/quest-0.7.0-dev` and pass `-Development`
alongside `-Install`. The helper checks the selected file before installing it.
For a fresh Gradle checkout, use `adb devices -l` and install the build
output with `adb -s SERIAL install -r PATH_TO_APK` instead. Disconnect the
cable after setup. Local translation and speech run on the headset.

## Map a room and place subtitles

1. Open **Room → Room scan**. Choose **Load room** for an existing space
   or **Scan room** to open Quest Space Setup. Allow scene access. The
   top-down view uses the saved floor, walls and available furniture from
   MRUK and shows your position. Space Setup can change the surfaces used
   by saved word pins. Starting a new scan clears the temporary speakers.
2. With everyone’s agreement, open **Room → People**. Enter up to three
   nicknames. Choose **Place** and drag each tag just below the person’s
   face. Choose **Move** if someone changes seats. Names and tag positions
   last for this session and clear on headset removal.
3. Leave the camera off. Choose **Select → Caption a phrase** and type
   or speak one phrase. Change the highlighted name to correct placement.
   Choose **Unassigned** to keep the subtitle on the main panel.
4. To try automatic placement, enable **Face follow** and choose
   **Estimate**. Speak one phrase at a time. The app looks for changing
   mouth contrast near one seat during the recognizer’s speech interval.
   Head turns, movement, lighting and talking over each other can confuse
   it. Unclear results stay on the main panel. Picking a name overrides
   the estimate. Typed text has no speech interval.
5. Under **Settings → Panel sizes**, adjust the main panel, room label and
   face subtitle independently to 80%, 100% or 125%. Name tags follow the
   face size. These choices persist on this headset.

## Try a session

1. **Game** starts a five-word Daily hunt. Find the item, say its name,
   then choose a translation. The answer shows a sentence and its meaning.
   Finish once per local day to build your streak. Switch languages for
   another daily set or choose **Play again** for unlimited extra practice.
   Each language resumes its daily set. Missed words, saved cards and pins
   influence future rounds.
2. **Mark in room** makes the current prompt movable. Drag it over a wall
   or shelf, then tap **Pin**. The translation stays hidden until you answer.
   With scene permission and a matching surface, the label reappears when
   that word returns. Use **Label → Pinned → Find** to revisit it. **Move**
   changes its position and **Detach** forgets the pin.
3. **Label** has 30 room words across five areas in each language. Choose
   **New word or area** to mark a place like “reading corner”. Save an example
   and optional Mandarin reading. **Review** lets you recall and grade saved
   words. The speaker button uses an installed local voice unless you
   explicitly enable a cloud reading voice in Quest +.
4. **Tutor** opens Pip’s café. Order a drink or plan a day trip. Choose a
   reply, type it, or use **Speak** and check the draft before **Send**.
   The lessons accept unaccented input and pinyin. Tap the speaker on an
   answer to practise it, **Hear Pip** for the prompt or **Auto voice** for
   replies. You can finish both lessons without speech services.
5. **Listen → My phrase** accepts one short English utterance or typed
   phrase. Try “cup” or “Where is my cup?”. Exact matches in saved words,
   starter words and their English examples get local translations. You
   can turn a phrase into an editable card. **Play demo** replays the
   [five-second event trace](../docs/handoff/quest-3/session.jsonl) with
   paired lines in each language. These are sample events.
6. With no seats placed and a consenting practice partner, enable **Face follow**
   during the demo or in **My phrase**. When exactly one stable frontal face
   is detected, a second caption appears below or beside it. The main
   panel stays readable if tracking is uncertain. The controls include
   recentering, panel lock, distance, size, contrast and visible languages.

The room model anchors words to surfaces. They stay put if someone moves
the object. Multiple placements can be saved, with one visible word at a
time. A failed pin is temporary. Previously saved locations survive a failed
move. An unresolved surface hides its label until it can be located.

## Editions and plugins

**Hearth Quest** has no Internet permission. **Hearth Quest +** uses a separate
app ID and private storage. Both start offline. No desktop server, provider
account or paid model is required for the built-in activities. The two
editions do not share decks or progress.

- **Anki** works in both editions. The [editable desktop add-on](plugins/anki/README.md)
  exports a deck to a local JSON file. **Settings → Plugins → Import file**
  shows its language, count and removals before you confirm. One snapshot
  controls imported text for one language. Stable IDs keep progress and
  pins across edits. Re-export after changing the deck. Scheduling and
  ratings remain independent. The [Anki source](https://github.com/ankitects/anki)
  can use the same snapshot contract in a custom build.
- **Hearth Quest + → Plugins → Configure** enables each service separately.
  Free chat accepts a full HTTPS chat completions URL ending in
  `/chat/completions`, a model ID and an optional key. Use a model able to
  return the requested JSON. **Tutor → Free chat → Send** shares the new
  message and up to ten recent chat messages with that endpoint.
- **Text service** accepts an HTTPS API root and its own key. Azure also
  accepts a region. A private LibreTranslate server can omit its key.
  **Translate** in the label editor or on an unmatched phrase sends the
  English text to that service. It uses the
  [same protocol code as the phone](../android-shared/src/main/kotlin/com/sal7one/transiber/translation/CloudTranslationProtocol.kt).
  Services can be self-hosted. They may charge for use or retain submitted
  text. Keys stay in session memory. No redirects are followed and no
  discovery or validation calls run on enable.

### Privacy and limits

- Camera capture is optional. Live defaults to **Face follow** on the first run.
  Starting Live requests access if needed. The app samples anonymous face
  positions about six times per second in Live, in replay or for up to 20 seconds per
  phrase. The single-face overlay uses a fixed 1.65 m reading plane. The
  detector can miss people. Frames are processed locally and discarded.
  No face templates, identity recognition, depth estimation or body tracking
  are used. The seat estimate uses visual motion during speech. It cannot
  determine the direction of sound from the microphone.
- **Speak** requests microphone access only if on-device recognition is
  available. Each tap captures one utterance. Availability of offline
  recognition and voices depends on the installed headset services.
  Only the selected cloud speech service can receive audio. Chat and text
  services receive no audio, images, pins or room map.
  Headset removal or pause interrupts capture, replay and pronunciation.
  A severe thermal signal disables face follow.
- Private, backup-excluded storage holds up to 256 custom cards and 1,000
  imported notes per language, daily progress, and surface-relative pins
  keyed by card, room and surface IDs. The app reads v1 Arabic cards and
  the previous single-pin format. Exported JSON is plain text.
- Automatic object identification and paired PC streaming remain future work.

## Build and verify

From the Hearth root, use JDK 17, JDK 21 for host tests, Android SDK 36,
NDK 27.0.12077973, CMake 3.22.1 and Python 3.11+. The model preparation
script fetches and checks the existing Hearth catalogue pins for
[Vosk US English 0.15](https://alphacephei.com/vosk/models) and
[SMaLL-100 INT8](https://huggingface.co/solavr/small100-ctranslate2-int8).
Keep these build inputs and APKs outside Git. Omitting the preparation
step and the model flag produces a smaller build without the local models.
The opt-in flag keeps this app separate from the phone and desktop builds.

```powershell
python -B quest/tools/prepare_live_model.py
.\gradlew.bat -PhearthQuest=true -PhearthAbis=arm64-v8a -PquestLiveModels=true :quest:testOfflineDebugUnitTest :quest:testConnectedDebugUnitTest :quest:assembleDebug :quest:lintOfflineDebug :quest:lintConnectedDebug :hearth-core:desktopTest :hearth-core:testDebugUnitTest
python -B quest/plugins/anki/test_export.py -v
python -B quest/plugins/anki/package.py
```

APKs are under `quest/build/outputs/apk/{offline,connected}/debug/`.
To exercise the actual model importer during host tests, set
`HEARTH_NEMOTRON_GGUF` to the NVIDIA file and `HEARTH_GGUF_SPEECH_MODELS`
to a directory containing the three Parakeet and Cohere files named above.
Use absolute paths. These optional tests check installation, integrity and
removal. They do not run inference.

Set `HEARTH_QUEST_PREVIEWS` to an absolute directory and rerun the host UI
tests with `--rerun` on the test task to capture actual Compose panels.
The tests use fake room controls and HTTP responses. The app uses
[Meta Spatial SDK 0.15.0 and MRUK](https://github.com/meta-quest/Meta-Spatial-SDK-Samples/tree/main/MrukSample).
Hearth source and the add-on are covered by the [repository license](../LICENSE).
Third-party SDKs and the headset runtime have their own terms.

To change the built-in decks, edit `RoomWords.kt`. Add conversations in
`TutorPractice.kt` or replace the `TutorConversation` and `LabelTranslator`
adapters in the connected flavor. The offline flavor supplies neither
network adapter. The file importer is independent of both.

## Checks on a connected headset

- Enter the dream and look all the way round. Check that text on the main
  panel stays readable, that Pip faces you, and that the frame rate holds
  while a lantern rises. Open **Listen** and confirm your room returns and
  the music stops. Pause, remove the headset, recenter and come back.
- Turn on **Head aim**, then restart the app. Verify the mic stays off on
  launch. Check aiming at all three desk sizes, looking away mid-hold,
  moving the panel, an interrupted permission prompt and headset removal.
  Confirm a full hold starts once and a second hold on Stop ends capture.
- Speak one line, look away until tracking is lost, then face another
  person. Check that the old line stays on the desk and a new sentence
  appears beside the newly tracked face.
- Verify first-run model installation, five successive English turns and
  Spanish placement with the network off. Check silence, interruptions,
  standby, removal, permission loss and severe heat. Time speech end to
  visible caption. Test cloud routes only with permission to submit audio.
- Repeat with **Cohere Nano** and **Nemotron 3.5**. Record the CPU path
  shown at startup, verify English drafts with Nemotron and check that
  only final lines produce translations. Stop and switch back to Vosk.
- Load an existing space, cancel a rescan, deny scene permission and
  complete a fresh scan. Compare the floor outline and heading with the
  real room. Check a doorway crossing and return to a saved surface.
- Try manual seats with the camera disabled. With consent, try two speakers,
  overlapping speech, silence, movement and manual corrections. Check
  accuracy and latency against known turns. Confirm that removing the
  headset clears the tags. Check all three sizes against faces and hands.
- Verify panel scale and hand/controller grabs, the keyboard, local file
  picker and separate permission denials. Test a real exported deck twice
  after an edit. Confirm retained progress and correct removal counts.
- Pin two different words and restart. Check the correct location during
  recall, hiding when leaving the room and recovery on returning.
- Test one face, multiple people, no face, head turns, camera revocation
  and low light. Check framing below the eyes, the panel fallback, and
  whether the device exposes usable calibration and a working detector.
- Check microphone and voice availability in every language, stop and
  headset removal. Measure battery, heat and frame pacing before extending
  session length. No hardware measurements are available yet.
