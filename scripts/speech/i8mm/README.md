# Testing the Android and Quest Q8 speech engines

Both apps use `SpeechRuntime.open`. Android verifies the model's SHA-256 during
package inspection. Only the official Cohere Transcribe 2 Nano Q8 and NVIDIA
Nemotron 3.5 ASR 0.6B Q8 files can opt in. The native loader also checks the
backend, CPU features, file size and available RAM (model size plus 256 MiB).
It tries the packed CPU implementation only after finding the existing
dot-product runtime. Missing or incompatible optimized libraries, failed
initialization and unsupported devices keep working on the ordinary CPU path.
Vulkan, speaker labeling, tstt, remote services and other models keep their
own paths. The packed copy is made in memory at session start.

[Build and verify APK libraries](PACKAGING.md) ·
[Samsung results and raw data](../../../docs/benchmarks/2026-12-29-production-i8mm/README.md)

## Test the app loader on an Android phone

Use Python 3.11+, an Android SDK with ADB, a JDK and an authorized ARM64 phone.
Use a test profile with at least 3 GB free. Obtain the two files from
[Hearth's speech catalog](../../../docs/models/gguf-speech.md) and the
[Quest model list](../../../quest/README.md#live-presets). Supply the original
GGUF files. The runner checks their size and digest before copying them.
Use a device where `com.sal7one.common_jni.test` is free. Commands below run
from the repository root in a POSIX shell.

```sh
export ANDROID_SERIAL=your-test-device
python scripts/speech/hex-compare/fixtures.py --hearth-only
./gradlew :common-jni:assembleDebugAndroidTest
apk=common-jni/build/outputs/apk/androidTest/debug/common-jni-debug-androidTest.apk
python scripts/speech/i8mm/stage.py --verify-apk "$apk"
adb install --user 0 "$apk"
python scripts/speech/i8mm/android_smoke.py --serial "$ANDROID_SERIAL" \
  --cohere /path/to/cohere-transcribe-2.0-nano-Q8_0.gguf \
  --nemo /path/to/nemotron-3.5-asr-streaming-0.6b.q8_0.gguf --rounds 2
adb uninstall com.sal7one.common_jni.test
```

The last command removes only the dedicated test package and its staged files.
The runner uses recordings, requires the expected CPU selection, checks silence,
reset, final transcripts and positions, and saves observations and scores under
`build/i8mm/android-smoke/`. On a phone without I8MM, add `--expect-fallback`.
An instrumentation skip, stale file or unexpected fallback fails the run.
The control disables packed weights inside the test APK. Automatic mode
uses the normal app code and verifies its execution report.

## Isolate the native backend

Build Play QA and run `python scripts/speech/hex-compare/android/build.py`.
Use the [Android replay setup](../alternatives/README.md) to stage
`hearthbench`, `libc++_shared.so`, all three variants of each engine,
the wavs directory and the same pinned weights under a dedicated device
directory. The CLI expects the name `nemotron.gguf` for the NVIDIA file.
Use a fresh output folder for each comparison. For example, with files
staged under `/data/local/tmp/hearth-q8` on a suitable test phone, run

```sh
python scripts/speech/alternatives/android.py build/hex-match/corpus/manifest.tsv \
  control-nano auto-nano --threads 4 --window 4000 --rounds 2 \
  --dir /data/local/tmp/hearth-q8 --out build/i8mm/nano4s
python scripts/speech/alternatives/score.py build/hex-match/corpus/manifest.tsv \
  build/i8mm/nano4s/*.jsonl --baseline control-nano-t4-w4000 --runs 2 --verify-wavs
```

Substitute `nemo` for `nano` to compare Nemotron. The CLI checks CPU selection
and records SHA-256 for the loaded build, executable and weights. It bypasses
Android package validation. Use the instrumentation test above to check that
the installed model actually qualifies. Neither replay measures microphone
capture, translation, display latency or power consumption.
