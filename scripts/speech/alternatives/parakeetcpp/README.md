# Parakeet.cpp on Android ARM64

This standalone CPU benchmark uses [mudler/parakeet.cpp](https://github.com/mudler/parakeet.cpp/tree/01abde80dd018570f7590bf59fcb46a495e8c0c2)
and its [ggml revision](https://github.com/ggml-org/ggml/tree/e705c5fed490514458bdd2eaddc43bd098fcce9b)
with the four upstream patches. It adds two decoders for Parakeet 110M
and a cache-aware streaming model with end-of-utterance detection. The
executables run outside the Hearth app. They require an Android 9 or later
ARM64 device with the dot-product extension.

## Build

Use Git, curl, Python 3.11+, Android SDK CMake 3.22.1 and NDK 27.0.12077973.
Set `ANDROID_NDK_HOME` to the NDK directory or pass `--ndk`. From the Hearth root
run the following command. Omit `--models 110m eou` to build without weights.

```sh
python scripts/speech/alternatives/parakeetcpp/build.py --models 110m eou
```

The script checks the source revisions, checks the patched ggml tree and
verifies each selected file's length and SHA-256 against [the pinned conversion](https://huggingface.co/mudler/parakeet-cpp-gguf/tree/07a08a3a405d20c5434b9a1442f6e6cf571f57ad).
It places the binaries, weights and code notices in
`build/alternatives/parakeetcpp/`. No microphone access or network service is required to run them.

| Model | Conversion | License |
| --- | --- | --- |
| [NVIDIA Parakeet TDT-CTC 110M](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m) | 177,796,224 bytes, Q8_0 | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| [NVIDIA Parakeet Realtime EOU 120M v1](https://huggingface.co/nvidia/parakeet_realtime_eou_120m-v1) | 176,001,472 bytes, Q8_0 | [NVIDIA Open Model License](https://www.nvidia.com/en-us/agreements/enterprise-software/nvidia-open-model-license/) |

Both files are quantized GGUF conversions by the parakeet.cpp project.
Parakeet.cpp and ggml use MIT licenses. Keep the generated `NOTICES.txt` with
binary copies. David Reid's dr_wav uses the MIT No Attribution option.
See the [upstream model notices](https://github.com/mudler/parakeet.cpp/blob/01abde80dd018570f7590bf59fcb46a495e8c0c2/docs/licenses.md).

## Compare

Use the [Android comparator's input layout](../../hex-compare/android/README.md#inputs).
Place the two binaries, selected weights, `order.tsv` and `wavs/` together
in a dedicated test directory on an authorized phone. Use English rows
(`id<TAB>en`) and repeat the first ID once for warm-up. Run each command
in a fresh process. Keep the first row for diagnostics and exclude it from
warm timings.

```sh
chmod +x parakeetcpp-bench parakeetcpp-eou
./parakeetcpp-bench tdt_ctc-110m-q8_0.gguf 4 order.tsv tdt
./parakeetcpp-bench tdt_ctc-110m-q8_0.gguf 4 order.tsv ctc
./parakeetcpp-bench realtime_eou_120m-v1-q8_0.gguf 4 order.tsv stream
./parakeetcpp-eou realtime_eou_120m-v1-q8_0.gguf 4 order.tsv 1200
```

The first three commands emit TSV rows in Hearth order — ID, decode ms,
process CPU ms, model load ms, process peak RSS KiB and text. The 110M
commands each decode a complete clip. They use the same GGUF with
different decoder heads. Hearth's shipped 110M uses another GGUF export
and can split one clip into several utterances. Report those differences
alongside any [system comparison](../score.py).

The streaming mode feeds 100 ms blocks without delays, flushes once and
resets state for each clip. The separate `parakeetcpp-eou` command replays
20 ms blocks at real time and adds the requested trailing silence (0–2000 ms
in 20 ms steps). Its JSONL records time to first nonempty native text,
frame backlog and turn events. All wall times start at clip onset.
`model_ms` is the encoder timestamp and `at_ms` is when the caller
received that event. A short acknowledgment (`eob`) differs from a
completed turn (`eou`). Missing turn times remain null. Neither runner
measures UI display delay.

## Host checks

On Linux x64 with AVX2, build the same CMake targets with
`-DPARAKEET_SOURCE=<absolute path to the prepared src checkout>`.
Prepare the [public FLEURS fixtures](../../hex-compare/README.md) and both
weights. Then run `python scripts/speech/alternatives/parakeetcpp/smoke.py <host build directory>`.
It checks repeated transcription after reset, paced output and rejection
of an incompatible streaming model, invalid tail and unsafe clip ID.
