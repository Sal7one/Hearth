# tstt on Android ARM64

Compare SPE Labs' C99 decoder on the same recordings as Hearth. This is an
offline, whole-utterance benchmark. It measures decoding time and transcript
quality. It cannot measure the delay to a visible subtitle.

## Reproduce the build

Use Python 3.11+, Git and the Android NDK. From the Hearth repository root,
set `ANDROID_NDK_HOME` to NDK 27.0.12077973 or use `--ndk PATH`.

```sh
python scripts/speech/alternatives/tstt/build.py
python scripts/speech/alternatives/tstt/fetch.py accurate tiny
python scripts/speech/alternatives/tstt/fetch.py cohere_nano
```

The build checks out [tstt at 25a4f66](https://github.com/spelabs-ai/tstt/tree/25a4f6602c93e3d04a7bf45077aecb45f444cc42)
under `build/alternatives/tstt/src` and checks the revision and source status.
It compiles the upstream code unchanged. The library uses the ARMv8.0
baseline with separate NEON, dot product and dot product + FP16 kernel
tables. Upstream checks CPU features at runtime. The build enables Cohere
and omits the Whisper, web server and WAV reader code. The runner validates
the same canonical PCM input as Hearth.

The outputs in `build/alternatives/tstt/` are the position-independent static
library `libtstt.a`, the ARM64 API 28 executable `tsttbench` with 16 KB page
alignment and `tstt-LICENSE.txt`. Use `--library-only` if linking another
adapter against the archive. Link with libm and include `src/src/tstt.h`.
SPE Labs licenses the [engine under MIT](https://github.com/spelabs-ai/tstt/blob/25a4f6602c93e3d04a7bf45077aecb45f444cc42/LICENSE).
Keep the notice with distributed binaries.

## Models

The downloader verifies lengths and SHA-256 digests for the selected
[v0.5.0 release files](https://github.com/spelabs-ai/tstt/releases/tag/v0.5.0)
and accompanying notices in `build/alternatives/tstt/models/`.

| Filename | Original model | Bytes | Model license |
| --- | --- | ---: | --- |
| `accurate.q8.tstt` | [NVIDIA Parakeet 110M](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m), greedy TDT | 116,518,407 | CC BY 4.0 |
| `tiny.q8.tstt` | [NVIDIA Conformer CTC Small](https://huggingface.co/nvidia/stt_en_conformer_ctc_small), English | 13,939,686 | CC BY 4.0 |
| `cohere_nano.q8.tstt` | [Cohere Transcribe 2 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano), verbatim | 445,565,308 | Apache 2.0 |

SPE Labs converted and quantized these weights. Preserve `MODELS-LICENSE.txt`
and comply with the model license if redistributing them. See the separate
[Cohere Nano Q4 recipe](../tstt-cohere/README.md) for the smaller export.
The default loader expands the grouped Q4 matrices to INT8 at load time.
Measure memory separately from download size.
Treat a GGUF versus tstt result as a comparison of complete configurations.
Even at the same bit depth these exports have different weights and layouts.

## Run

Follow the [Android runner instructions](../../hex-compare/android/README.md#inputs).
Stage the executable, the verified model, `wavs/` and `order.tsv` in an
isolated directory on an authorized phone. Use one spoken language per
process. Use English for both NVIDIA files. Each row contains a clip ID and
language separated by a tab. Repeat the first clip once for warm-up and
exclude only the warm-up row when scoring. Run on the device from that directory.

```sh
chmod +x tsttbench
./tsttbench accurate.q8.tstt 4 order.tsv
./tsttbench tiny.q8.tstt 4 order.tsv
./tsttbench cohere_nano.q8.tstt 4 order.tsv
```

Each invocation loads the model once. Standard error records the engine
revision, selected kernels and threads. Standard output has six tab-separated
fields per row in the same order as `hearthbench` — ID, elapsed decode ms,
process CPU ms, load ms including thread setup, process peak RSS in KiB and
final text. Input conversion is outside the timer. The first pass can incur
memory-mapped page faults. Peak RSS accumulates across clips per process.
Use a fresh process per configuration. Treat nonzero exits as failed runs.
