# Windows desktop speech comparison

Run from the Hearth root on Windows x64 with Python 3.11+ and a JDK 17+
on PATH. Prepare the [Windows desktop app image](../../../../docs/desktop.md)
including its verified native bundle. The CUDA case requires a build with the
[Nemotron CUDA backend](../../../../docs/desktop-cuda.md). Run the
[fixture builder](../fixtures.py) after placing the pinned Hex checkout at
`build/hex-match/hex`. Each WAV must be canonical 16 kHz mono PCM16 and match
the manifest digest.

The four experimental engines use the [benchmark plugin](../bridge/CMakeLists.txt)
at `build/hex-match/bridge/windows/hearth_match_parakeet.dll` and matching
GGUFs in `build/hex-match/models/hex` with their file and SHA-256 records in
`manifest.json`. The runner copies the plugin and production speech JNI DLL
to a temporary directory with a separate verification manifest. It leaves
the app's native bundle and model picker unchanged.

For the stock runs, put the [pinned Nemotron GGUF](../../../../docs/model-sources.md)
at `build/release-desktop-1.1.0/nemotron.gguf`, the four Phonon 2.5 files under
`build/hex-match/models/hearth/phonon-2.5`, and the compressed English TinyASR
pack and Silero VAD under `build/tinyasr/models`. You can select fewer engines or
supply `--model` for a single engine. Choose fresh output paths for each run.

```powershell
$runner = 'scripts/speech/hex-compare/windows/run.py'
$work = 'build/hex-match'
$engines = @('parakeet-110m', 'parakeet-unified', 'cohere-nano-q8', 'nemotron-hex', 'nemotron-cuda', 'nemotron', 'tinyasr', 'phonon-2.5')
python $runner --engines @engines --output "$work/results/win_hearth.jsonl"
python $runner --engines @engines --corpus "$work/hex-corpus" --output "$work/results/win_hearth_hjfk.jsonl"
python $runner --engines parakeet-110m --corpus "$work/hex-corpus/vocabulary" --rounds 1 --output "$work/results/win_hearth_vocab.jsonl"
python scripts/speech/hex-compare/score.py "$work/corpus/manifest.tsv" "$work/results/win_hearth.jsonl" --verify-wavs
```

## What the numbers measure

Each model starts in a fresh JVM. `load_ms` measures the Kotlin engine open
call after the model files were hashed. The OS may cache these reads. Run
zero times the first clip once before the measured rounds. `ms` measures
`DesktopBackendSpeechEngine.transcribe` including JNI, inference and final
text. It excludes process launch, file reads, PCM conversion, UI, microphone
capture and translation. Timings describe whole clips. They cannot establish
when the first subtitle appears. The runner requests four threads, though
the production Nemotron runtime controls its own CPU threading.

Hex's native benchmark leaves the language unset. Both Parakeet cases do
the same through Hearth. The Hearth plugin supplies English for Cohere
Nano (`en`) and Nemotron (`en-US`). On the seven English recordings, only
Nemotron differed between these matched GGUF paths. For `fleurs-en-1738`,
Hex returned “Trex” and Hearth returned “T Rex” in all three rounds. This
accounts for the two-edit scoring difference. The differing language hints
prevent attributing that difference to the host alone. The separate stock
Hearth Nemotron CPU and CUDA runs use a different GGUF and runtime.

## Verify production CPU and Vulkan transcripts

Use a Windows x64 app image with both production Parakeet DLLs and a working
Vulkan driver. Stage the three Q8 files for Parakeet 110M, Parakeet Unified
English and Cohere Nano under `build/hex-match/models/hex`. Copy
[hex-weights.json](../../../../docs/benchmarks/2026-12-28-hex/data/hex-weights.json)
into that directory as `manifest.json`. Prepare the fixtures as above.

```powershell
python scripts/speech/hex-compare/windows/production.py --output build/hex-match/production-windows.json
```

The check uses the production file entry points through Kotlin and JNI.
Each model runs in a fresh JVM per device with four threads, English selected,
one warmup and one pass over seven FLEURS clips and the JFK clip. The script
unsets `GGML_VK_VISIBLE_DEVICES` in its process so the runtime picks the
adapter. It checks each requested backend and records the resolved device,
library hashes, transcripts, word edits and differences from Hex 3.9.1 after
normalization. This check requires no experimental plugin.

To reproduce the [timed report](../../../../docs/benchmarks/2026-12-28-hex/data/production-windows.json),
close other workloads, add `--timings` and choose a fresh output
path. This records three passes, the model open and the first warmup clip
separately. `fleurs_ms` sums per-clip medians for the seven English FLEURS
clips only. The timer covers calls into Hearth's local file decoder.
