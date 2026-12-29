# Marmalade on Android

Run [Marmalade's speed benchmark](https://github.com/maxwhipw/marmalade-stt-android/tree/a180aafe8a114ff1e2cd19ffee6657467457cd36/tools/speed-bench)
on Hearth's seven gain-adjusted English recordings or one language of a FLEURS pilot.
All downloads, audio, the separate debug app and results stay in
`build/alternatives/marmalade/`. This comparison adds no dependency to Hearth.

| Engine ID | Model export | Download | Model license |
|---|---|---:|---|
| `cohere-transcribe-2-nano` | v24 ONNX, 4/8-bit encoder and 8-bit decoder | 420 MB | Apache-2.0 |
| `parakeet-tdt-110m-en` | v9 INT8 ORT | 137 MB | CC-BY-4.0 |
| `nemotron-3-5-streaming-1120ms` | v10 INT8 ORT, 1.12-second chunks | 682 MB | OpenMDW-1.1 |

[Maxwell Warren's Marmalade v1.3.1](https://github.com/maxwhipw/marmalade-stt-android/tree/a180aafe8a114ff1e2cd19ffee6657467457cd36)
is Apache-2.0. See its [notices](https://github.com/maxwhipw/marmalade-stt-android/blob/a180aafe8a114ff1e2cd19ffee6657467457cd36/NOTICE.md)
for component licenses. [files.json](files.json) pins URLs, sizes and SHA-256 digests
from the upstream engine catalog and release list. The downloads remain separate from
this repository.

## Build

From Hearth's root, use Python 3.11+, Git, curl, JDK 21, Gradle 8.11.1 and the
Android SDK with API 36, platform-tools and NDK 27.0.12077973. Set `ANDROID_HOME`.
To try one engine, supply just that ID to `fetch.py` and `run.py --engines`.

```sh
python -B scripts/speech/alternatives/marmalade/prepare.py
python -B scripts/speech/alternatives/marmalade/fetch.py cohere-transcribe-2-nano parakeet-tdt-110m-en nemotron-3-5-streaming-1120ms
gradle -p build/alternatives/marmalade/src --max-workers=3 -PabiFilters=arm64-v8a "-PdebugIdSuffix=.hearthbench" :app:assembleFdroidDebug
```

On Unix the upstream `./gradlew` in `build/alternatives/marmalade/src` can replace
`gradle -p build/alternatives/marmalade/src`. The scripts pin both the app and its
UI submodule. They extract the two Marmalade JNI libraries from the SHA-256-checked
release APK and keep the upstream benchmark implementation and Gradle dependency
verification. Before installation, the runner compares all six native libraries
against the release byte for byte.

The isolated debug package `app.marmalade.stt.hearthbench` exposes the benchmark
service to callers with Android's DUMP permission. The build strips the keyboard,
launcher, preview activities, microphone and network permissions. Do not distribute
this debug build or install it over another package.

## Measure

Use an authorized ARM64 device on Android 9 or newer, plugged in with at least 30%
battery. Allow about 2.5 GB free during staging of all models. Replace SERIAL with
the device ID. Use `--adb PATH` if adb is outside PATH.

```sh
python -B scripts/speech/alternatives/marmalade/run.py --serial SERIAL --install --stage --screen-on --threads 4 --repeats 2
```

Use `--stage-only` to stop after setup. Omit `--install --stage` on subsequent runs
with the same models. The runner refuses to overwrite a package and checks that the
installed APK matches the local build. It verifies WAV hashes after copying. The app
verifies model hashes during installation. The screen may stay on with `--screen-on`.

For example, rerun just Nano with worker spinning disabled and thread pinning enabled.

```sh
python -B scripts/speech/alternatives/marmalade/run.py --serial SERIAL --screen-on --engines cohere-transcribe-2-nano --tuning cpu-nospin-pin
```

The other CPU presets are `cpu` (default), `cpu-pin` and `cpu-nospin`. To use a
prepared pilot, add `--manifest build/alternatives/corpus/pilot/es/manifest.tsv`.
Nano accepts Spanish, Arabic, Chinese and English. Parakeet 110M accepts English.
For Nemotron, Marmalade offers Arabic, Hindi and Vietnamese hints. English falls
back to language detection. The runner records the actual hint separately.

## Read the results

Raw reports and scorer-ready rows are in `reports/<timestamp>.json` and `.jsonl`
under the benchmark directory. Match the manifest to the one used for the run.

```sh
python scripts/speech/hex-compare/score.py build/alternatives/marmalade/corpus/manifest.tsv build/alternatives/marmalade/reports/TIMESTAMP.jsonl --verify-wavs
```

Each model loads once per turn, warms up on the first clip and then decodes each
clip repeatedly. The queue shuffles engines and allows 60 seconds between turns.
Marmalade retries disturbed turns once. The runner requires a complete undisturbed
turn for every requested engine. Raw JSON preserves retries, thermal data, load
time and process peak RSS. Add `--sessions` for a separate paced replay in raw JSON.

**Timing starts after splitting the audio into utterances.** Model load, warmup
and speech segmentation are excluded. Compare text on identical recordings.
Different weights, quantization, language hints and preprocessing can change both
accuracy and time. Report this as an engine-and-model comparison. For a runtime
speedup claim, match weights and timing boundaries separately.

The JSONL `executable_sha256` identifies the debug APK. `model_sha256` hashes the
UTF-8 Python `json.dumps` representation of the filename-to-SHA-256 mapping with
`sort_keys=True`. For cleanup after saving reports, uninstall only the test package
with `adb -s SERIAL uninstall app.marmalade.stt.hearthbench`.
