# GigaAM and Canary on Android ARM64

Use this standalone comparator to test two Russian recognizers and a
multilingual model against Hearth on the same recordings. It builds the
[transcribe.cpp revision used for Hearth's Android Parakeet](https://github.com/anomalyco/transcribe.cpp/tree/60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19)
with the upstream model families enabled. The benchmark and its native
adapter run outside the APK. These models are not in the app's model picker.

## Models and attribution

| Flag | Model | Spoken language | Verified file length | License |
| --- | --- | --- | ---: | --- |
| `ctc` | [GigaAM v3 E2E CTC](https://huggingface.co/handy-computer/gigaam-v3-e2e-ctc-gguf/tree/59717de63d50dd9dd93b3249da6ad3f2f1c4ad6b) | Russian | 272,151,136 | MIT |
| `rnnt` | [GigaAM v3 E2E RNN-T](https://huggingface.co/handy-computer/gigaam-v3-e2e-rnnt-gguf/tree/3efd5b39882ceadca5570a8fb9fa1a2c801d6d6d) | Russian | 273,724,832 | MIT |
| `canary` | [Canary 180M Flash](https://huggingface.co/handy-computer/canary-180m-flash-gguf/tree/8b01fc77ac169a0a05c5c0332bbfe54acf65c26f) | Spanish, English, German, French | 218,447,648 | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |

The original [GigaAM v3](https://huggingface.co/ai-sage/GigaAM-v3) models
are by Salute Developers. [Canary 180M Flash](https://huggingface.co/nvidia/canary-180m-flash)
is by NVIDIA. The handy-computer project converted and quantized these
checkpoints to Q8_0 GGUF. Hearth downloads the exports unchanged.
[models.py](models.py) pins each file by revision, length and SHA-256.
Keep the weights separate from Git and the app.

## Build and run

Use Python 3.11+, the Android SDK with CMake 3.22.1, NDK 27.0.12077973
and `tar`. Set `ANDROID_NDK_HOME` to the NDK directory. Run from the Hearth root.

```sh
python -B scripts/speech/alternatives/gigaam/build.py
python -B scripts/speech/alternatives/gigaam/build.py --dotprod
python -B scripts/speech/alternatives/gigaam/models.py ctc canary rnnt
python -B scripts/speech/alternatives/gigaam/models.py --verify-only ctc canary rnnt
```

The native build reuses the [pinned Android source archive](../../parakeet/android_core.py).
With a local copy, pass `--archive build/hex-match/android-hex/tcpp-60bed89.tar.gz`.
The build verifies the archive before extraction. The output in
`build/alternatives/gigaam` includes the MIT notices for transcribe.cpp,
ggml, miniz and Silero VAD. Retain the notices with any distributed binaries.

Stage a binary, a verified model from `models/`, the `wavs/` directory
and `order.tsv` from a [pilot set](../corpus/README.md) together in a
dedicated device test folder under `/data/local/tmp`. Follow the
[Hearth comparator input format](../../hex-compare/android/README.md#inputs).
Use one language per process, with `ru` for GigaAM and `es`, `en`, `de` or
`fr` for Canary. The [Android runner](../android.py) handles warm-up and
scoring inputs for `giga-ctc`, `giga-rnnt`, `canary` and their `-dot` variants.
For manual runs repeat the first row and exclude the initial warm-up from
scoring. These examples use each language's own device test folder.

```sh
# Russian
chmod +x gigabench gigabench-dotprod
./gigabench gigaam-v3-e2e-ctc-Q8_0.gguf 4 order.tsv
./gigabench-dotprod gigaam-v3-e2e-rnnt-Q8_0.gguf 4 order.tsv

# Spanish
chmod +x gigabench-dotprod
./gigabench-dotprod canary-180m-flash-Q8_0.gguf 4 order.tsv
```

Use `gigabench` for generic ARM64. `gigabench-dotprod` targets ARMv8.2
with dot-product and FP16 arithmetic and requires a compatible processor.
Run the **same** model and clip order through both binaries for a CPU
optimization comparison.

The six TSV fields are clip ID, elapsed decode ms, CPU ms, model load ms,
peak process RSS in KiB and transcript. The model loads once per process.
Each measurement covers a whole-clip transcription with an explicit language
hint. It excludes WAV reading and conversion. Keep these results separate
from windowed and paced caption benchmarks. Cross-model differences measure
the complete configurations, including model and tokenizer changes.

## Test the native speech adapter

The same build produces `libhearth_gigacanary.so` or
`libhearth_gigacanary_dotprod.so` and the `gigasmoke` test executable.
Both libraries use the [Hearth speech ABI](../../../../common-jni/src/main/cpp/speech/backend_abi.h)
with ID `gigacanary`. Pass a verified GGUF file as `model`, an explicit
language, `cpu` acceleration and 1 to 8 threads. Feed normalized mono
16 kHz floats, drain results after each push and call `finish` to flush.
Reset between recordings and after a decode error. Hearth's
[utterance segmenter](../../../../common-jni/src/main/cpp/speech/utterance_segmenter.h)
triggers a final on silence or at the configured duration limit. This path
does not produce partial captions, speaker labels or word timestamps.

Copy the appropriate library and test executable into each device test
folder. The last argument is the pilot WAV ID without `.wav`.

```sh
# Russian
chmod +x gigasmoke
./gigasmoke ./libhearth_gigacanary.so gigaam-v3-e2e-ctc-Q8_0.gguf ru fleurs-ru-1746
./gigasmoke ./libhearth_gigacanary_dotprod.so gigaam-v3-e2e-rnnt-Q8_0.gguf ru fleurs-ru-1746

# Spanish
chmod +x gigasmoke
./gigasmoke ./libhearth_gigacanary.so canary-180m-flash-Q8_0.gguf es fleurs-es-1746
```

The test loads the shared library, checks its ABI and revision, then pushes
20 ms frames. It checks final results on finish and silence, increasing
audio positions, silence after reset, repeatability and rejected invalid
requests. It scales quiet clips for endpoint testing. Use `gigabench` on
the original waveform for timing and accuracy.

For a Windows functional check, prepare the
[Windows CPU archives](../../hex-compare/bridge/README.md), all three
models and the Russian, Spanish and English pilot sets. Run
`./scripts/speech/alternatives/gigaam/host-smoke.ps1` from x64 Developer
PowerShell. This checks the same adapter against the separate Windows
transcribe.cpp revision `e5570b1`. Android needs its own device run.
