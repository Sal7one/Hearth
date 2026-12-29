# Android overlay speech replay

Measure when a local Parakeet 110M Q8 recognition event is ready for the
overlay. The test opens the model with `SpeechRuntime`, feeds the same
50 ms PCM reads and bounded `LiveSpeechProcessor` as the capture service,
and drains drafts and finals on the main thread. It bypasses the microphone,
screen compositor, translation and history. It never sends audio to a provider.

## Run on an authorized test device

Use Python 3.11+, Android SDK tools and an ARM64 phone. Keep the display
awake during a timed run. Use a device where `com.sal7one.transiber.debug`
and `com.sal7one.transiber.debug.test` are both free. The commands use FOSS
Debug and leave the QA package alone. Check APK names under
`app/build/outputs/apk` if building a single ABI. Use only the
[verified Parakeet file](../../../docs/models/gguf-speech.md#verified-files).

```sh
export ANDROID_SERIAL=your-authorized-test-device
model=/path/to/parakeet-tdt_ctc-110m-Q8_0.gguf
python scripts/speech/hex-compare/fixtures.py --hearth-only
python scripts/speech/overlay/android_replay.py --check-only --model "$model"
./gradlew :app:assembleFossDebug :app:assembleFossDebugAndroidTest
adb install --user 0 app/build/outputs/apk/foss/debug/app-foss-arm64-v8a-debug.apk
adb install -t --user 0 app/build/outputs/apk/androidTest/foss/debug/app-foss-debug-androidTest.apk
python scripts/speech/overlay/android_replay.py --serial "$ANDROID_SERIAL" --model "$model" --fast --out build/overlay-fast
python scripts/speech/overlay/android_replay.py --serial "$ANDROID_SERIAL" --model "$model" --skip-stage --out build/overlay-live
python scripts/speech/overlay/android_replay.py --score build/overlay-live/events.jsonl
# Optional. Run before cleanup, after staging the speech files above.
python scripts/speech/overlay/translation_replay.py --serial "$ANDROID_SERIAL" --ct2 /path/to/ct2-small100-int8 --out build/overlay-trans --combined
adb uninstall com.sal7one.transiber.debug.test
adb uninstall com.sal7one.transiber.debug
```

The last two commands are cleanup for the disposable installs, including
the weights staged in their private directory. Use a fresh output directory
for each command. The `--score` command uses the committed
[English references](../../../docs/benchmarks/2026-12-29-android-speech/data/bench-en.tsv)
and needs neither a connected device nor model files.

## Test translation separately and with speech

Use the four pinned [SMaLL-100 INT8 files](../../../common-jni/src/main/java/com/sal7one/common_jni/translation/Ct2Catalog.kt)
for `--ct2`. The script verifies them before staging and Android checks the
on-device copies. The default test runs twice and reverses the order of
context on and off. It injects ten English fragments 900 ms apart into the
overlay controller, measures when each original is available, and checks
which Spanish translations reach history. The second pass starts with
context enabled. The history writer runs in memory.

`--combined` adds the seven paced clips with real local speech and translation,
including drafts. The controller starts with the speech model loaded. It
prepares translation concurrently, records each change, then compares the
settled lines against the history writer. `--passes 0 --combined` runs only
this part. `--skip-stage` reuses the private copy of the translator.
Neither test measures display scanout or microphone latency.

## Replay the five languages and compare translators

Prepare the [matched five-language pilot](../alternatives/corpus/README.md).
Run these checks before removing the two isolated test packages. The
`--skip-ct2` and `--skip-stage` options below assume the previous translation
test already staged SMaLL-100. The Android app verifies the weights again.

```sh
python scripts/speech/overlay/multilingual_replay.py --serial "$ANDROID_SERIAL" --nemo /path/to/nemotron.gguf --skip-ct2 --modes auto fixed --out build/overlay-languages
python scripts/speech/overlay/translation_matrix.py --serial "$ANDROID_SERIAL" --skip-stage --out build/overlay-matrix
python scripts/speech/overlay/translation_matrix.py --serial "$ANDROID_SERIAL" --model hy-mt2-q4 --gguf /path/to/Hy-MT2-1.8B-Q4_K_M.gguf --out build/overlay-matrix-hy
python scripts/speech/overlay/translation_matrix.py --score build/overlay-matrix/matrix.json
python scripts/speech/overlay/translation_matrix.py --score build/overlay-matrix-hy/matrix.json
```

The speech run uses Nemotron 3.5 Q8 and FLEURS 1746 in each language.
Each timed row opens a fresh speech session and uses the real controller.
For Auto, the separate continuous test appends the five recordings in
one speech session with 1.5 seconds of silence between them. It runs as
fast as possible and checks language labels only.

The translation comparison feeds three aligned public transcripts directly
into each warm translator for all 20 directions. The optional `--quick`
flag tests only sentence 1957. Only compare runs on the same inputs.
The score command needs just the result file and checks the pinned
references, coverage and timing before scoring.

## Watch the measured Parakeet replay

With the seven [English recordings](../hex-compare/fixtures.py) available,
run `python scripts/speech/overlay/generate_replay.py`. Open
`build/overlay/hearth-replay.html` locally. It includes the audio and
the [measured Android events](../../../docs/benchmarks/2026-12-29-android-overlay/data/parakeet-live.json).
Pass the path of a new `combined.json` as a positional argument to
review a different run. The player replays text changes at the measured
times and performs no speech recognition or translation itself.

## Read the results

- `auto` uses the live delivery policy. `control` uses that same window and
  pause threshold with previews disabled. Compare the paired final texts
  to isolate any accuracy changes introduced by previews.
- `eager`, `responsive` and `patient` reproduce the earlier final-only
  presets. Add `--modes eager responsive standard control auto patient`
  to include the previous 4-second baseline. Use `--rounds 2` to reverse
  both mode and clip order on the second pass.
- Each clip starts a fresh verified model session. Its opening cost is
  separate. Wall times run from the start of the recording, including its
  initial silence. No artificial silence is appended. The last event can
  arrive before the recording ends, or be flushed by end of input.
- Only paced runs report median time to first nonempty text and first final.
  The `--fast` check throttles when the queue fills, so its elapsed times
  do not predict live delivery. Both modes compute final word errors over
  the same seven recordings. Revisable previews never count as final words.
- For clips starting with a draft, the runner compares the initial draft
  to its own final utterance and counts consecutive matching words from the
  start, ignoring punctuation and case. A stable draft can still be wrong.
  Fresh sessions reset the processor's cooldown between recordings.
- Output includes the public clips' transcripts and timings. The runner
  rejects missing clips, duplicate finals, stale drafts and unexpected
  native paths. It waits when the phone is warm and stops on severe heat.
