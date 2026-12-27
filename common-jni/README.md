# Local speech adapters

Hearth distinguishes what a profile declares, what this build can link, and what a device can actually run.

The [TinyASR integration](../docs/models/tinyasr.md) uses the shared speech ABI on
all four Android architectures. It reads one pinned INT4 pack and Silero VAD.
Use an explicit language from the pack, for example `es` with
`SpeechProfile.TINYASR_EN_ES_IT_PT`. The [Rust adapter](../scripts/tinyasr/runtime)
also serves desktop through its JNI bridge.

| Question | API | What it proves |
| --- | --- | --- |
| Which built-in speech engines were compiled? | `SttEngineFactoryImpl.getInstance().getCapabilities()` | Whisper, Vosk and ONNX flags from this JNI library. A missing bridge returns no engines. |
| Which inputs and devices may I offer? | `profile.capabilities`, `profile.acceptsSource("es")`, `profile.backend.supports(device)` | Static language, partial result and acceleration rules. No libraries are opened. |
| Does the requested plugin link? | `SpeechRuntime().availability(profile, device)` | Loads the selected CPU, Vulkan or OpenCL library and checks its entry point, ABI, size, backend ID, callbacks and pinned revision. |
| Did recognition initialize? | `runtime.open(directory, options)` and `session.executionInfo` | The verified weights and requested runtime initialized. Process audio to assess correctness and latency. |

Probe one selected plugin on a worker thread. Successful loads stay resident for the process lifetime. GPU selection is explicit. A failed GPU probe never triggers a CPU or network retry.

```kotlin
val profile = SpeechProfile.COHERE_NEMOTRON_SPEAKERS
val device = SpeechAcceleration.CPU
val linked = withContext(Dispatchers.IO) { SpeechRuntime().availability(profile, device) }
check(linked.available) { linked.error ?: "Speech adapter unavailable" }
check(linked.speakerLabelLimit == 8)
```

The speaker limit describes the pinned Cohere V2 adapter paired with a separate Nemotron 3 diarization model. Opening that profile requires both verified weights and an explicit spoken language. Spanish and Chinese are supported inputs for this pair. Russian is available in other ASR profiles including Nemotron 3.5. Plain Cohere, Nemotron 3.5 ASR and CPU-only backend queries return zero speaker labels. Labels are session-local and do not identify people or locate faces.

The Quest APK excludes the optional `libhearth_*.so` speech plugins. Its Vosk path uses the built-in engine. Desktop packages and loads native helpers independently. Check each target's packaged libraries before exposing a feature.

## Add an adapter in a fork

1. Implement the C entry table in [backend_abi.h](src/main/cpp/speech/backend_abi.h). Export a single named entry point returning a static table. Keep model allocations inside the plugin, copy borrowed inputs before returning and report failures through the same thread's `last_error`. Keep push queues bounded and emit each final once.
2. Register the trusted library basename, entry symbol, backend ID, revision and device combinations in [backend_registry.h](src/main/cpp/speech/backend_registry.h). Add model-field validation to [SpeechConfig](src/main/cpp/speech/speech_session.cpp). Package the library and its dependencies for each intended ABI, update export checks and record the license and provenance. Never take library names from a model manifest.
3. Add the Kotlin backend, profile, language rules and device support to [SpeechModels.kt](src/main/java/com/sal7one/common_jni/speech/SpeechModels.kt). Define the verified package layout in [SpeechModelPackage.kt](src/main/java/com/sal7one/common_jni/speech/SpeechModelPackage.kt). Wire the app's caption engine mapping and model catalog only on supported targets.
4. Exercise missing libraries, malformed tables, unsupported devices, package validation, reset, cancellation and final delivery. Run `common-jni/src/main/cpp/speech/tests/run_speech_tests.sh` and `common-jni/src/main/cpp/common/tests/run_common_utils_tests.sh` with Clang and a JDK on a supported Linux host, then run `./gradlew :common-jni:testDebugUnitTest :common-jni:externalNativeBuildDebug` before testing on a device.
