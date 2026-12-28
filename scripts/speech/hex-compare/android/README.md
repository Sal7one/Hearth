# Hearth Android speech comparator

Build the arm64 runner from the repository root with Python 3 and the Android
NDK. The build script reads the native libraries from an existing arm64 Play
QA APK and prints SHA-256 hashes. It leaves the APK untouched.

```sh
python scripts/speech/hex-compare/android/build.py --ndk "$ANDROID_NDK_HOME"
```

Copy the contents of `build/hex-match/android-hearth` into a dedicated test
directory under `/data/local/tmp` on an authorized arm64 phone. The optional
[comparison plugin](../bridge/) belongs there as `libhearth_match_parakeet.so`.
Use the Android build of the plugin with the pinned Android transcribe.cpp
revision. Keep the desktop build separate.

## Inputs

Use `wavs/<id>.wav` files in the same directory. Both runners read canonical
44-byte-header mono PCM16 at 16 kHz with a 60-second limit. Prepare
`order.tsv` as UTF-8 with one clip ID and language per line, separated by a
tab, no header. Use one spoken language per process. To warm the model,
repeat the first ID before the measured rows and discard only that first
row when scoring. The [phone harness](../phone.py) handles this ordering.

Run these examples in a shell in the phone's test directory with the
corresponding weights. The selected model file is the second argument.

```sh
chmod +x hearthbench
export LD_LIBRARY_PATH=.
./hearthbench parakeet_110m parakeet-tdt_ctc-110m-Q8_0.gguf 4 order.tsv
./hearthbench cohere_v2 cohere-transcribe-2.0-nano-Q4_K_M.gguf 4 order.tsv
./hearthbench nemotron_3_5 nemotron.gguf 4 order.tsv
./hearthbench tinyasr en-es-it-pt.tzf.gz 4 order.tsv silero_vad.onnx.gz
./hearthbench phonon phonon-2.5/tokens.txt 4 order.tsv \
  phonon-2.5/joiner.int8.onnx phonon-2.5/encoder.int8.onnx phonon-2.5/decoder.int8.onnx
./hearthbench whisper ggml-small-q5_1.bin 4 order.tsv
```

## Measurement

Each stdout row contains the ID, decode wall time in ms, process CPU time in
ms, one-time model load time in ms, process peak RSS in KiB and final text,
separated by tabs. Stderr identifies the actual backend and revision. Load
time excludes library loading. Timed decoding excludes reading the file and
converting PCM to floats. Peak RSS is cumulative within one process. Use a new
process for each model.

- [Hearth Bench](../../../../bench/src/main/cpp/bench_jni.cpp) supplies the
  decode settings. Speech sessions get 100 ms blocks, join final events and
  reset once per clip inside the timer. Utterance-based engines use a 4000 ms
  window by default. `HEARTH_WINDOW_MS` can override it in 20 ms increments
  from 1000 to 15000. Nemotron uses right context 3 and maps English to
  `en-US`. Its native library manages its own worker count.
- The plugin's `parakeet_110m`, `parakeet_unified_en` and `nemotron_hex`
  modes route audio through Hearth's speech session and decode the complete
  clip at finish, matching the Hex Android offline benchmark. These comparison
  modes accept English only and are absent from the production model catalog.
- Whisper uses Hearth's ARMv8.2 dot-product API and greedy decoding. It
  requires a compatible CPU. Hex's `HEX_APP=1` path applies additional
  short-window and decoder settings, so a comparison measures both the
  runtime and those settings.

The runner measures offline processing throughput. Live microphone capture,
keyboard insertion, time to first visible subtitle and translation are
outside the measurement.

## Samsung production checks

