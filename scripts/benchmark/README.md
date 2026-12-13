# Native speech and local caption benchmarks

Run from the repository root on an idle host. Keep the compiler, optimization
flags, input data and power mode the same across runs.

## PCM staging and file verification

Set `cpp` to the native source directory of the checkout under test. The same
driver also supports the older float-only session API. Its adapter includes
the PCM16 conversion previously performed by JNI.

```sh
cpp=common-jni/src/main/cpp
mkdir -p build
c++ -std=c++17 -O3 -DNDEBUG -I"$cpp" scripts/benchmark/native_speech.cpp \
  "$cpp/speech/speech_session.cpp" "$cpp/common/json_utils.cpp" \
  "$cpp/common/engine_interface.cpp" -pthread -ldl -o build/native_speech
build/native_speech
build/native_speech "$MODEL_FILE" "$EXPECTED_SHA256"
```

The speech backend consumes a sample and emits no transcript. Results cover
native conversion and result handling only. File verification opens and hashes
the entire input with a warm filesystem cache. Each row reports the median of
seven measured passes after warmup.

## Caption delivery through QuickMT

Use the Android release class JARs from common-jni and hearth-core, Kotlin
stdlib and kotlinx-coroutines-core-jvm in `CP`, as for the CT2 reading replay.
Use Kotlin 2.2 and JDK 17 or newer. On Apple silicon with the desktop CT2
library built, point `QUICKMT` at the pinned English to Arabic model directory.

```sh
out=$(mktemp -d)
ln -s "$PWD/desktop-runtime/native-libs/macos-arm64/libhearth_desktop_ct2.dylib" \
  "$out/libtransiber_ct2.dylib"
kotlinc -jvm-target 17 -cp "$CP" scripts/benchmark/ct2-host/CaptionReplay.kt -d "$out"
java -Djava.library.path="$out" -cp "$out:$CP" CaptionReplayKt "$QUICKMT"
```

Two sessions process the same three warmups, twelve new captions and three
repetitions of those twelve. The replay compares every output before reporting
medians from enqueue to callback. Only exact repeats in the second session can
skip inference. These rates depend on repetition and exclude audio capture,
speech recognition and display time.

## Desktop greedy decoding

Compare token selection with a scalar first-maximum scan over ties, nonfinite
scores, uneven lengths and a full 262,144-token vocabulary.

```sh
mkdir -p build
c++ -std=c++17 -O3 -Idesktop-runtime/src/main/cpp \
  desktop-runtime/src/test/cpp/greedy_test.cpp -o build/greedy_test
build/greedy_test
```
