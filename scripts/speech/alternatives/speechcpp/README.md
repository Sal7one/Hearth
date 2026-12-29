# speech.cpp on Android

This standalone ARM64 runner compares [speech.cpp](https://github.com/nyosegawa/speech.cpp/tree/94dd8f5fa0d622f88068a090306c3a88553d2dce)
and its [ggml fork](https://github.com/nyosegawa/ggml/tree/2e0321200c448d94b3528ff69e432125967a8430)
with the [Hearth runner](../../hex-compare/android/README.md). Both upstreams
use MIT licenses. Keep the two license files with any copy of the binary.
Model weights have their own terms. The runner links the upstream C API and
its CPU backend statically and does not change the Hearth app.

## Build

From the Hearth repository root with Git, Python 3.11+, Android NDK
27.0.12077973 and CMake 3.22.1 with Ninja installed in the SDK, run

```sh
python scripts/speech/alternatives/speechcpp/build.py --ndk "$ANDROID_NDK_HOME"
```

The build checks both revisions and writes `speechcpp-bench`, its build
record and notices to `build/alternatives/speechcpp/out/`. Use `--offline`
after fetching once. The default targets ARMv8.2 with dot product and FP16.
Use `--generic` for a separate ARMv8.0 build in `out-armv8/`. All builds
target Android API 28 or later.

### Optional I8MM experiment

This runner uses speech.cpp model exports. To reproduce Hearth’s automatic
CPU selection with its own GGUF files, use the
[production comparison](../../../../docs/benchmarks/2026-12-29-production-i8mm/README.md)
and [verify the libraries in the APK](../../i8mm/PACKAGING.md).

For phones that also support ARM integer matrix multiplication, build the
experimental runner in `out-i8mm/` with

```sh
python scripts/speech/alternatives/speechcpp/build.py --ndk "$ANDROID_NDK_HOME" --offline --i8mm-repack
```

The script generates a variant of the pinned model loader in the build
directory. It selects ggml's packed CPU buffer for Q8_0 encoder projections
in Cohere Transcribe and FastConformer. It leaves the upstream checkout,
the default binary and the weights on disk untouched. A packed tensor must
fit in a single loader write. This path uses a private ggml interface, so
review the filter and kernel selection when updating the pins.

Copy this executable as `speechcpp-i8mm-bench` and run the same commands
below with that name. Check stderr for `cpu=I8MM repacked_tensors=` and a
positive count on each model. Compare the transcripts, time and peak memory
against the default build on the same phone. Report load time separately
because the packing happens once per model load.

## Compare

Get the two [speech.cpp checkpoints](../speechcpp-models/README.md) and
verify the SHA-256 values. Use their own file names. The model exports
differ from Hearth's. Treat the times as a comparison of complete systems.

Place the executable, weights, `order.tsv` and the `wavs/` folder together
in a dedicated test directory on an authorized phone. Use the same
[recordings](../../hex-compare/README.md) for each runner. Each TSV row
contains a clip ID without extension, a tab and the spoken language code.
Use one language per process, e.g. `en`, and prefix the measured rows with
one extra copy of the first row for warm-up. Each `wavs/<id>.wav` must have
a canonical 44-byte header, mono PCM16 at 16 kHz and at most 60 s of audio.

In the device shell, from the test directory, run

```sh
chmod +x speechcpp-bench
./speechcpp-bench cohere-transcribe-456M-v2.0-Q8_0.gguf 4 order.tsv
./speechcpp-bench nemotron-3.5-asr-streaming-0.6B-Q8_0.gguf 4 order.tsv
HEARTH_CHUNK_MS=1120 ./speechcpp-bench nemotron-3.5-asr-streaming-0.6B-Q8_0.gguf 4 order.tsv
```

The runner loads the model once, creates a fresh request for every row and
requires a completed transcript. Cohere receives the full clip in verbatim
mode. Nemotron receives 100 ms blocks through the incremental API and uses
320 ms internal chunks by default. Report other chunk sizes separately.
Audio is fed as fast as the CPU can process it. This measures decoding
throughput. Live subtitle delay needs a separate real-time replay.

Standard error records the revision, library version, actual device, model
architecture, language, requested and effective threads, and chunk size.
Standard output contains ID, wall ms, process CPU ms, model load ms, process
peak RSS in KiB and final text, tab-separated. Loading and WAV conversion
are outside decode time. Exclude only the warm-up row and retain empty
transcripts when scoring. A nonzero exit invalidates the pass.
