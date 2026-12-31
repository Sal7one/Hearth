# Hearth on Windows and macOS

## Try local captions

1. Install [Hearth Desktop 1.1.0](https://github.com/Sal7one/Hearth/releases/tag/desktop-v1.1.0)
   for Windows x64, Apple silicon or Intel Mac. Use either the MSI or the EXE on Windows.
2. Choose **Presets → Spanish captions** to follow spoken Spanish. For a
   different language, open **Models**, search for **TinyASR**, install a pack,
   choose **Use** and select the language you expect to hear.
3. Open **Captions**, select your microphone, **PC audio** or **Mac audio**,
   then start. Words update as you speak. When a phrase settles, Hearth can
   translate the finished line with the translator you select.

To read Spanish while someone speaks English, select **English** for speech
and **Spanish** as the translation target. The same 32.6 MiB speech pack
supports both languages. Translation uses a separate model or service.
[Pack sizes, scripts, dialects and testing](models/tinyasr.md)

Current source builds also offer [**Presets → TinyASR · English + Arabic**](models/tinyasr.md#english--arabic).
Install both packs together, then choose the spoken language on **Home**
before starting captions.

See the [Windows CPU and GPU chart](benchmarks/2026-12-31-hearth-charts/02-windows-cpu-gpu.png)
for 20 speech packages tested on a Ryzen 7 7800X3D, including four with
RTX 5070 results. The [test notes and recordings used](benchmarks/2026-12-31-hearth-charts/README.md)
explain how to reproduce the comparison.

## Architecture

The desktop application uses Kotlin Multiplatform and Compose Multiplatform.
Android keeps its existing screens, service controllers, product flavors and JNI
ABI. Shared translation chunking is now consumed by Android and desktop. Desktop
adds its own runtime owners, audio and window adapters instead of putting desktop
conditions through the Android application.

## What runs

| Area | Desktop implementation |
| --- | --- |
| Inputs | Mac system audio through ScreenCaptureKit, Windows PC audio through WASAPI loopback, typed text, a chosen microphone/virtual audio device, PCM WAV and native-system-supported audio/video files. |
| Local recognition | TinyASR streams on the CPU on all three desktop targets. Whisper supports CPU, Metal on Mac and an optional CUDA build on Windows. Apple silicon and Windows x64 also have Qwen3-ASR, Moonshine, Omnilingual, Phonon, Vosk, TranscribePsy and Nemotron 3.5. Nemotron CUDA needs a Windows build with the GPU backend. |
| Local GGUF speech in source builds | Parakeet TDT-CTC 110M and Unified English 0.6B run on Windows x64 and Apple silicon. Windows also supports Cohere Transcribe 2 Nano Q8 in the same plugin. Windows offers CPU and optional Vulkan. Apple silicon runs Parakeet on CPU. |
| Local translation | Hearth's existing llama.cpp translation model/prompt protocol plus pinned CTranslate2 QuickMT/SMaLL-100 packages, with pinned EuroLLM/Riva catalog entries and explicit verified custom model paths. |
| Local voice | Supertonic 3 (F1–F5/M1–M5), MOSS-TTS Nano, Ming-3.0 local (experimental, English/Chinese), OmniVoice (24 kHz), Magpie (22.05 kHz) and Chatterbox V3 (24 kHz, experimental). |
| Cloud stages | [ElevenLabs Scribe and voices](../desktopApp/README.md#elevenlabs-speech-and-voices), OpenAI-compatible transcription, chat translation and WAV speech. Local compatible servers may omit credentials. Provider keys never enter the model downloader. |
| System voice | Installed macOS/Windows voices, enumerated by language; no automatic voice installation or assumption that every OS has Arabic voices. |
| Captions | A movable, always-on-top desktop caption window and an OBS Browser Source. Translation and voice remain optional independent stages. |
| Files/results | Original/translated text export, generated-WAV playback/export and authenticated integration output downloads. |
| Models | Search and filter 118 catalog entries across platforms, including 38 TinyASR packs. Hearth shows the entries available for your build, verifies sizes and hashes, and waits for you to choose **Use**. Model files download separately. |
| Settings | DataStore preferences, portable JSON setups, macOS Keychain and Windows current-user DPAPI for provider secrets. |
| Integrations | Authenticated loopback HTTP jobs, live bounded PCM input, SSE results/cancellation and read-only OBS caption access. |

Ming is also available on Android behind an off-by-default flag.
Engine sharing rules (one C ABI, one bridge, one dylib per SDK family) are in
[docs/desktop-engine-sharing.md](desktop-engine-sharing.md).
Android's other ASR/TTS families, camera OCR, MediaProjection capture, TV pairing
and Android-specific screens have not been presented as desktop implementations.
On macOS 13.3+, choose **Mac audio** in Captions to caption streams/videos through
ScreenCaptureKit, or choose Microphone/virtual input. The first live Start may
require Screen & System Audio Recording permission. No screen/video output or
microphone is attached by the system-audio helper. The owner must still validate
live capture and protected-content behavior; the noncapturing probe proves only
helper/framework packaging. An OBS native plugin remains separate; the Browser
Source and external-app PCM API work without one.

On Windows 10/11, choose **PC audio** in Captions. The helper uses WASAPI loopback, needs
no permission prompt and opens no microphone. Where Windows provides process loopback
(documented from build 20348) Hearth's own process tree is excluded, so spoken
translations are not captured again; older releases capture the default playback
device's whole mix. Quiet gaps are filled from the clock so a pause can end an utterance.

The floating toolbar uses the Hearth icon; click it to bring the main window back
to Overlay settings. Diagnostic `--overlay-preview` windows are explicitly marked
as sample captions and use focused-window shortcuts only, so they cannot take
the real application's system shortcut registrations. Close diagnostic previews
and restart an older running app after replacing its packaged build.

Mac builds now compile Metal by default for Whisper and GGUF translation;
`--no-metal` creates an explicit CPU build. Both engines expose CPU/Metal choices
only when supported by their actual native adapter and device. Fresh routes and
older/imported setups without a compute choice prefer an available GPU; explicit
saved CPU/GPU choices remain intact. The resolved choice is saved before a session starts. Qwen3-ASR,
CTranslate2 and local TTS adapters currently use CPU. Qwen3-ASR is built for macOS arm64 and Windows x64.

For English speech, search **Models** for **Parakeet**. Choose 110M for the smaller
download or Unified 0.6B for the larger model. For **Cohere Transcribe 2 Nano Q8**,
select a supported source language. These models return text for each completed
window. Translation still uses a separate engine.

On Windows, both Parakeet and Cohere Nano Q8 require an x64 CPU with **AVX2, FMA,
F16C, BMI1 and BMI2** and an OS that enables AVX state. The launcher checks these
features before loading either plugin and leaves other speech engines available.
This requirement also applies to Vulkan because some operations run on the CPU.
With a compatible driver, **Vulkan preferred** tries a discrete GPU first. If
Vulkan fails, Hearth logs the reason, retries the unfinished audio window once
on CPU and stays on CPU for that session. The saved preference survives.

TinyASR keeps an open session and uses Silero VAD to detect speech boundaries.
Windowed engines use the four-second Standard window or the selected duration.
A 600 ms trailing pause can finish a shorter
utterance. Only 200 ms of leading silence is retained, with caption timestamps
still referring to the original audio. File transcription retains its longer
15/20-second defaults and all audio samples. Whisper live sessions use one greedy
decode with a bounded token budget and remember the first detected language;
file Auto mode continues detecting each window. A live token-limit failure is
reported instead of publishing a truncated final. Qwen Auto results retain the
detected language and normalize it to a source code for translation.

Installers bundle Java 21 while shared bytecode and Android remain on Java 17.
On the tested Apple M4 Pro, Java 21 enabled hardware SHA hashing and verified the
same 756 MB model file in about 0.5 seconds versus 3.3 seconds on Java 17, with
identical hashes. Native extraction also verifies only each requested library and
its dependencies, avoiding repeated full-bundle scans during startup.

The [October 22 hardware receipt](research/desktop-metal-inference-2026-10-22.json)
records real Whisper and English→Arabic GGUF inference on an Apple M4 Pro,
positive GPU model allocations, all 25 translation layers offloaded, completed
inference counters and CPU/GPU outputs. The packaged launcher can repeat this
with `scripts/desktop/validate-gpu.py --backend metal` and explicit model/WAV paths.
These single-fixture timings do not establish broad quality or performance.

The [24 October performance handover](handoff/desktop-speech-performance-2026-10-24.md)
records the restored Metal default, live buffering and startup fixes, actual
Turbo/Qwen/Nemotron timings, and their remaining latency/quality limits.

In **Models**, the hardware menu combines with stage, search and installed filters.
Choose **GPU available here** for the current computer, **All GPU paths** for the
implemented adapters, or **Apple Metal**, **NVIDIA CUDA**, **Windows Vulkan** and **CPU only** separately.
A path for another OS does not claim availability on this device. Hardware filters
persist in DataStore and do not change pipeline selections. Android's full speech
and translation libraries similarly offer Vulkan, Adreno OpenCL and CPU-only
filters; Android GPU labels require a compatible ARM64 device/driver and do not
claim that the selected model has already passed device inference.

An opt-in [Windows NVIDIA CUDA build and validation path](desktop-cuda.md) now
covers these same two adapters, explicit device indices and verified app-local
CUDA redistributables. **NVIDIA hardware execution of these two is pending the owner's
local Windows run.** Nemotron's separate CUDA backend, which bundles no NVIDIA library,
has been run on an RTX 5070 ([details](desktop-cuda.md#nemotron-on-nvidia-gpus)). Mac results and mocked Windows loader tests do not establish it.
Explicit CUDA requests fail if initialization, model placement or inference
fails. Bundle metadata records the actual
compiled native export per binary and checksum, including across partial builds.

A separate [Supertonic smoke receipt](research/desktop-supertonic-smoke-2026-10-21.json)
records real Arabic and English F1/M1 synthesis through the shared pipeline with
one resident CPU engine. All four cases produced non-silent 44.1 kHz PCM WAVs.
No audio was played, so pronunciation and preferred voices still need owner
listening evaluation. Opt in with `HEARTH_SUPERTONIC_SMOKE_ROOT` pointing to a
complete pinned Supertonic directory when running `:desktop-runtime:test`;
`HEARTH_SUPERTONIC_SMOKE_RECEIPT` optionally saves a fresh receipt. The test never
downloads models or calls a provider.

When combining ElevenLabs or OpenAI-compatible recognition with local EuroLLM/Riva
translation, choose an explicit source language. These cloud routes do
not propagate detected language. Local Whisper and Qwen3-ASR forward recognized
language labels when available.

Native video/audio decoding uses AVFoundation on macOS and Media Foundation on
Windows. It reads the first audio track and produces bounded PCM for the speech
pipeline; there is no video editor or FFmpeg dependency. OS codec support varies,
and unsupported input fails with the actual decoder error. Local file decoding
is bounded to one hour; canonical WAV can stream up to two hours. HTTP transport
limits are documented in the integration module.

## Owner test flow

1. Download/import a speech model and a translation model, then choose **Use** for
   each. Switching engines retains their previous settings. Downloads have separate
   queues from imports and remain visible while navigating.
2. Pick the same saved source/output languages from Home, Captions, Translate or
   Settings. QuickMT English→Arabic needs explicit English input and Arabic output;
   the opposite direction needs its matching checkpoint. Output cannot be Auto.
3. On Home, **Input: Mac audio** opens Captions to inspect/change the source.
   **Start live captions** starts the selected source and shows the floating overlay.
   For typed text, use Translate; it has its own editable language pair backed by
   the same saved configuration and does not start an audio capture.
4. On macOS, grant the requested recording permission yourself if prompted. Start
   a YouTube/stream playback and test live captions. **Finish** drains speech normally;
   Stop cancels. Native permission/capture errors remain visible. Changes to active
   engine settings apply to the next session.

See [owner-test repairs and evidence](handoff/desktop-owner-feedback-2026-10-22.md).

## Floating captions

Drag the caption text or the grip to move the window. Drag an edge or corner to
resize it. Hover to reveal the compact toolbar; move away for subtitles only.
The **⋯** button opens a small control window with **Toolbar size** (75–150%),
**Area height** (90–720 logical points), and optional hover-area shading. The
control window remains usable when the caption window is very short. The same
choices are on the Overlay page, alongside display, position, width, font,
line limit, alignment, background opacity and subtitle style.

Position, size, display and appearance use the existing desktop DataStore.
Changing width preserves the dragged window's center; changing height preserves
its bottom edge. Disconnected-display positions are clamped to a current work
area when the overlay opens. **Reset position** unlocks and recenters the window
at the bottom while retaining caption appearance and language preferences.

| Action | macOS | Windows |
| --- | --- | --- |
| Show/hide | Command+Option+O | Ctrl+Alt+O |
| Click-through/unlock | Command+Option+L | Ctrl+Alt+L |
| Larger/smaller text | Command+Option+Up/Down | Ctrl+Alt+Up/Down |
| Reset position | Command+Option+R | Ctrl+Alt+R |
| Show/hide original line | Command+Option+T | Ctrl+Alt+T |
| Cycle style | Command+Option+S | Ctrl+Alt+S |

When the caption window has focus, arrows move it, Shift increases the movement
step, Alt+arrows resize it, and Escape hides it. System hotkeys can be disabled
on the Overlay page; the focused-app fallback remains registered. Hotkey
registration conflicts and native window errors are shown instead of claiming
success. Click-through can also be disabled from the main Overlay page.
The OS bridge registers these specific chords; it installs no keyboard hook.

[Implementation, checks and remaining platform verification](handoff/desktop-overlay-2026-10-23.md).

## Build and run

Use JDK 17 for compilation and JDK 21 for installer packaging, Python 3,
CMake 3.22 or newer, and Rust 1.99 (Ming; on Windows also the CTranslate2 tokenizer library). `hearthDesktopOnly=true`
avoids requiring an Android SDK for a desktop build. Without that property, the
ordinary Android project and all its checks remain enabled.

Start with the check. It reads tool versions, the installed JDKs, Visual Studio or
Xcode, Rust, the NVIDIA driver and any CUDA Toolkit, names each missing piece with
the command that installs it, and lists the build steps still to do. It downloads,
installs and changes nothing.

```sh
python3 scripts/desktop/doctor.py          # what is here, what is missing, what is left to build
python3 scripts/desktop/doctor.py --run    # then run the steps still to do, in order
```

`--run` stops at the first step that fails and leaves that step's own output as the
reason; `--run --all` rebuilds every step. A step counts as done when its result is in
the tree, not when it matches your latest changes. `--json` prints the same facts for
scripts. It ends by packaging the app and running the packaged check. To build and run
from source by hand instead:

```sh
python3 scripts/desktop/prepare-dependencies.py
python3 scripts/desktop/build-native.py --stage all
bash scripts/desktop/build-media.sh
./gradlew -PhearthDesktopOnly=true :desktopApp:run
```

An NVIDIA GPU and CUDA are never required: every engine runs on the CPU. The check
reports the build tools for Nemotron's GPU backend, which
`python scripts/desktop/fetch-cuda-toolkit.py --accept-nvidia-eula` fetches without
administrator rights, and a CUDA Toolkit only when it is one the
[Whisper and GGUF translation CUDA build](desktop-cuda.md) accepts, an installed official
toolkit with its compiler. CUDA runtime files that came with
another program are listed as such; Hearth cannot compile with them and never bundles
them.

`--stage all` now provisions NeMo/llama.cpp and builds Magpie on macOS arm64. On Windows x64
it builds every stage except Chatterbox, which `--stage chatterbox` builds on request.
Chatterbox and Magpie are experimental, not live-readers. The final acceptance
matrix is in [the final handoff](handoff/desktop-final-2026-10-22.md).

On Windows, run `python` and `scripts/desktop/build-media.ps1` instead of the Bash
media script. The official host SDK directory is
`build/desktop-dependencies/onnxruntime-win-x64-1.20.1`. The C++ build needs Visual
Studio C++ tools and a Windows SDK. Intel Macs use the `osx-x86_64` SDK. Native
builds are pinned to the same Whisper/llama/sherpa-onnx sources as Android and
the same ONNX Runtime 1.20.1 host SDK. Preparation checks exact SDK archive hashes and the extracted content.
It downloads build runtimes/source only, never model weights.

### Rebuild Parakeet and the Windows Cohere Nano Q8 plugin

The default desktop build includes the CPU plugin on Apple silicon and Windows
x64. To refresh it in an existing build, run
`python scripts/desktop/build-native.py --stage backend --speech-backends parakeet`
(use `python3` on macOS). On Windows this CPU-only command removes any stale Vulkan
companion. Other speech plugins remain staged.

For Windows GPU support, set `VULKAN_SDK` to a LunarG SDK with `glslc` and
SPIRV-Headers. Alternatively, the first two PowerShell lines below download and
verify the build tools used by CI. They require 7-Zip and an unused destination.
The SDK stays in the build directory. Users only need their GPU driver.

```powershell
python scripts/desktop/fetch-vulkan-sdk.py build/vulkan-sdk
$env:VULKAN_SDK = (Resolve-Path build/vulkan-sdk).Path
python scripts/desktop/build-native.py --stage backend --speech-backends parakeet-vulkan --jobs 3
```

The last command stages both CPU and Vulkan DLLs. A full Windows
`--stage all` build also stages both when `VULKAN_SDK` is set. The plugins link
the [pinned desktop revision](../common-jni/src/main/cpp/speech/parakeet/versions.h)
of transcribe.cpp statically. Only the Vulkan companion imports `vulkan-1.dll`.
No model files are included. After `:desktopApp:createDistributable`, run
`python scripts/desktop/check-packaged.py --require-parakeet-vulkan` to verify both
DLLs, the JNI bridge and bundled notices, or use `--require-parakeet` for CPU builds.
These package checks do not run model inference.

### Package and verify

After the Windows JNI build, run `python scripts/desktop/stage-windows-crt.py`
before Gradle. This required packaging step discovers a complete release Visual
Studio installation with `vswhere`, takes only the four x64 VC143/VC145 runtime
DLLs from its approved `VC/Redist/MSVC` directory, and verifies Microsoft's
Authenticode signatures and their PE dependency closure. It records their hashes,
versions, signature certificates and redistribution terms in the native manifest
and packaged notices, together with locally installed license files when present.
It never copies DLLs from `PATH` or `System32`, or downloads a redistributable.
Redistribution requires a valid Visual Studio license and follows Microsoft's
[redistribution terms](https://learn.microsoft.com/en-us/cpp/windows/redistributing-visual-cpp-files).
The native media helper and Hearth's JNI adapters use the static MSVC runtime;
the app-local DLLs serve the official ONNX Runtime dependency on clean Windows
10/11 systems. CI runs this step before the actual packaged-launcher self-check.

```sh
./gradlew -PhearthDesktopOnly=true :hearth-core:desktopTest \
  :desktop-runtime:test :desktop-data:test :desktop-media:test \
  :desktop-integration:test :desktop-service:test :desktopApp:desktopTest
./gradlew -PhearthDesktopOnly=true :desktopApp:packageDmg        # macOS host
./gradlew -PhearthDesktopOnly=true :desktopApp:packageMsi :desktopApp:packageExe  # Windows host
```

Validate the actual packaged launcher with `python3 scripts/desktop/check-packaged.py`.
If Gradle selects Android Studio's bundled runtime and reports that `jpackage`
is missing, pass `-PhearthDesktopJavaHome=/path/to/full/jdk-21` to the packaging task.
The `--self-check <report-file>` entry opens no window/microphone/model; it checks
packaged native adapters, audio/crypto services and authenticated loopback HTTP.

The desktop installer version is `1.1.0`. To override it, set
`-PhearthDesktopVersion=MAJOR.MINOR.PATCH`. The major version must be positive
for macOS. Build on the matching Windows x64, Apple silicon or Intel Mac host.
Mac builds require macOS 13.3 or later. The Windows installers are unsigned.
The Mac app has no Apple notarization. Compare the download against
[SHA256SUMS](https://github.com/Sal7one/Hearth/releases/download/desktop-v1.1.0/SHA256SUMS)
before opening it. See [native verification](desktop-native-verification.md)
for the difference between the packaged checks and real speech tests.

macOS and Windows packages use the existing Hearth artwork through explicit
ICNS/ICO assets in `desktopApp/packaging/icons`. Regenerate them on macOS with
`python3 scripts/desktop/generate-icons.py` (Apple's `sips`/`iconutil`; no new
artwork or runtime dependency). The macOS packaged check verifies that the icon
referenced by Info.plist matches the Hearth asset, preventing a default Java icon.

The native libraries and required licenses are packaged inside the runtime JAR,
extracted to an application-private hash-addressed cache and verified before
loading. Opaque `.payload` resource names preserve original native bytes through
macOS JAR processing; extraction restores the original filenames and verifies
the original manifest hashes. Models are separate. An explicit `-Dhearth.native.dir=...` can point to a
locally built native bundle. `HEARTH_DATA_DIRECTORY` selects a separate desktop
profile for development; otherwise settings/models use Application Support on
macOS or LocalAppData on Windows. Provider keys use credential references; an
`env:VARIABLE_NAME` reference resolves an explicit environment variable.

## Shared execution and ownership

`hearth-core` targets Android and desktop JVM. Its `PipelineService`,
`PipelineRequest`, `PipelineSession` and `PipelineEngines` contracts expose
independent speech, translation and voice selections. A session snapshots its
configuration. One heavy session runs and at most four are admitted; queued jobs
can be cancelled without touching another owner's native handle.

Recognition publishes original segments immediately. One ordered downstream
worker translates/synthesizes finalized segments, with at most eight pending
finals. File input may wait for downstream capacity; live capture fails visibly
when that bound is exhausted. Capture has its own bounded PCM queue and no
implicit Flow prefetch queue. Cancellation joins capture, inference, provider
transport and child workers before reporting completion. Final IDs are processed
once, and a final rewritten by an engine is an error. Partial text never silently
becomes completed transcription.

| Module | Responsibility |
| --- | --- |
| `hearth-core` | Portable stage/configuration contracts, bounded orchestration, ordered events and Unicode translation splitting. |
| `desktop-runtime` | Owned native/cloud/system engines, model integrity, PCM file/capture/playback adapters and actual errors. Shared Android-free article SDK sources are compiled directly. |
| `desktop-media` | Platform-native media decoder and macOS Security.framework helper; no Android dependency. Secrets pass only through pipes, never command-line arguments. |
| `desktop-data` | DataStore, credential references/OS storage, portable setup validation, derived model catalog and isolated pinned downloader. |
| `desktop-integration` | Optional loopback HTTP/SSE/PCM/OBS interface over the same pipeline; owns only sessions it creates. |
| `desktop-service` | Headless `Hearth --serve` for other local programs: caller-keyed jobs over loopback HTTP, with engines in a worker process the host can end. See [the service API](service-api.md). |
| `desktopApp` | Desktop workspace, model/provider setup, exports, floating overlay and host installers. |

A runtime adapter must release or cache its own handles deliberately. Cached
translation models stay resident across chunks; cancelling/failing invalidates the
relevant cached owner. Closing desktop services joins jobs before closing native
caches. Native wrappers retain `com.sal7one.common_jni` and isolate the Whisper, llama GGML,
sherpa-onnx and speech-backend symbol spaces in separate libraries. The TranscribePsy
and Nemotron backends share one lease-based bridge and are loaded from hash-verified dylibs. Android sources and ABIs are not
rewritten to accomplish the desktop ports.

## Models and setups

`scripts/desktop/generate-catalog.py` derives desktop pins from the existing
Android Whisper/Supertonic catalogs, reviewed translation cards, the audited
Qwen3-ASR release archive and engine-owned Qwen file pins, and the reviewed
multi-component CTranslate2 catalog (`Ct2Catalog.kt`). Run it after
changing those sources; `--check` rejects drift. A download must finish size/hash
verification before it can be selected. Installing does not activate a stage.
A missing, changed or incompatible import remains a visible setup problem.

Exported desktop JSON uses `hearth.desktop.setup` schema 1. It contains model IDs,
languages and safe engine options. It excludes provider secrets, credential
references and machine-specific model paths. Imported routes need models/keys
resolved on the receiving machine before running. Provider URLs cannot embed
credentials, query strings or fragments. Android's existing portable setup format
remains unchanged; a cross-format converter is not implied.

For OBS and API endpoints, payloads, frame bounds, authentication, read-only URLs
and cancellation behavior, see [desktop integration](../desktop-integration/README.md).
