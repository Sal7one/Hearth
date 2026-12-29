# Android overlay speech replay

Run from the Hearth root with Python 3.11+. Four probes cover different parts of the overlay.
All use local models and public fixtures. The PCM probes feed 50 ms audio frames.
Timing stops before screen drawing. None measure microphone capture or display scanout.

| Script | Input | What it measures |
|---|---|---|
| `android_replay.py` | Seven English recordings | Parakeet 110M Q8 drafts, finals and word errors |
| `translation_replay.py` | Ten simulated English fragments, optionally the seven recordings | Sentence joining, translation revisions and committed history |
| `multilingual_replay.py` | FLEURS 1746 in English, Russian, Arabic, Spanish and Chinese | Nemotron language labels, first caption and first translation |
| `translation_matrix.py` | Three aligned reference sentences | Translator open, warmup, inference time and chrF2 by direction |

## Check saved results offline

These commands need no model files, APKs or device. They recompute the archived results.
The tests include synthetic failure cases for missing supported translations, wrong model
identities, mixed sessions and incomplete direction sets.

```sh
python -B -m unittest discover -s scripts/speech/overlay -p 'test_*.py'
data=docs/benchmarks/2026-12-29-android-overlay/data
python -B scripts/speech/overlay/android_replay.py --score "$data/events.jsonl"
python -B scripts/speech/overlay/translation_replay.py --score "$data/context-1.json"
python -B scripts/speech/overlay/translation_replay.py --score "$data/parakeet-live.json"
python -B scripts/speech/overlay/multilingual_replay.py --score "$data/nemotron-auto.json"
python -B scripts/speech/overlay/translation_matrix.py --score "$data/small100.json"
python -B scripts/speech/overlay/translation_matrix.py --score "$data/hy-mt2.json"
```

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
```

Use a fresh output directory for each run. The speech-only `--score` command uses the committed
[English references](../../../docs/benchmarks/2026-12-29-android-speech/data/bench-en.tsv)
and needs neither a connected device nor model files.

## Test translation separately and with speech

Pass the folder containing the four pinned [SMaLL-100 INT8 files](../../../common-jni/src/main/java/com/sal7one/common_jni/translation/Ct2Catalog.kt)
to `--ct2`. The script verifies them before staging and Android checks the
on-device copies. For an English-source specialist, also set `--model` and supply
that model's folder. The default test runs twice and reverses the order of
context on and off. It injects ten English fragments 900 ms apart into the
overlay controller, measures when each original is available, and checks
which translations reach history. The target is Spanish when supported,
otherwise Arabic for the English-to-Arabic specialists. The second pass starts
with context enabled. History writes stay in memory. This comparison uses
`simulated_finals` and invokes the controller's final handler through reflection.
`configure_ms` stops when setup returns. Only `open_and_warmup_ms` includes
the first translated line.

`--combined` adds the seven paced clips with real local speech and translation,
including drafts. `--passes 0 --combined` runs only this part. `--skip-stage`
reuses the private copy of the translator. After staging speech and SMaLL-100
above, compare the following runs with identical input.

```sh
python scripts/speech/overlay/translation_replay.py --serial "$ANDROID_SERIAL" --skip-stage --passes 0 --combined --injection-mode controller_start_production --out build/parakeet-fresh
python scripts/speech/overlay/translation_replay.py --serial "$ANDROID_SERIAL" --skip-stage --passes 0 --combined --injection-mode controller_start_production --warm-steady-state --out build/parakeet-reused
```

Both PCM translation runners default to `injected_pcm_historical` for comparison
with the archived reports. This opens speech first and injects a worker through
reflection. Its `cold_open_ms` measures the speech open only.
`controller_start_production` exercises controller startup and measures up
to its ready callback. Translator preparation can overlap speech loading.
The clip clock starts after this callback. Neither path clears the OS file cache.

With `--warm-steady-state`, production startup runs once per matching configuration.
Each nonterminal clip in a batch receives 1.6 seconds of trailing silence and a
bounded wait for history. Clear resets speech state before the next clip.
The last clip drains through Stop. Compare `objective_timing.by_session` to
separate the first clip from subsequent clips. Overall medians include both.
The top-level `cold_open_ms` is the first open. Row values record subsequent
opens or zero when a session is reused.

## Replay the five languages and compare translators

Prepare the [matched five-language pilot](../alternatives/corpus/README.md).
Run these checks before removing the two isolated test packages. The
`--skip-ct2` and `--skip-stage` options below assume the previous translation
test already staged SMaLL-100. The Android app verifies the weights again.

```sh
python scripts/speech/overlay/multilingual_replay.py --serial "$ANDROID_SERIAL" --nemo /path/to/nemotron.gguf --skip-ct2 --modes auto fixed --out build/overlay-languages
python scripts/speech/overlay/multilingual_replay.py --serial "$ANDROID_SERIAL" --skip-stage --modes auto --injection-mode controller_start_production --warm-steady-state --out build/nemotron-reused
python scripts/speech/overlay/translation_matrix.py --serial "$ANDROID_SERIAL" --skip-stage --out build/overlay-matrix
python scripts/speech/overlay/translation_matrix.py --serial "$ANDROID_SERIAL" --model hy-mt2-q4 --gguf /path/to/Hy-MT2-1.8B-Q4_K_M.gguf --out build/overlay-matrix-hy
python scripts/speech/overlay/translation_matrix.py --serial "$ANDROID_SERIAL" --model ct2-quickmt-en-ar --ct2 /path/to/ct2-quickmt-en-ar --out build/quickmt-en-ar
python scripts/speech/overlay/translation_matrix.py --serial "$ANDROID_SERIAL" --model ct2-melser-v67-en-es --ct2 /path/to/ct2-melser-v67-en-es --out build/melser-en-es
python scripts/speech/overlay/translation_matrix.py --serial "$ANDROID_SERIAL" --skip-stage --directions en:es en:ar --out build/small100-matched
python scripts/speech/overlay/translation_matrix.py --score build/overlay-matrix/matrix.json
python scripts/speech/overlay/translation_matrix.py --score build/overlay-matrix-hy/matrix.json
```

The speech run uses Nemotron 3.5 Q8 and FLEURS 1746 in each language.
Default runs open a fresh speech session per clip. Warm mode requires Auto and
production startup. English targets Spanish in its own session. Russian opens
an Auto-to-English session which Arabic, Spanish and Chinese reuse. Fixed
mode changes the source setting each time and cannot reuse the controller.
For Auto, the separate continuous test appends the five recordings in
one speech session with 1.5 seconds of silence between them. It runs as
fast as possible and checks language labels only.

The matrix exercises all 20 directions for SMaLL-100 and Hy-MT2, eight
English-paired directions for Riva, or a specialist's supported direction.
Use `--directions en:es en:ar` to select an ordered subset. Warmup uses the
first pair and a greeting in its source language. `--quick` limits the test
to sentence 1957. Compare identical directions, sentence sets and device settings.
The scorer checks the pinned references, coverage, timings and saved scores.
The five-language pilot has no Japanese references or Saudi dialect split.

New JSON results separate objective timing from pending human review.
The first target may be a draft. Paired lag measures the time from the first
visible source to the first target on the same clip. It includes scheduling.
Stage events record observed source changes, previews and translation
publications. The combined PCM replays also observe the sampler's eligibility
checks and bridge admissions. An unchanged hypothesis can be checked more
than once. An admission with no timing can mean the draft was superseded.
Completed drafts report queue and inference times directly from the worker.
Final timings use the controller's published metrics when available.
Archived reports and simulated finals cannot recover missing sampler events.
Translation revisions can appear before a final history write. Neither early
output nor high character overlap verifies that a translation preserves meaning.

After all runs, remove only the two disposable installs to clear their private weights.

```sh
adb uninstall com.sal7one.transiber.debug.test
adb uninstall com.sal7one.transiber.debug
```

## Watch the measured Parakeet replay

With the seven [English recordings](../hex-compare/fixtures.py) available,
run `python scripts/speech/overlay/generate_replay.py`. Open
`build/overlay/hearth-replay.html` locally. It includes the audio and
the [measured Android events](../../../docs/benchmarks/2026-12-29-android-overlay/data/parakeet-live.json).
Pass the path of a new `combined.json` as a positional argument to
review a different run. The player replays text changes at the measured
times and performs no speech recognition or translation itself.

## Read the speech-only results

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
