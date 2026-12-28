# Running the Hex decode benchmark

The [Hex benchmark](https://github.com/anomalyco/hex/blob/02da46dba7b7e4ce07b0882f9e2329590b09a983/android/benchmark/native.cpp)
loads one model, reads mono 16 kHz PCM16 WAVs in manifest order, and times
each decode after bringing the samples into memory. Its 44-byte WAV header
and 60-second input limit apply on both platforms. Keyboard capture, live
subtitle rendering, endpoint detection and language translation fall outside
this measurement.

Run from the Hearth checkout with Python 3.11+ and a clean staging directory.
Use the following commands to pin Hex if you have yet to clone it.

```sh
git clone --no-checkout https://github.com/anomalyco/hex.git build/hex-match/hex
git -C build/hex-match/hex checkout --detach 02da46dba7b7e4ce07b0882f9e2329590b09a983
```

## Android arm64

Install Android SDK CMake 3.22.1 and an NDK in the SDK's `ndk` directory.
The comparison used NDK 27.0.12077973 for both apps. Hex's Gradle project
specifies 27.2.12479018. You also need Git, tar and GNU patch. The following
PowerShell command downloads the two source archives pinned by
[Hex's Android build](https://github.com/anomalyco/hex/blob/02da46dba7b7e4ce07b0882f9e2329590b09a983/android/app/src/main/cpp/CMakeLists.txt),
checks SHA-256 and applies Hex's patches.

```powershell
python scripts/speech/hex-compare/hex/build.py android --ndk "$env:ANDROID_NDK_HOME"
```

Find both executables under `build/hex-match/android-hex`. Follow the
[Android comparator instructions](../android/README.md) for corpus setup
and phone staging. From the corpus directory on the phone, the direct
commands are

```sh
./englishbench parakeet-tdt_ctc-110m-Q8_0.gguf 4 order.tsv
HEX_APP=1 ./whisperbench ggml-small-q5_1.bin 4 order.tsv
```

The first command uses Hex's optional English model and Parakeet-only
`transcribe.cpp` build at `60bed89`. The second uses the multilingual
Whisper Small Q5_1 model with Hex's decoder settings and patched
`whisper.cpp` at `d1be6fd`. They run on baseline ARMv8-A with OpenMP
disabled. Use the [phone harness](../phone.py) for matched runs.

## Windows x64 CPU

Use the x64 MSVC Developer PowerShell and build the [bridge's static CPU
libraries](../bridge/) under `build/hex-match/tcpp/win-cpu` first. The
Windows comparison links the same AVX2 libraries on both sides, pinned
to [Hex Desktop's runtime revision](https://github.com/anomalyco/hex/blob/02da46dba7b7e4ce07b0882f9e2329590b09a983/Cargo.toml#L60).
The Windows port compiles Hex's unchanged Android benchmark with a small
[compatibility header](winshim/sys/resource.h) for wall time, process
CPU time and peak working set. This isolates whole-clip CPU decoding.
The Windows Hex app's Vulkan and streaming paths require separate tests.

Stage the model files and SHA-256 manifest under `build/hex-match/models/hex`.
The three corpora are read from `corpus`, `hex-corpus` and
`hex-corpus/vocabulary` beneath `build/hex-match`. Each needs `manifest.tsv`
and a sibling `wavs` directory.

```powershell
python scripts/speech/hex-compare/hex/build.py windows
python scripts/speech/hex-compare/hex/run.py
python scripts/speech/hex-compare/score.py build/hex-match/corpus/manifest.tsv build/hex-match/results/win_native.jsonl --verify-wavs
```

The default uses four CPU threads. Each suite and model gets one process.
Run zero repeats the first clip as warmup. Three full forward passes follow
for FLEURS and the JFK recording, and one for the English vocabulary set
with Parakeet 110M. The native transcribe.cpp path sends no language hint.
The JSONL files under `build/hex-match/results` retain the warmup, load
time and peak working set. Use `--results` with a fresh directory for
another run. The scorer excludes warmup and sums median times per clip.
