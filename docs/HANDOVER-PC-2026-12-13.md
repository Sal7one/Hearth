# Handover: Windows PC to the Mac (13 December 2026)

From now on the Mac is the main machine for Hearth. This file lists what was on the Windows PC,
what was pushed, how each target is built, and what is open. It is public, so it holds no
machine paths, addresses, keys or personal details. Those, and the owner's private repositories,
are in the private handover in LocalHut (`docs/HANDOVER-PC-2026-12-13.md` there).

## 1. What was pushed from the PC

| Repository | Branch | Commit | What it is |
|---|---|---|---|
| Sal7one/Hearth (public) | `main` | b97b688, then this docs commit | The live line. Nothing was unpushed on the PC. |
| Sal7one/Hearth (public) | `wip/pc-2026-12-13-fork-study` | c238a03 | `docs/fork-study-2026-12.md`, untracked on the PC. A read-only study of two public forks, plus six bugs it verified in our code (section 6). Merge it into `main` if the owner wants it there. |

Not pushed, on purpose:
- **Tags.** The PC had no tag that GitHub doesn't already have (61 local, 61 remote).
- **Stashes and other branches.** The PC had none.
- **A second clone** of this repository on the PC was clean and 159 commits behind `main`.
- **Never in Git:**
  - `local.properties`;
  - keystores;
  - models;
  - build outputs, including `desktop-media/native-libs/`, `desktop-runtime/native-libs/` and everything under `build/`;
  - one machine-notes file that `.git/info/exclude` keeps out (PC paths only, of no use on the Mac).

## 2. The live line and release state

- **`main` is the live line.** `app/build.gradle.kts`: versionName `0.30.5`, versionCode 122. Desktop default `1.0.8`.
- **`v0.30.4` is the Latest release:** Android 0.30.4 plus Desktop 1.0.7 (macOS arm64 DMG), with
  `SHA256SUMS`, `DESKTOP-BUILD-PROVENANCE.json` and the validation files.
- **`desktop-v1.0.8` is a pre-release:** the first Windows build, `hearth-1.0.8-windows-x64.msi` at
  bc6823b. It is published with `--latest=false`, so v0.30.4 stays Latest. The MSI is **not code-signed**.
- **`v0.30.5-rc.1`, `-rc.2` and `-rc.3` are draft releases:** Android QA builds of the screen-translation redesign.
  RC3 (29 November) is the newest. Each still waits for the owner's device test before 0.30.5 is released.
- **`v0.30.2` and `v0.30.3` are older drafts, superseded by v0.30.4.** Whether to delete them is the owner's call.
- **Every commit ends with `[skip ci]`.** CI has not run since 2026-10-22; see section 6.

## 3. Building each target

**Toolchain:**
- JDK 17 compiles everything (`jvmToolchain(17)`). JDK 21 packages the desktop installers.
- Gradle 8.13 (wrapper), AGP 8.12.0, Kotlin 2.2.0, Compose Multiplatform 1.9.0.
- Android: compileSdk and targetSdk 36, minSdk 28.
- SDK packages: `platforms;android-36`, `build-tools;36.0.0`, `ndk;27.0.12077973` (`common-jni`, `hearth-tts`), `cmake;3.22.1`.
- Never commit `local.properties`. Set `ANDROID_HOME` and `ANDROID_SDK_ROOT` instead.

**Android, the gate before every commit (AGENTS.md):**
```
./gradlew test :app:compilePlayQaKotlin :app:compileFossQaKotlin
```
- For native changes, also run the speech/common host suites and `externalNativeBuildDebug`.
- Before any APK delivery, build both QA variants and run `python3 scripts/verify-release.py`.
- QA APKs are debug-signed. The Mac's debug key is the one installed on the owner's phone, so APKs
  meant for the phone must be built on the Mac. An APK built on any other machine will not install as an update.
- There is no release keystore.

**Desktop (KMP), details in `docs/desktop.md`:**
```
python3 scripts/desktop/doctor.py            # what is installed, what is missing, what is left to build
python3 scripts/desktop/prepare-dependencies.py
python3 scripts/desktop/build-native.py --stage all
./gradlew -PhearthDesktopOnly=true :desktopApp:run
./gradlew -PhearthDesktopOnly=true :hearth-core:desktopTest :desktop-runtime:test :desktop-data:test \
  :desktop-media:test :desktop-integration:test :desktop-service:test :desktopApp:desktopTest
./gradlew -PhearthDesktopOnly=true :desktopApp:packageDmg                         # macOS
./gradlew -PhearthDesktopOnly=true :desktopApp:packageMsi :desktopApp:packageExe  # Windows only
python3 scripts/desktop/check-packaged.py    # on each OS, against the packaged launcher
```
- Pass `-PhearthDesktopVersion=<x.y.z>` for a release.
- Pass `-PhearthDesktopJavaHome=<jdk-21>` if packaging cannot find a full JDK 21.
- Build the native helpers first, for full host coverage.

## 4. Hearth as a speech service for LocalHut

The contract is `docs/service-api.md`.
- `Hearth --serve` runs headless on loopback only.
- The owner approves a client with `Hearth --service-approve localhut`. The token goes to `service/clients/localhut.token` in Hearth's data folder.
- LocalHut's panel starts and stops the service. LocalHut exposes four recipes:
  - `speech.transcribe`: one recording to a timed transcript, JSON and VTT;
  - `text.translate`: text to translated text;
  - `speech.speak`: text to a spoken WAV;
  - `speech.pipeline`: one recording through the saved transcribe, translate and speak stages.

