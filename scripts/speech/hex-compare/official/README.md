# Hex's Windows release on the same audio

This runner tests [the portable Hex 3.9.1 x64 executable](https://github.com/anomalyco/hex/releases/tag/v3.9.1).
It verifies the release and four Q8_0 model files by SHA-256. Model files,
benchmark settings and output stay in `build/hex-match`. There is no GUI
installation, microphone input or vocabulary prompt. The Android Parakeet
110M GGUF uses Hex’s own import command. The other three are built-in IDs.

## Run on Windows x64

Use Python 3.11 or newer. Run from the Hearth checkout. Follow the
[Hex checkout instructions](../hex/README.md) to get the WAV fixtures.
Download the following files under `build/hex-match/models/hex`, keeping their
filenames. [windows.py](windows.py) verifies each expected hash. The prepare
step requires network access to get the executable, and Hex may fetch a speech detector.

| Model | Pinned GGUF download |
| --- | --- |
| Parakeet TDT-CTC 110M | [135 MB](https://huggingface.co/handy-computer/parakeet-tdt_ctc-110m-gguf/resolve/1c3f0d5378fdd358905cc410a93ed9e64f52d170/parakeet-tdt_ctc-110m-Q8_0.gguf) |
| Parakeet Unified English | [731 MB](https://huggingface.co/handy-computer/parakeet-unified-en-0.6b-gguf/resolve/7e948f21b7bdbac698d3318db9d350f1096f3b6c/parakeet-unified-en-0.6b-Q8_0.gguf) |
| Cohere Transcribe 2 Nano | [528 MB](https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf/resolve/e964315c3683c5c767418452ccce0819f455ac11/cohere-transcribe-2.0-nano-Q8_0.gguf) |
| Nemotron 3.5 ASR | [751 MB](https://huggingface.co/handy-computer/nemotron-3.5-asr-streaming-0.6b-gguf/resolve/53ce288f69326b415aeef030cfcb02a08a8096dd/nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf) |

To repeat the full comparison on a Vulkan PC, run the following in PowerShell.

```powershell
$runner = 'scripts/speech/hex-compare/official/windows.py'
python scripts/speech/hex-compare/fixtures.py
python $runner prepare
python $runner suite
```

The suite writes the six files for [collect.py](../collect.py) in its printed
output directory under `results`. Place those files in `build/hex-match/results`
beside the matching Hearth observations to rebuild the comparison. Keep each
experiment's results separate.

To run a subset instead, use individual commands. CPU-only machines can
run both commands marked `--device cpu`.

```powershell
python $runner local --device cpu
python $runner local --device gpu
python $runner vocabulary --device cpu
python $runner vocabulary --device gpu
python $runner offline
python $runner paced
```

For a particular Vulkan device, add `--vk-index N` to the command.
The raw driver index can differ from the order in Hex's device list.
On the reference PC, raw index 1 selected the RTX 5070. To use that index,
run `python $runner suite --vk-index 1`.
The runner sets `HEX_STREAMING=1` for the stream tests and verifies
the loaded model and backend in Hex's process log and records the device
name. Keep the machine idle and run one benchmark at a time.

## Read the results

Each invocation prints its output directory under
`build/hex-match/official-windows`. Score one metric and corpus at a time
with [score.py](../score.py). Use `--metric process` for local HTTP,
`--metric decode` for internal offline_ms and `--metric release` for
release_ms. For the vocabulary fixtures use `--normalization hex-vocabulary`.

- **local** launches the same [private loopback service](https://github.com/anomalyco/hex/blob/v3.9.1/src/control/cli/transcribe.rs)
  that handles file transcription. Time starts with a new request and
  ends when the response arrives. It includes the local connection,
  WAV decoding, inference and response. Hex loads each model on the first
  request, marked run 0 and excluded from medians. Each of three rounds
  submits seven FLEURS clips and then JFK as a separate fixture.
- **vocabulary** uses the same timing and warm-up method on the 66 Hex
  vocabulary fixtures with Parakeet 110M, three rounds and no hint list.
- **offline** records only the [internal Windows timer](https://github.com/anomalyco/hex/blob/v3.9.1/src/windows.rs#L361-L402)
  from `stream-bench` on Unified and Nemotron. Each invocation warms the
  same clip before timing its full decode. The later streaming replay runs
  at 100× input rate to save time. Discard that replay's output.
- **paced** replays JFK at normal speed after the internal offline test.
  The finish timer starts after the withheld 200 ms tail. Check `source`
  for whole-clip fallback. This metric excludes microphone capture, first
  visible text, translation and rendering.

The default Hex CPU session uses up to eight workers, while GPU sessions
request one CPU worker in the [Hex runtime](https://github.com/anomalyco/hex/blob/v3.9.1/src/transcription/gguf_session.rs#L94-L108).
For matched, four-thread native CPU decoding, use [the native harness](../hex/README.md).
