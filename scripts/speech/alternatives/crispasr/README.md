# CrispASR on Android ARM64

These two command-line runners link the CPU decoders from
[CrispASR](https://github.com/CrispStrobe/CrispASR/tree/aabd3aa3b0b40a48034de91737e7ec0c6f25cdbf)
and its [ggml revision](https://github.com/CrispStrobe/ggml/tree/abbef7995b463e47c98e96005504a583612fda0e).
They are isolated benchmark tools. Installing Hearth does not install them.

| Model and original author | Conversion by cstr | License | Bytes |
| --- | --- | --- | ---: |
| [Parakeet TDT-CTC 110M, NVIDIA](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m) | [Q8_0](https://huggingface.co/cstr/parakeet-tdt_ctc-110m-GGUF/tree/6432cc0f804c91dae1e8d4dacf27c02c3627a7e7) | CC BY 4.0 | 126,617,600 |
| [Phonon 2, Fermion Research](https://huggingface.co/FermionResearch/Phonon-2) | [Q8_0](https://huggingface.co/cstr/phonon2-GGUF/tree/3ed3e6ad6e7ce63affffeede37328ff756efaa2f) | CC BY 4.0 | 674,342,560 |
| [X-ASR, GilgameshWind](https://huggingface.co/GilgameshWind/X-ASR-zh-en) | [Q8_0](https://huggingface.co/cstr/x-asr-zh-en-GGUF/tree/acb1a95eac809719a2c86d1048471f96fc6444ad) | Apache 2.0 | 168,189,920 |

Keep the MIT licenses and third-party notices that the build copies beside
the executables. The model files are separate downloads. See
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) and
[Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0) for the model terms.

## Build

Use Python 3.11+, Git, curl, Android NDK 27.0.12077973, CMake and Ninja.
Set `ANDROID_NDK_HOME` to the NDK directory or pass `--ndk PATH`. From
the Hearth root, build the standard ARM64 binaries first.

```sh
python scripts/speech/alternatives/crispasr/build.py --fetch --models 110m phonon2 xasr
python scripts/speech/alternatives/crispasr/build.py --dotprod
```

The first command downloads the pinned source and three models (969 MB of
weights). Omit `--models` to compile only. The script checks model sizes,
SHA-256 digests, ELF alignment and dependencies. It never invokes ADB.
Under `build/alternatives/crispasr/`, choose `out-baseline/` for ARMv8-A or
`out/` for ARMv8.2-A CPUs with dot product and FP16 arithmetic. The optimized
binary has no automatic fallback. Both target Android API 28 or later.

## Compare

In a dedicated test directory on the phone, stage the executables, selected
GGUFs and [one language's clips and order file](../corpus/README.md).
Each row is a clip ID, a tab and the language. For warm measurements add a
duplicate first row and exclude its first result. Files must be canonical
mono PCM16 at 16 kHz under `wavs/<id>.wav`, each up to 60 seconds.

```sh
# English
./crispasr-bench parakeet-tdt_ctc-110m-q8_0.gguf 4 order.tsv tdt
./crispasr-bench parakeet-tdt_ctc-110m-q8_0.gguf 4 order.tsv ctc
./crispasr-bench phonon2-q8_0.gguf 4 order.tsv

# Mandarin (zh) or English (en), one language per process
./crispasr-xbench x-asr-zh-en-q8_0.gguf 4 order.tsv 480
```

CrispASR normally prefers CTC on this hybrid 110M model. The runner defaults
to TDT for comparison with Hearth. Report CTC separately. Phonon 2 has
only a TDT head. X-ASR accepts 160, 480 (default), 960 and 1920 ms encoder
chunks. It decodes Chinese and English with one model. The language field
selects the scoring corpus and does not force an X-ASR language.

Each process loads the model once and emits one tab-separated row per clip
with ID, decode milliseconds, CPU milliseconds, model load milliseconds,
process peak RSS in KiB and raw transcript. WAV loading and PCM conversion
are outside the timer. Report Mandarin character errors and English word
errors. The timer covers whole clips, including X-ASR's end flush. It cannot
measure time to a visible live caption.

Hearth's Parakeet and Phonon weight files differ from these conversions.
Compare complete configurations and keep these results separate from
same-weight engine speedups.