**State on the PC on 13 December 2026: down.** LocalHut reported:
- Hearth installed and reachable, but `online:false`: the service is not running;
- `approved:false`: no approved client while it's off;
- `routes: []`;
- `hearth-speech` in LocalHut's `disabledModels` policy, so LocalHut won't wake Hearth for those recipes.

To bring it back:
1. Enable the speech family in LocalHut's panel or policy.
2. Start Hearth from LocalHut's panel (`control.py hearth-start`).
3. Confirm the `localhut` client is approved.
4. Check with LocalHut's `server/prove_speech.py --hearth-data <Hearth data folder>`.

Since the Mac is now the main machine, decide first whether this service stays on the PC (it serves the PC's GPU recipes) or moves to the Mac. The PC steps are in LocalHut's private handover.

## 5. Models

The owner's Hearth profile on the PC had these installed, all on CPU:

| Model | Catalog id | Main file, bytes, SHA-256 |
|---|---|---|
| QuickMT English → Arabic (CC-BY-4.0) | `ct2-quickmt-en-ar` | `model.bin` 360843109 `2b053bf9e989a3685f902eafac1d8128f8fcf833b90fdd142254f08bd73ca5af` from huggingface.co/quickmt/quickmt-en-ar @ 37f2b37 |
| QuickMT Arabic → English (CC-BY-4.0) | `ct2-quickmt-ar-en` | `model.bin` 407101843 `2c4e6f5d86de0d9d6c23c54768d7ab6bd20fb7a36099c987368d6a9f45c32da1` from huggingface.co/quickmt/quickmt-ar-en @ a1542c8 |
| Qwen3-ASR 0.6B int8 (Apache-2.0) | `qwen3-asr-0.6b` | `sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2` 878702423 `393f8a14e2f5fb96746aaab342997a40641001fbd5bf9592a080a8329178ee96` from k2-fsa/sherpa-onnx releases `asr-models` |
| Supertonic 3, ten voices (OpenRAIL-M weights, MIT runtime) | `supertonic-3` | `vector_estimator.onnx` 256534781 `883ac868ea0275ef0e991524dc64f16b3c0376efd7c320af6b53f5b780d7c61c` from huggingface.co/Supertone/supertonic-3 @ 3cadd1e |

Routes on the PC:
- **The unnamed setup:** English to Arabic, with an Arabic voice.
- **The named setup `ar-en`:** Arabic to English, with an English voice.
- **Voice:** F1 in both.

So only en↔ar works there today. The desktop route for Russian, Chinese, French and Spanish is **SMaLL-100 INT8**, which is not installed on the PC:
- catalog id `ct2-small100-int8`;
- `model.bin` 338727246 `24e8b51720b7267cfd8faacedce50128bf11c4327f039632a494deb5e1c421f6`;
- from huggingface.co/solavr/small100-ctranslate2-int8 @ 3c5af8e.

Every file of every model, with its pinned URL, size and SHA-256, is in
`desktop-data/src/main/resources/desktop-models.json`. Install through the app's catalog, which
verifies each file. Model files never go into Git.

## 6. Open bugs and half-done work

**Bugs the fork study verified in our code** (`docs/fork-study-2026-12.md` on the WIP branch):
1. Desktop translation rejoins chunks with `"\n"` and breaks paragraphs (`DesktopEngines.kt`).
2. Cloud translation refuses an unknown source language, even for providers that detect it, while setup says ready.
3. CI has been dead since 2026-10-22:
   - `android.yml` lacks `gettext`/`autopoint` for the aria2 build;
   - gitleaks has one finding not yet identified.
4. `BenchmarkVoiceProbeTest` races. Copy the handshake from `ArticleReaderTest`.
5. Nothing marks official builds. There is no release key, and forks publish debug-signed APKs under our application id.
6. Adding an engine touches about 25 files with no check that all were updated.

**Half-done:**
- 0.30.5: RC3 waits for the owner's device test, then a release from the Mac.
- Game mode: a 61-ticket backlog in `docs/game-mode/` (start at its README). Not started.
- Service API: there is no app screen yet for approving clients or naming setups; both are commands today.
- Windows MSI: unsigned. There is no Windows code-signing certificate.

**The first thing to do on the Mac:**
1. Pull `main`.
2. Run the Android and desktop gates above. They should be green on macOS: the known Windows-only failures, from symlink privileges and the `python3` Store stub, don't apply there.
3. Review the fork-study branch.
4. Then take 0.30.5 RC3 to the owner's device test.

## 7. What only the PC can do

- **The Windows build.** `packageMsi` / `packageExe` and `scripts/desktop/stage-windows-crt.py` need a Windows host with Visual Studio's C++ tools.
- **CUDA.** The Nemotron CUDA backend was built and proven on the PC's NVIDIA GPU, with a CUDA toolkit fetched without admin rights (`scripts/desktop/fetch-cuda-toolkit.py --accept-nvidia-eula`, `docs/desktop-cuda.md`).
- **Signing.** Windows installers are unsigned today; signing them would need a certificate the owner doesn't have yet. Android QA signing belongs to the Mac (section 3).
- **The service host.** The LocalHut speech service runs on the PC as long as LocalHut does.
