# Android screen translation benchmarks

## Galaxy replay

1. Save and open the offline [subtitle replay](../../scripts/benchmark/screen-reading-replay.html) in a browser. Choose English or Arabic. Use the same orientation and zoom for each run.
2. In Hearth, select **Screen translation → Websites & apps → Live subtitles**. Select the matching source language, translator and target. Draw the area around the outlined text box, leaving the counter outside it.
3. Open **⋯ → Performance → Reset timings**, close the panel and start the replay. It shows 24 different subtitles, each for 2.5 seconds.
4. At the end, open **Performance** and copy the selectable report. Compare **First draw** p50, p95 and the sample count together. Failed, interrupted and undrawn attempts are counted separately. Restart the overlay before testing another translator to start with a fresh translation cache.

The report groups the most recent 60 attempts by mode. Manual starts at the tap or area confirmation. Automatic starts after the page settles. Live starts when Android delivers the selected capture frame. First draw ends at the Android view draw callback. OCR worker time and time to the first translation result can overlap, and repeated text can use the translation cache. The report contains timings and model labels.

## Translation on the M4 Pro host

The Android CT2 session was run against its matching host JNI library with pinned model weights. The same 14 English-to-Arabic inputs included six FLEURS pairs, coffee instructions, short UI labels and subtitles with times and names. Both models warmed up on the set once. Ten measured repetitions alternated model order. chrF++ is the mean sentence score against one reference per input.

| Model | Median | p95 | Completed | chrF++ |
| --- | ---: | ---: | ---: | ---: |
| Jisr 50M INT8 | 30.6 ms | 53.9 ms | 140/140 | 61.3 |
| QuickMT EN→AR | 144.4 ms | 264.7 ms | 140/140 | 65.4 |

Jisr was faster on these inputs. It repeated “مرة أخرى” in “Try again,” and both models produced awkward wording for the paper-filter instruction. The model picker identifies INT8 and FP32 separately so the choice is explicit.

To reproduce with local pinned model directories, build the existing host CT2 runtime and Android `common-jni` and `hearth-core` class JARs. Pass those JARs plus Kotlin stdlib and coroutines in the classpath. The runner verifies each model’s files through the production adapter and includes the first output of each case in its report. [Host replay runner](../../scripts/benchmark/run_ct2_reading_replay.py)

```sh
python3 scripts/benchmark/run_ct2_reading_replay.py \
  --engine-library "$ct2_host_library" --classpath "$ct2_classpath" \
  --quickmt "$quickmt_model_dir" --jisr "$jisr_int8_model_dir"
```

## OCR resolution experiment on the same host

Pinned Paddle v5 detection and English/Arabic recognition ran with the Android two-thread configuration on four rendered subtitle frames. Each frame had 20 measured reads per configuration after warm-up. [Native replay driver](../../scripts/ocr/benchmark-paddle-native.cpp)

| Input | 960 p50 / p95 | 640 p50 / p95 |
| --- | ---: | ---: |
| English 1280 × 136 | 53.4 / 54.5 ms | 47.9 / 48.5 ms |
| English 1600 × 192 | 78.2 / 80.3 ms | 64.1 / 65.1 ms |
| Arabic 1280 × 136 | 38.2 / 39.3 ms | 32.2 / 32.8 ms |
| Arabic 1600 × 192 | 59.1 / 60.4 ms | 48.3 / 49.0 ms |

The four inputs preserved recognition tokens at 640. Small subtitles centered inside a larger crop lost text at 640. Screen capture keeps the 960 cap. The shipping Android changes wake the live reader when a frame arrives, keep frame pacing bounded and send the page crop’s ARGB pixels directly to OCR. Host timing does not establish Galaxy end-to-end latency.
