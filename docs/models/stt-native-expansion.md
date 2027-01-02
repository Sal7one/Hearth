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
