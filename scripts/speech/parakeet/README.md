# Parakeet for Android ARM64

The [speech adapter](../../../common-jni/src/main/cpp/speech/parakeet/parakeet_backend.cpp)
loads the English TDT-CTC 110M and Unified English 0.6B GGUF models. Both
run on the CPU and return finalized utterances. The adapter validates the
model family, variant, sampling rate and backend. Its shared library exports
one symbol, `hearth_speech_backend_v1`, using version 2 of Hearth's speech
ABI. The application downloads or imports the weights separately.

## Live overlay drafts

The Android overlay can opt in with `SpeechOptions(parakeetDrafts = true)`.
The recognizer periodically decodes the active audio so far using a snapshot
of its endpoint detector and the same loaded model. Only a pause, the chosen
window ceiling or a flush ends the real utterance. A draft can change or
disappear. Its words never enter history as a confirmed caption. The file
path, default SDK calls and existing throughput benchmarks stay final-only.

| Android CPU model | Minimum window | First draft attempt | Maximum attempts per utterance |
| --- | ---: | ---: | ---: |
| TDT-CTC 110M | 2 s | 1.2 s | 4 |
| Unified English | 4 s | 2 s | 2 |

These are targets in audio time. Silence, backlog over 100 ms, a pending
final or very little remaining window can suppress an attempt. A draft that
takes at least 400 ms on 110M or 500 ms on Unified suspends previews for
30 seconds of audio. A reset clears the timeline. The optional Parakeet
configuration extends the size-tagged base configuration without changing
the shared plugin ABI.

After opening a draft-capable session, use
`LiveSpeechProcessor.setParakeetDraftsEnabled(false)` to turn previews off
without reloading the model or losing audio. It clears the visible draft
and discards the result of a preview already running. Pass `true` to resume.

## Build

Run these commands from Hearth's root with Python 3.11+, GNU patch, tar and
the Android SDK. Install NDK 27.0.12077973 and CMake 3.22.1 in the SDK.
Set `ANDROID_NDK_HOME` to the NDK directory or pass it with `--ndk`.
Git for Windows includes the required patch utility.

```sh
python scripts/speech/parakeet/build.py
```

This builds in a fresh temporary tree and writes `libhearth_parakeet.so`
and `runtime-build.json` under `build/parakeet-android`. To update the
prebuilt library, license assets, build record and checksum used by the
Android app, add `--stage`. To reuse the [comparison](../hex-compare/hex/)
inputs offline, run

```sh
python scripts/speech/parakeet/build.py --stage --archive build/hex-match/android-hex/tcpp-60bed89.tar.gz --hex-source build/hex-match/hex
```

After building both QA editions, run `python scripts/verify-release.py`
to check the packaged library, architecture, ABI, hashes and notices.

## Inputs and outputs

- The [Android source pin](https://github.com/anomalyco/transcribe.cpp/tree/60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19)
  includes ggml, miniz and Silero VAD sources. The [Hex patches](https://github.com/anomalyco/hex/tree/02da46dba7b7e4ce07b0882f9e2329590b09a983/android/app/src/main/cpp)
  disable debugger launches in ggml's crash handler and restrict model
  registration to the Parakeet family. Each source archive and patch is
  SHA-256 checked before use. The [build record](../../../common-jni/src/main/assets/licenses/parakeet/runtime-build.json)
  lists the exact inputs, local adapter sources, dependencies and license
  digests. All native dependencies here use MIT licenses. Model terms are
  separate.
- The build targets Android API 28, ARMv8-A and 16 KiB pages, and uses
  Hearth's shared C++ runtime. Other CPU architectures receive no Parakeet
  library. Only the Parakeet adapter is rebuilt. Existing speech engines
  retain their original runtime pins.
- [The native comparison](../hex-compare/hex/) uses Hex's API 31 settings
  and direct whole-clip decoding. The application also performs speech
  segmentation. Use the application's own timings for live caption latency.

## Android session smoke test

Prepare the three [GGUF inputs](../../../docs/models/gguf-speech.md#verified-files)
and the [comparison fixtures](../hex-compare/) first. The device test runs
inside the separate library test APK. It has no microphone or internet
permission. Use an authorized test phone with about 2 GB free and no
existing `com.sal7one.common_jni.test` install. From the repository root:

```powershell
.\gradlew.bat :common-jni:assembleDebugAndroidTest
python scripts/verify-android-test-apk.py
python scripts/speech/parakeet/android_smoke.py --check-only
adb -s SERIAL install --user 0 -t common-jni/build/outputs/apk/androidTest/debug/common-jni-debug-androidTest.apk
python scripts/speech/parakeet/android_smoke.py --serial SERIAL
```

Replace `SERIAL` with the device shown by `adb devices`. Use the primary user.
The test rejects a corrupted file, streams a recorded clip in 20 ms frames,
then repeats after reset with trailing silence. Each pass must deliver
exactly one final line. After testing, remove the test-only package with
`adb -s SERIAL uninstall --user 0 com.sal7one.common_jni.test` to free the
temporary model copies. The main Hearth apps keep their data.
