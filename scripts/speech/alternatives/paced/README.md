# Timed Android speech replay

Measure when the [native speech session](../../../../common-jni/src/main/cpp/speech/speech_session.cpp)
returns transcript events as audio arrives. This runner has no microphone,
translation, renderer or network stage. Measuring visible caption delay
requires additional timestamps inside the app.

## Build and run

From the repository root, build the ARM64 Android 9+ executable with NDK
27.0.12077973. A separate Linux smoke test exercises timing, result handling,
silence, reset and invalid inputs with a synthetic slow backend.

```sh
python3 scripts/speech/alternatives/paced/build.py --ndk "$ANDROID_NDK_HOME"
python3 scripts/speech/alternatives/paced/smoke.py  # Linux C++17 host
```

Put `build/alternatives/paced/pacedbench` in the same device test directory as
the [Android comparator](../../hex-compare/android/README.md). Use the build's
`libc++_shared.so`, CPU backend libraries and verified model files. Testing
tstt also requires `libhearth_tstt.so` with the matching revision. Keep each
runner's stdout separate and capture stderr for errors.

Provide a UTF-8 `order.tsv` of `id<TAB>language` rows, no header, one language
per run. The corresponding `wavs/<id>.wav` files must use 16 kHz mono PCM16
with a canonical 44-byte WAV header, up to 60 seconds. Each row is replayed
once, including repeats. To measure warm latency, repeat the first clip and
exclude only the first row from scoring. Keep a record of the command, model
and library hashes alongside each report.

Run on the device from the staged directory.

```sh
export LD_LIBRARY_PATH=.
chmod 700 pacedbench
./pacedbench parakeet parakeet-tdt_ctc-110m-Q8_0.gguf 4 order.tsv 12000 800 > hearth.jsonl
./pacedbench tstt accurate.q8.tstt 4 order.tsv 12000 800 > tstt.jsonl
./pacedbench cohere_v2 cohere-transcribe-2.0-nano-Q8_0.gguf 4 order.tsv 12000 800 > nano.jsonl
./pacedbench nemotron_3_5 nemotron.gguf 4 order.tsv 12000 800 > nemo.jsonl
```

Arguments after the model are requested threads (1–8), order file, maximum
utterance window (4000 or 12000 ms) and extra trailing silence (0–2000 ms in
20 ms steps). Nemotron manages its own threads and uses right context 3.
Use 800 ms to allow a 600 ms pause to close an utterance. Use 0 to test
immediate end-of-file finalization. Compare like settings. A new process
loads one model, then finishes and resets the session between clips.

## Reading the JSONL

- `audio_ms` excludes injected silence. `elapsed_ms` covers the entire replay
  including that silence and the finish call. `load_ms` is the one-time
  session creation cost repeated on every row.
- Audio arrives in 20 ms frames on an absolute monotonic schedule. A frame
  becomes available when its last sample arrives. If inference blocks, every
  overdue frame is delivered in order. `max_backlog_ms` measures peak frame
  submission lateness. `late_frames` counts submissions at least 20 ms late.
  `max_push_ms` measures the longest native push and `finish_ms` the final drain.
- Each event includes its arrival time `at_ms` from clip start and its
  `lag_ms` relative to the backend's `audio_end_samples / 16`. The audio
  boundary can include silence. It is distinct from the last spoken word.
  `on_finish` identifies events obtained by flushing the session.
- `first_event_ms` includes empty events. `first_text_ms`, `first_final_ms`
  and `last_final_ms` count only nonblank text. Their corresponding
  `*_lag_ms` fields use the same audio boundary formula. Missing timestamps
  are null. `text` joins nonblank final events in order.
- Treat a nonzero exit as an incomplete comparison. Keep silent clips,
  empty results and slow runs visible in any published summary.
