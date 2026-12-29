# Nemotron 3.5 Q8 on Android ARM64

Run `python -B scripts/speech/i8mm/nemo/build.py` from the Hearth root with
Python 3.10+, Git, Ninja, CMake 3.26+ and NDK 27.0.12077973. Set
`ANDROID_NDK_HOME` or install that NDK under `ANDROID_HOME/ndk`. The default
parallelism is four jobs. Set `HEARTH_BUILD_JOBS` to change it.

The build uses Hearth's pinned [NeMo-Speech.cpp](https://github.com/NVIDIA/NeMo-Speech.cpp)
revision, its ggml submodule and Hearth's pinned SentencePiece. To build offline,
point `HEARTH_NEMO_SOURCE` at the matching Git checkout with ggml initialized and
`HEARTH_SENTENCEPIECE_SOURCE` at the matching clean SentencePiece checkout.
The recipe applies its loader changes to a private copy and keeps the original
weights, backend ABI and fallback runtimes unchanged. The two outputs under
`build/i8mm/nemo/` are `libhearth_nemotron_i8mm_q8.so` and `metadata.json`.
The shared [staging script](../stage.py) checks the binaries and source pins.

## What gets packed

In the 24-layer Nemotron 3.5 0.6B Q8 model, each layer has four feed-forward
matrices, two pointwise convolutions and three attention projections (fused
QKV, output and positional). The loader allocates those 216 matrices in ggml's
`CPU_REPACK` buffer. It checks for compatible 2-D Q8_0 shapes and an assigned
kernel on each matrix. With `armv8.2-a+dotprod+i8mm`, the pinned ggml chooses
its 4×8 Q8_0 kernel. Callers must check CPU features **before loading** this
library. The usual Android CPU backend remains available for other devices.

The GGUF stores Q, K and V separately. The loader joins them in order in one
temporary buffer (3,342,336 bytes for this model) because ggml must receive
the entire matrix in a single write. Each session owns its packed buffers.
The graph arena, depthwise kernels, caches, decoder, endpointing and streaming
API remain on the existing NeMo path. No extra model download is needed.

This variant prepares the encoder when the first stream opens, after applying
the requested right context. That gives Hearth a chance to fall back to its
existing backend for unsupported models before audio arrives. The original
backend defers this setup until the first chunk. For a cold-start comparison,
include both opening the stream and getting the first transcript. Time later
utterances separately.

When updating NeMo, review the tensor names, ggml's repack API, shapes and
full-write requirement. Recheck actual device transcripts and latency for the
updated engine. An instruction count alone cannot establish a speedup.