The [production results](../../../../docs/benchmarks/2026-12-28-hex/data/production-android.md)
use the `parakeet` backend from `libhearth_parakeet.so` through the usual
registry and the `cohere_v2` backend from the dot-product library. No
comparison plugin is required. The two Whisper Small modes use the same
CPU library, four threads, greedy decoding and fresh context per clip.
`hearth-small` retains the original encoder length. `hearth-small-window`
verifies the model SHA-256 before loading and applies Hearth's
[English Small rule](../../../../common-jni/src/main/cpp/whisper/whisper_context_window.h).
Model verification is outside both timers.

Build the runner above with a current APK. Prepare the [shared fixtures
and weights](../README.md#prepare-the-inputs). Use one authorized device
and run the following from the repository root in PowerShell.

```powershell
$tool = 'scripts/speech/hex-compare'
$runner = "$tool/phone.py"
$base = 'build/hex-match'
$dir = (adb shell 'mktemp -d /data/local/tmp/hearth-production-XXXXXXXX').Trim()
if ($dir -cnotmatch '^/data/local/tmp/hearth-production-[A-Za-z0-9]{8}$') { throw 'Invalid device folder' }
adb shell "mkdir $dir/wavs"
foreach ($f in 'hearthbench','libc++_shared.so','libhearth_transcribe_cpp.so','libhearth_transcribe_cpp_dotprod.so','libhearth_parakeet.so','libhearth_whisper_dotprod.so') {
    adb push "$base/android-hearth/$f" "$dir/"
}
foreach ($f in 'cohere-transcribe-2.0-nano-Q8_0.gguf','parakeet-tdt_ctc-110m-Q8_0.gguf','parakeet-unified-en-0.6b-Q8_0.gguf','ggml-small-q5_1.bin') {
    adb push "$base/models/hex/$f" "$dir/"
}
adb push "$base/corpus/wavs/." "$dir/wavs/"
adb push "$base/hex-corpus/wavs/hjfk.wav" "$dir/wavs/"
adb shell "cd $dir && chmod +x hearthbench && sha256sum hearthbench *.so *.gguf *.bin wavs/*.wav"
```

Check the hashes against the model and clip manifests before running.
Each command requires a fresh output label. The first Whisper run primes
the experiment and is excluded from the paired Whisper analysis. The
Parakeet blocks play the test list in both directions. The Whisper blocks
swap process order and keep clip order fixed.

```powershell
python $runner --dir $dir --out production-small hearth-small-window hearth-nano8
python $runner --dir $dir --out production-para --rounds 2 hearth-prod-110 hearth-prod-unified
python $runner --dir $dir --out production-ab --suites fleurs hearth-small hearth-small-window
python $runner --dir $dir --out production-ba --suites fleurs hearth-small-window hearth-small
python $runner --dir $dir --out production-15000 --rounds 2 --window-ms 15000 hearth-prod-110 hearth-prod-unified
python $runner --dir $dir --out production-8000 --rounds 2 --window-ms 8000 hearth-prod-unified hearth-prod-110
python $runner --dir $dir --out production-6000 --rounds 2 --window-ms 6000 hearth-prod-110 hearth-prod-unified
python $runner --dir $dir --out production-final-4000 --rounds 2 --window-ms 4000 hearth-prod-110 hearth-prod-unified
python $runner --dir $dir --out production-final-12000 --rounds 2 --window-ms 12000 hearth-prod-unified hearth-prod-110 hearth-nano8
```

The last two commands cover the Standard and Patient presets with the
final Android library. The earlier sweep used a pre-release build of the
same backend, listed in the results. Use the current binary throughout for
a new same-build comparison and record its hash.

Export the measured observations only. To re-score the published files
without a device, set `$data` to `$reference` and run the final two commands.

```powershell
$data = "$base/report/data"
$reference = "docs/benchmarks/2026-12-28-hex/data"
python "$tool/android/collect_production.py" --out $data
python "$tool/score.py" "$reference/fleurs.tsv" "$data/production-android-fleurs.jsonl"
python "$tool/score.py" "$reference/jfk.tsv" "$data/production-android-jfk.jsonl" --normalization hex-android
```

After verifying the results, remove only the temporary files and the
unique test folder created above.
