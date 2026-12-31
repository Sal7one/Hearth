# Windows file replay · December 31, 2026

[Results](results.json) include the recorded model load, warm-up, individual transcriptions, timings, word edits, model hashes and requested CPU threads. The Windows machine used an AMD Ryzen 7 7800X3D. This set extends the [December 28 comparison](../../2026-12-28-hex/README.md) to additional Hearth models on the same seven English FLEURS recordings, totaling 55.96 seconds and 140 reference words.

For each model we start a new JVM and request four threads on the CPU. The runtime can control its own worker count. The harness verifies the pinned model files, reads the audio and converts PCM before opening the model. The opening timer includes native library loading and initialization but excludes the harness's model hash checks. One decode of the first recording warms the engine. Then three passes run in manifest order through the packaged desktop file decoders, with the Turbo exception below. Each call includes Kotlin or JNI overhead and final text generation. The timer excludes microphone capture, translation and display.

The speed denominator sums the median of each recording's three timings. The word error rate uses the first measured pass and Hearth's word normalization. `edits_by_pass` exposes any variation. Seven clips cannot establish a general accuracy ranking. A single additional edit changes the score by 0.71 percentage points.

**Whisper Large v3 Turbo Q5_0 was a one-pass diagnostic under variable load.** The seven clips took 315.99 seconds and produced nine word edits. This was the only completed measured pass. We stopped the JVM during the second pass, omitted both partial observations from that pass, and recorded the requested CPU setting because the final execution footer was unavailable. The runner now schedules one measured pass for Turbo. Avoid treating its speed as a general estimate for this processor.

## Repeat locally

Use Windows x64, Python 3.11+, JDK 17+ and a [desktop app image with native libraries](../../../../docs/desktop.md). Follow the [model catalog](../../../../desktop-data/src/main/resources/desktop-models.json) for file names and hashes. In the commands below, put each expanded package under `build/hearth-charts/weights/<model_id>`, including the Moonshine license file. Put standalone GGUF and Whisper models under `build/hearth-charts/weights/` with their original names. Paths can also point to an existing local cache.

From the repository root in PowerShell, run

```powershell
python -B scripts/speech/hex-compare/fixtures.py --hearth-only
$w = 'build/hearth-charts/weights'
$cases = @(
  "vosk-model-small-en-us-0.15=$w/vosk-model-small-en-us-0.15"
  "transcribepsy-250m-eu-sub-q8=$w/transcribepsy-250m-eu-sub.gguf"
  "omnilingual-ctc-300m-v2-int8=$w/omnilingual-ctc-300m-v2-int8"
  "phonon-2=$w/phonon-2"
  "qwen3-asr-0.6b=$w/qwen3-asr-0.6b"
  "whisper-tiny-q5_1=$w/ggml-tiny-q5_1.bin"
  "whisper-small-q5_1=$w/ggml-small-q5_1.bin"
  "whisper-large-v3-turbo-q5_0=$w/ggml-large-v3-turbo-q5_0.bin"
  "moonshine-tiny-en-v2=$w/moonshine-tiny-en-v2"
  "moonshine-base-en-v2=$w/moonshine-base-en-v2"
)
python -B docs/benchmarks/2026-12-31-hearth-charts/windows/replay.py @cases
```

The runner verifies the FLEURS WAVs and model files against Hearth's checked-in manifests and never downloads a model. Local results and logs go to `build/hearth-charts/windows/`. The recordings are from [FLEURS, Conneau et al. (2022)](../../2026-12-28-hex/data/FLEURS-LICENSE.txt), CC BY 4.0. The repository's fixture builder normalizes the source clips to 16 kHz mono PCM. The JSON includes model predictions. The model files and WAVs are excluded.
