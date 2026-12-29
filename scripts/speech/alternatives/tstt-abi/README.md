# tstt through Hearth's Android speech interface

The [native adapter](../../../../common-jni/src/main/cpp/speech/tstt/)
runs on ARM64 Android CPUs. Hearth buffers 16 kHz mono speech and returns
final text on a pause, at the configured window limit or when input ends.
It does not stream individual words. Each session owns a model and worker
pool. Resetting a session discards queued text and audio and keeps the model loaded.

## Rebuild

Run from the repository root with Python 3.11+ and Android NDK 27.0.12077973.

```sh
python scripts/speech/alternatives/tstt-abi/build.py --ndk "$ANDROID_NDK_HOME"
python scripts/speech/alternatives/tstt/fetch.py tiny accurate cohere_nano
```

The first command builds the pinned engine and adapter. It checks the sole
ABI export and 16 KiB page alignment, then prints the library SHA-256.
The output directory `build/alternatives/tstt-abi/` contains
`libhearth_tstt.so` and the engine license. The second command verifies
the weights and their notices. See [model licenses](../tstt/README.md#models).
Follow the [packaging checks](PACKAGING.md) to compare the rebuilt library
against the one shipped with Hearth.

Hearth and Bench check the filename, byte length and SHA-256 at session
creation. Keep the original names `tiny.q8.tstt`, `accurate.q8.tstt` and
`cohere_nano.q8.tstt`. Select English for Tiny and Accurate. Cohere needs
an explicit supported language. [Cohere Q4](../tstt-cohere/README.md) is
an experiment outside the app catalog.

## Verify

On Linux, after the build and model download, run the adapter directly
against the bundled English FLEURS clip. Pass only verified local weights.

```sh
CC=clang CXX=clang++ SANITIZE=1 bash scripts/speech/alternatives/tstt-abi/test.sh \
  build/alternatives/tstt/models/{tiny,accurate,cohere_nano}.q8.tstt
```

This checks the transcript, pause and explicit finish paths, reset, silence
and invalid inputs. A bad-header message is expected when the test passes
a WAV as the model. Omit `SANITIZE=1` to run without AddressSanitizer and UBSan.

For the [Android integration test](android_smoke.py), check local inputs
with `python scripts/speech/alternatives/tstt-abi/android_smoke.py --check-only`.
With the ARM64 common-jni test APK installed, replace `--check-only` with
`--serial SERIAL` to run the test on a device.

For phone timings, stage the [Android comparator and inputs](../../hex-compare/android/README.md)
with the library and one verified model. Run in that directory on the device.

```sh
LD_LIBRARY_PATH=. HEARTH_WINDOW_MS=12000 ./hearthbench tstt accurate.q8.tstt 4 order.tsv
```

This uses Hearth's registry and segmentation. Record the window length
when comparing results against the [whole-clip runner](../tstt/README.md#run).
Neither command measures the time until a caption appears on screen.
