# Comparing Hearth and OpenWhisper on Windows x64

Replay the **same model bytes and audio** with two local transcription adapters.
Hearth uses its production Kotlin/JNI file path. The other process imports
[OpenWhisper's TranscribeRecognizer](https://github.com/Knuckles92/OpenWhisper/blob/87d2dfb33bf2a405c84ec5f96388e32772580d65/services/local_asr/transcribe_engine.py)
and runs its actual [pinned Windows runtime](https://github.com/Knuckles92/OpenWhisper/blob/87d2dfb33bf2a405c84ec5f96388e32772580d65/services/local_asr/transcribe_windows_runtime.json).
Neither GUI opens. The two libraries share transcribe.cpp ancestry. The comparison
includes differences in native revision, compilation, bindings and result handling.

## Exploratory CPU check on 29 December 2026

On a Ryzen 7 7800X3D, **all 28 paired transcripts matched exactly** across
two models, seven English clips and two passes. Each pass covered 55.96 seconds
of speech with 140 reference words. [Per-clip timings and transcripts](windows-cpu.json)
include the native library and model digests.

| Q8 model | Hearth passes | OpenWhisper passes | Word edits per pass for both |
| --- | --- | --- | --- |
| Parakeet TDT-CTC 110M | 0.973 s, 1.155 s | 1.111 s, 1.004 s | 14 (10.00%) |
| Cohere Transcribe 2 Nano | 3.346 s, 2.961 s | 2.905 s, 2.691 s | 11 (7.86%) |

Gradle work was running on the same PC. Parakeet changed order between the
two passes. OpenWhisper finished sooner on Cohere in both passes. The sample
and shared host load make these timings exploratory. An earlier sweep including
Vulkan was interrupted under load and is excluded. No product settings changed.

## Reproduce

Use Python 3.12+, JDK 17+ and the [Windows runner prerequisites](../../hex-compare/windows/README.md).
Build Hearth's desktop application image and [CPU and Vulkan plugins](../../../../docs/desktop.md#rebuild-parakeet-and-the-windows-cohere-nano-q8-plugin).
For a CPU-only comparison add `--devices cpu`. Supply the [three Q8 files](../../../../docs/models/gguf-speech.md#verified-files)
and the [Hex model manifest](../../../../docs/benchmarks/2026-12-28-hex/data/hex-weights.json)
in `build/hex-match/models/hex` with the manifest named `manifest.json`.
Use the [fixture builder](../../hex-compare/fixtures.py) for the seven English
FLEURS clips in `build/hex-match/corpus`. The script checks against the
[published reference and audio hashes](../../../../docs/benchmarks/2026-12-28-hex/data/fleurs.tsv).

Run these commands from the Hearth repository root using a fresh output filename.

```powershell
$scripts = 'scripts/speech/alternatives/openwhisper'
$work = 'build/alternatives/openwhisper'
python -B "$scripts/compare.py" --out "$work/paired.jsonl" --models parakeet-110m cohere-nano-q8 --devices cpu --passes 1
python -B "$scripts/pack.py" "$work/paired.jsonl" "$work/paired.json"
```

Omit the model, device and pass switches for the full CPU and Vulkan sweep
including Parakeet Unified.

The first run downloads six pinned source and catalog files, the embedded
Python interpreter, transcribe_cpp wheel and native DLL bundle to the ignored
work directory. All inputs are SHA-256 checked. No packages are installed.
Add `--offline` for subsequent runs. Model weights are never fetched by this runner.

## How to read the measurements

- The two catalogs must agree on the model file's SHA-256. The test supplies
  the same 16 kHz mono PCM samples, requests English, and uses each library's
  default transcript style. It skips app-level audio capture, text cleanup,
  translation and display. These measurements cannot establish subtitle delay.
- Both request four threads. OpenWhisper normally lets the runtime choose.
  Its recognizer is unchanged but the test worker recreates its session with
  four threads before warm-up. Both runs reject a device mismatch.
- One block runs Hearth then OpenWhisper. The second reverses both the adapter
  order and the clip order. Each fresh process primes the first clip, then all
  seven clips to warm the individual Vulkan shapes. It measures three further
  passes by default. The raw JSONL records the model-open and warm-up times
  separately. Model-open boundaries differ, including a second session creation
  in the Python worker, so avoid comparing those as app startup times.
- The [shared scorer](../../hex-compare/score.py) sums the seven per-clip median
  decode times. Its summary includes every round's word errors and total time.
  The compact JSON preserves timings in run order and exact transcripts. A single
  string in a clip means all its measured runs returned identical text. Inspect
  the spread and repeat on a quiet machine before ranking close results.

## Sources

[OpenWhisper](https://github.com/Knuckles92/OpenWhisper/tree/87d2dfb33bf2a405c84ec5f96388e32772580d65)
is MIT licensed. [transcribe.cpp 0.6.0](https://github.com/handy-computer/transcribe.cpp/releases/tag/v0.6.0)
ships its notices in the runtime archive. The [FLEURS subset](../../../../app/src/main/assets/benchmark/LICENSE.txt)
is credited to Conneau et al. and distributed under CC BY 4.0. Follow each
model's own license. This directory contains no external executables or weights.
