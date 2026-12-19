# Native multilingual speech expansion — 20 October 2026

Three new speech engines are wired end to end: Cohere Transcribe Arabic 07-2026 Q4_K_M, Fun-ASR MLT Nano 2512 Q8_0, and Voxtral Mini Realtime 2602 Q4_K_M. Model downloads use exact revision URLs, SHA-256 and complete self-contained GGUF package sizes. They are available in the speech explorer and Advanced model management, with per-engine persisted CPU/Vulkan selection, per-profile window tuning, strict imports and portable setup validation. New native runtimes are currently ARM64 only; their model actions are disabled on unsupported ABIs. TV local-model restrictions remain enforced independently.

Each speech stage remains independent of translation and TTS. Cohere requires an explicit Arabic or English source. Fun-ASR accepts supported hints or Auto. Voxtral receives **no recognition language hint**. A user may declare a known supported source solely to route independent translation, as with TranscribePsy. The pinned Voxtral port does not currently supply a detected-language result, so Auto preserves unknown source rather than inventing Arabic or English. Its partials are bounded to the selected utterance window and correctly displayed as windowed partials.

The native port is pinned to [transcribe.cpp 1dc22facfc931e2f8adb43924b0e38b9c46f83c7](https://github.com/handy-computer/transcribe.cpp/tree/1dc22facfc931e2f8adb43924b0e38b9c46f83c7). The private CPU and Vulkan DSOs export only three Hearth C ABI entrypoints. CPU probing does not load graphics drivers; explicit Vulkan verifies the actual primary backend and reports errors without silently falling back. This primary-backend check does not claim every graph operator runs on GPU; feature extraction remains CPU. Exact build inputs, NDK/compiler provenance, model-free runtime licenses, symbols, sizes and hashes live in `common-jni/src/main/assets/licenses/speech-expansion/runtime-build.json` and `jniLibs/SHA256SUMS`.

Build and stage with the scripts below. Vulkan requires the existing pinned Vulkan/SPIRV headers and shader compiler prepared for translation builds. Default model-free host adapter tests work offline from checked-in pinned public headers and fake only the external engine API.

```sh
scripts/speech/build-expansion-runtimes.sh android cpu
scripts/speech/build-expansion-runtimes.sh android vulkan
python3 scripts/speech/stage-expansion-runtimes.py
scripts/speech/run-expansion-tests.sh
python3 -m unittest discover -s scripts/speech -p 'test_*.py'
```

The independent native test covers CPU and Vulkan initialization, exact model architecture/variant identity, language hints versus source declarations, allocation/engine errors, cleanup, resets, bounded utterance finals, same-text partial-to-final delivery, silence, output truncation and rejection of GPU-to-CPU fallback. On macOS 26.5, Apple's older sanitizer runtime hangs before `main`; the script prefers current installed Homebrew LLVM, while allowing `CXX` override. This is a host tooling workaround, not a disabled sanitizer.

The selected **891,271,232-byte Fun-ASR Q8** payload was downloaded and independently hash-verified, then exercised through the actual host CPU DSO and the same `HearthSpeechBackend`/`SpeechNativeSession` used by JNI. Arabic and English public WAV fixtures produced nonempty final captions, unique utterance IDs and correct source labels. The downloaded weight was removed after verification. Public fixture hashes, output and host timings are recorded in `stt-native-smoke-2026-10-20.json`.

The selected Cohere Q4_K_M and Voxtral Q4_K_M payloads have now also been independently downloaded, SHA-256 verified and executed through the real host CPU plugin and session owner. Arabic, English and silence passed for both; Voxtral additionally passed Auto Arabic with unknown source preserved. Its partial revisions increased monotonically and each utterance delivered exactly one final. Cohere completed the 11-second Arabic fixture in 1.44 seconds of host inference; Voxtral used 10.53 seconds for the same fixture and 12.31 seconds for 10.56 seconds of English, reflecting this adapter's accumulated-audio reprocessing. These are short functional fixtures, not sustained phone performance or a quality comparison. Exact outputs, component pins and host timings are in [the Cohere/Voxtral smoke receipt](../research/stt-cohere-voxtral-smoke-2026-10-20.json). Payloads were deleted after evidence was saved.

These results are functional host evidence, not a WER study or S25 benchmark. The Android CPU/Vulkan binaries are cross-compiled and ELF/provenance checked; owner device tests remain necessary. Audar's split decoder/BF16 encoder and OWSM's independent audio.cpp runtime are now also implemented as separate CPU-only ARM64 adapters; see [their package and validation notes](stt-modern-cpu.md). Fun-ASR's selected export carries its model-specific v1.1 license, linked explicitly and retained in notices, independently of runtime MIT and the original model card's different current metadata label.

## Vulkan buffer-device-address guard

The pinned ggml-vulkan enables `bufferDeviceAddress` from
`VkPhysicalDeviceVulkan12Features` and calls `vkGetBufferDeviceAddress` through
Vulkan-Hpp's dynamic dispatcher without checking that the created device exports
the entry point. Some loaders return a non-null trampoline from
`vkGetInstanceProcAddr` even when the ICD's per-device slot is null, causing a
crash at model load. `scripts/speech/patches/ggml-vulkan-bda-guard.patch` resolves
`vkGetBufferDeviceAddress` with `vkGetDeviceProcAddr(device, ...)` right after
`createDevice` and clears `device->buffer_device_address` (logging a warning)
when it is unavailable, falling back to ggml's complete non-BDA path.

The expansion project include, `scripts/speech/expansion/adapter.cmake`, applies
the patch with zero fuzz to a build-tree copy of `ggml-vulkan.cpp`. CMake tracks
both the patch and the original file as configure inputs. The pinned checkout
stays clean, and the expansion source snapshot records the patch and include.

Run `python3 scripts/speech/test_expansion_fixture.py` with CMake 3.26 or newer,
Ninja, a host C++ compiler and `patch`. The fixture builds and executes the
patched hunk with a present entry point, a missing entry point and BDA disabled.
It also edits only the patch and checks that the next build reconfigures. The
`android vulkan` build command above checks the full expansion plugin against
the transcribe.cpp pin in `speech/expansion/versions.h`. A short model load and
decode on the affected Adreno driver still requires the owner’s device.

For integration with [PR #16](https://github.com/Sal7one/Hearth/pull/16), rebuild
and stage the ARM64 expansion CPU and Vulkan plugins from the same combined
source snapshot. The ARM dot-product and Cohere I8MM manifests also track the
expansion include and adapter. Regenerate the dot-product set with
`python3 scripts/build-arm-dotprod.py --stage` and follow the
[I8MM staging instructions](../../scripts/speech/i8mm/PACKAGING.md#rebuild).
Baseline speech and speech GPU keep their existing recipe hashes. Use trusted
builds with matching source and binary hashes in the manifests and
`jniLibs/SHA256SUMS`. Assemble both Android QA variants and run
`python3 scripts/verify-release.py` before merging. For release APKs, run the
same verifier with `--build-type release` against the signed Play and FOSS builds.

## ARM64 rebuild for PRs #15 and #16, 2 January 2027

Ice0828 contributed the [device entry-point guard](https://github.com/Sal7one/Hearth/pull/15)
and [indexed Vulkan name check](https://github.com/Sal7one/Hearth/pull/16) as source.
Hearth rebuilt the libraries separately on Linux x86-64. The October notes above
describe an earlier build. This build uses [transcribe.cpp at fcdf11ce](https://github.com/handy-computer/transcribe.cpp/tree/fcdf11ce393741db1bf7a84c9d3b6d74c6684866)
and exports four speech entry points. Vulkan accepts an exact name or decimal
device index. The CPU check remains exact.

### Why 11 libraries changed

| Outputs | Reason |
| --- | --- |
| Expansion CPU and Vulkan (2) | The two builds share the same adapter and source snapshot. Only Vulkan compiles the patched ggml translation unit. |
| Dot-product (6) | The staging script builds translation, NeMo, TranscribePsy, transcribe.cpp, Audar and OWSM together with one source digest. |
| I8MM Q8 (2) and NeMo baseline (1) | I8MM staging covers both Cohere and NeMo. The final fallback step restores the language-aware NeMo baseline and dot-product variants together. The dot-product copy is counted once. |

The [checksum list](../../common-jni/src/main/jniLibs/SHA256SUMS) covers every packaged library.
The four build records under [licenses](../../common-jni/src/main/assets/licenses/)
are `speech-expansion/runtime-build.json`, `arm-dotprod/runtime-build.json`,
`arm-i8mm/runtime-build.json` and `speech/runtime-build.json`. Review the source
revisions and per-file digests there as well as the binary hashes. The Android
libraries contain no model weights. Existing model downloads are unchanged.

### Rebuild and check

Use a clean checkout, Python 3.12, Git, Ninja, patch, Android NDK 27.0.12077973
and a host C++ compiler. Set `ANDROID_NDK_HOME` and point `HEARTH_GLSLC` to
shaderc 2026.4. This build used the Homebrew x86-64 Linux bottle (archive SHA-256
`65e6b619e6cf08aefe36198634c19443f3abde8e1db49ab25dc937884e9f9f80`)
with the ELF loader relocated for the host. The expansion record gives the
actual compiler executable hash. Compiler paths, diagnostic strings and build
IDs can vary across hosts. Investigate binary differences before updating pins.

Prepare the pinned Khronos header checkouts under `build/translation-runtime`
as in [the Vulkan dependency setup](../../scripts/translation/build-runtime.sh).
Use CMake 3.31.6 for the expansion builds, then 4.1.3 for the dot-product
and NeMo builds. Run these steps from the repository root.

```sh
set -eu
bash scripts/speech/build-expansion-runtimes.sh android cpu
bash scripts/speech/build-expansion-runtimes.sh android vulkan
python3 -B scripts/speech/stage-expansion-runtimes.py
python3 -B scripts/speech/i8mm/cohere/build.py
# Select CMake 4.1.3 on PATH before the next steps.
python3 -B scripts/build-arm-dotprod.py --stage
python3 -B scripts/speech/i8mm/nemo/build.py --fallbacks
python3 -B scripts/speech/i8mm/stage.py --fallbacks --stage
python3 -B scripts/speech/i8mm/stage.py
(cd common-jni/src/main/jniLibs && sha256sum --check SHA256SUMS)
git diff --stat -- common-jni/src/main/jniLibs common-jni/src/main/assets/licenses
python3 -B scripts/speech/test_expansion_fixture.py
CXX=clang++ bash scripts/speech/run-expansion-tests.sh
```

For independent verification, run the checksum and I8MM checks **before**
restaging anything. After rebuilding, compare with the committed digests as well
as the newly generated ones. Staging rewrites the local checksum list.

These are cross-compiled artifacts. The fixture covers entry-point presence,
absence and disabled buffer device addresses. Android APK checks validate
packaging. Neither measures phone performance. Test on the affected Adreno
driver and follow the [I8MM comparison instructions](../../scripts/speech/i8mm/PACKAGING.md)
before a device release.

### Warning handling and validation

The integrated adapter recognizes the guard's specific warning for an indexed
Vulkan device. It prints a fixed message without the upstream text. Other
warnings can contain local paths or model metadata and stay out of the
platform log. The transcribe callback uses a null context pointer. The native
snapshot includes the logging header.

On Linux with Mesa software Vulkan, the previous adapter rejected `Vulkan0`.
With the revised adapter, both the normal path and a test that forced the
buffer device address lookup to return null consumed all 40,000 English
FLEURS samples. Their two final captions, IDs, revisions and audio endpoints
matched the CPU control. Only the forced fallback emitted the fixed warning.
The initial cold run exceeded 200 seconds. The comparison completed with
warmed shaders and a longer timeout. This checks behavior on a software
driver. Physical Adreno performance and Android device dispatch remain
unmeasured here.

The [one-time transfer job](https://github.com/Sal7one/Hearth/actions/runs/53251981256)
reconstructed the Vulkan file from the previous checked-in version and a Git
binary delta. It verified the input hashes, output SHA-256 and Git object ID
before storing the object. The transfer workflow and delta are outside this
change. The final library SHA-256 is
`4b34342ba2bec1e4a5244333bc1e2bf3103502da7ce13f35fc31c070a38f4e39`.

## Asynchronous utterance decode lane

TranscribePsy and the transcribe.cpp utterance backends (Cohere Arabic, Cohere Transcribe 2 and Fun-ASR) enqueue each completed utterance to a bounded native worker instead of blocking `push()` with an offline decode. The queue is bounded to 16 s of audio (`kUtteranceBacklogSamples`, matching `SPEECH_BACKLOG_MS` in Kotlin). When it is full, the oldest completed utterances are dropped and counted, so capture keeps accepting and the newest audio keeps being transcribed rather than failing the session. `reset()` advances a generation stamp carried by each job, discarding results from an older timeline; `finish()` waits for queued decodes before the host drains finals. Decode failures are counted and reported while the stream continues. Voxtral, NeMo and the other synchronous lanes are unchanged.

Plugins may export an optional `hearth_speech_backlog_stats_v1` symbol (documented by `HearthSpeechBacklogStatsFn` in `backend_abi.h`) reporting pending, dropped and decoded samples, cumulative decode time, failure count and the last error. `HearthSpeechBackend` itself is unchanged, so packaged runtimes without the sideband still load and the Kotlin fallback still applies bounded capture-queue drops for asynchronous backends. `LiveSpeechProcessor` exposes the native backlog in `SpeechProcessorSnapshot`, drops oldest capture frames only for asynchronous utterance backends, and advances the host timeline with `SpeechSession.skip()` so push offsets stay contiguous. The controller logs new decode failures and includes dropped seconds and decode errors in the local speech metrics once they occur.

Source checkouts that track prebuilt `jniLibs` must rebuild the speech plugins (`scripts/speech/build-runtimes.sh` and `scripts/speech/build-expansion-runtimes.sh`) to pick up the new worker and sideband export; the export assertions in `stage-expansion-runtimes.py`, `verify-android-runtimes.py` and `verify-release.py` intentionally require the rebuilt symbols. The PR #15, #16 and #19 notes above record an earlier ARM64 rebuild whose expansion libraries exported four backend constructors. That rebuild predates this lane: the packaged libraries need to be rebuilt again from the combined source snapshot to include `async_decode_queue.h`, the bounded worker and `hearth_speech_backlog_stats_v1`.
