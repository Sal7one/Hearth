# Hearth Quest handover · 22 December 2026

> Historical notes for Quest 0.5.0. See [the current Quest guide](../quest/README.md)
> for the published downloads, the development presets and headset testing instructions.

**Next milestone** — Let one consenting partner speak English for five turns while the wearer sees Spanish subtitles near their face. Start Live once. Measure the delay and check that the caption stays with the correct turn. This has **not yet been tested on a headset**.

## Start here

- Work in the standalone `hearth` repository inside the Light Tricks workspace. Read [Hearth's agent notes](../AGENTS.md). The [older Windows handover](HANDOVER-WINDOWS-2026-12-21.md) predates the standalone Quest app. Its PC streaming work is still a proposal.
- [Main at handover](https://github.com/Sal7one/Hearth/commit/de5757c93cf70b76636c5cc4e07a64e0e792befd) includes the Quest branch. [Quest 0.5.0](https://github.com/Sal7one/Hearth/releases/tag/quest-v0.5.0) is a public **prerelease** tagged at `9bd40b6`. Only the main and Quest READMEs changed between the tag and `de5757c`. [Android 0.30.6](https://github.com/Sal7one/Hearth/releases/tag/v0.30.6) remains the stable release.
- Both Quest APKs are debug-signed ARM64 builds for Quest 3 and 3S, about 556 MB each. Both include English Vosk and SMaLL-100. [Quest +](https://github.com/Sal7one/Hearth/releases/download/quest-v0.5.0/hearth-quest-0.5.0-connected-debug.apk) starts offline and offers optional network providers. [Offline](https://github.com/Sal7one/Hearth/releases/download/quest-v0.5.0/hearth-quest-0.5.0-offline-debug.apk) has no internet permission. Each has separate app data. [Checksums](https://github.com/Sal7one/Hearth/releases/download/quest-v0.5.0/SHA256SUMS) · [Model notices](https://github.com/Sal7one/Hearth/releases/download/quest-v0.5.0/MODEL-NOTICES.txt)

## First headset session

The owner controls device access. Wait for explicit authorization before using ADB or installing anything. Never ask for account credentials. Confirm that everyone nearby agrees to microphone and camera use.

1. Follow [USB setup](../quest/README.md#usb-testing-on-windows). Enable Developer Mode, attach one headset with a data cable and accept the debugging prompt inside the headset for this trusted PC.
2. The Windows checkout already has both APKs and `SHA256SUMS` in `build/quest-0.5.0/`. From the Hearth root, run the first command to check the connection. Once authorized to install, the second checks the package hash, installs Quest + over the same edition and launches it. Use `-Edition offline` for the no-internet build. If the helper reports a signature mismatch, preserve the installed data and investigate before uninstalling.

   ```powershell
   .\quest\tools\quest-live.ps1
   .\quest\tools\quest-live.ps1 -Install -Edition connected
   ```

3. Start with networking off. Pick **Listen → Spanish → Hearth · Vosk → SMaLL-100**. Enable **Face follow** and **Head aim**. Aim at the panel centre, then hold **Start live** for two seconds. Grant the desired permissions and repeat Start if prompted. Record cold model preparation separately.
4. Wait for **Listening in English** and **Following one face**. Try “Where did you leave the keys?” and “Do you want coffee or tea?” Continue for five distinct turns without touching the controls. English drafts should update as speech arrives. Spanish follows a pause or bounded speech window.
5. Turn away and back. Try the camera off and then two people in view. The main panel should remain readable. An old line or late translation must never move onto another face. Look down and hold **Stop live** for two seconds. Test pausing and removing the headset separately. The mic should stay off until a new explicit start.

For each turn, note the headset model and OS, edition, speech end to visible Spanish in milliseconds, missed or duplicate text, placement errors and tracking status. Mark unmeasured values as unknown. Record only non-identifying observations. Report the first reproducible failure, then follow the [full headset checklist](../quest/README.md#checks-on-a-connected-headset) for room scanning, saved pins, panel sizes, heat and input.

**What the user should expect.** Live uses the position of one stable visible face. It cannot establish who spoke. Multiple faces, lost tracking or camera denial should leave captions on the main panel. Manual seats and approximate mouth-motion estimates are separate modes. Body tracking, acoustic direction finding, automatic object recognition and a paired PC inference stream remain outside this release.

## Where to debug

| Symptom | Start with |
| --- | --- |
| Mic, start/stop or headset lifecycle | [Quest activity](../quest/src/main/java/com/sal7one/hearth/quest/HearthQuestActivity.kt), [hands-free controls](../quest/src/main/java/com/sal7one/hearth/quest/HandsFree.kt), [Vosk capture](../quest/src/main/java/com/sal7one/hearth/quest/HearthMic.kt) |
| English appears but Spanish drops or arrives late | [KMP conversation](../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/live/LiveConversation.kt) and [local translation](../quest/src/main/java/com/sal7one/hearth/quest/LiveModel.kt). The four-second deadline includes queue time. |
| Good desk captions, missing or misplaced face caption | [Camera](../quest/src/main/java/com/sal7one/hearth/quest/QuestFaceCamera.kt), [geometry](../quest/src/main/java/com/sal7one/hearth/quest/FaceGeometry.kt) and [overlay](../quest/src/main/java/com/sal7one/hearth/quest/FaceOverlay.kt). Check permission, calibration, head motion and the fixed 1.65 m reading plane. |
| Room label lost after restart | [Scanner](../quest/src/main/java/com/sal7one/hearth/quest/RoomScanner.kt) and [pins](../quest/src/main/java/com/sal7one/hearth/quest/RoomPins.kt). A pin follows a room surface, even if someone moves the object. |

Spanish is the default. Mandarin, Russian and Arabic are also available. After Live, try [Daily hunt, Pip and review](../quest/README.md#try-a-session). The [Anki add-on](../quest/plugins/anki/README.md) imports snapshots with stable IDs. Scheduling stays separate.

[Provider coverage](engine-coverage.md) separates speech, translation and reading voice. Quest + offers OpenAI and OpenRouter audio clips or ElevenLabs Scribe streaming. Keep the local translator selected when testing speech alone. Get explicit approval before any paid call or sharing audio or text. No paid routes were exercised. The [KMP registry](../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/EngineRegistry.kt) and [native probe guide](../common-jni/README.md) are the extension points. Windows eight-speaker diarization still needs its backend. See the [PC workstream](handoff/quest-3/network-audit.md).

## Evidence and remaining failures

- Both APK signatures were verified. Local SHA-256 hashes match the public release. All 18 bundled model files passed integrity checks. The saved Quest test reports show **63 connected and 46 offline tests passed**, zero skipped. Lint reported 13 warnings and three hints per edition, no errors. [Build and verification instructions](../quest/README.md#build-and-verify) include the model preparation step and required Gradle flags.
- [Native ABI emulator smoke](https://github.com/Sal7one/Hearth/actions/runs/50744601336) passed at the tag. It does not test Quest camera placement or measure latency. No headset, power, thermal or recognition accuracy results exist yet.
- [Android on main](https://github.com/Sal7one/Hearth/actions/runs/50755183350) failed `TvOpenAiSetupTest.kt:61` and `TvSetupStatusTest.kt:36`. Both tests corrupt the legacy `openai_api_key_v1` field. Check the test fixtures against the endpoint-specific field in [ApiKeyStore](../app/src/main/java/com/sal7one/transiber/byok/ApiKeyStore.kt). Preserve per-provider key isolation. Users with an old unassigned speech key may need to re-enter it once.
- [Android at the tag](https://github.com/Sal7one/Hearth/actions/runs/50744601234) failed `BenchmarkVoiceProbeTest`. The separate local Windows FOSS QA run recorded seven recurring failures involving file links and a benchmark pack.
- [Desktop at the tag](https://github.com/Sal7one/Hearth/actions/runs/50744601171) passed on Windows. Both macOS jobs exceeded the socket address length limit at `DesktopServiceHostTest.kt:272`. Reproduce with a shorter temporary directory for the probe and preserve the long-path rejection case.
- [Native host at the tag](https://github.com/Sal7one/Hearth/actions/runs/50744601139) received HTTP 429 instead of 200 on the [voice server recovery request](../scripts/voice/test_voice_server.py#L70). The [handler](../scripts/voice/hearth_voice_server.py#L264-L271) releases its lock after sending the response. Check whether the immediate retry races that release.

## Demo materials on the Windows checkout

Open [the architecture map](hearth-architecture.html) locally. The [3D café simulator](../quest/showcase/README.md) is built at `quest/showcase/dist/index.html`. The 45 native Compose previews in `build/quest-0.5.0/previews/` use sample data. The local `build/Hearth-social.zip` includes 12 images, nine draft posts and alt text. Keep concept art, simulator scenes and UI previews labelled. No headset footage was captured and no posts were published.
