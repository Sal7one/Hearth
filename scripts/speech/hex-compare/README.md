# Compare Hearth with Hex

[Results and limitations](../../../docs/benchmarks/2026-12-28-hex/README.md) ·
[Native adapter](bridge/README.md) · [Scoring code](score.py)

The benchmark plugin is isolated from production. It runs actual Hex
transcribe.cpp archives behind the Hearth speech ABI. The table compares
offline recognition on fixed English audio. No private speech is needed.

## Prepare the inputs

Run from the Hearth checkout with Python 3.11+. Use an empty
`build/hex-match` for new runs. Follow the [engine build guide](bridge/README.md)
to check out the pinned Hex and transcribe.cpp sources and build the native
archives. Run `python scripts/speech/hex-compare/fixtures.py` to prepare
Hearth FLEURS, the Hex JFK diagnostic and the vocabulary recordings.

Download the five files in [hex-weights.json](../../../docs/benchmarks/2026-12-28-hex/data/hex-weights.json)
to `build/hex-match/models/hex`. Put a copy of that JSON there as
`manifest.json`. Verify lengths and SHA-256 hashes. Hearth's other model
files are listed in [hearth-weights.json](../../../docs/benchmarks/2026-12-28-hex/data/hearth-weights.json).
See the [Hearth model sources](../../../docs/model-sources.md). Use the
native builds described in the platform guides before staging the files.

## Android

The [Hearth](android/README.md) and [Hex](hex/README.md) guides build two
native harnesses. Copy the following into a fresh test directory on an
authorized ARM64 Android device. The default is
`/data/local/tmp/hearth-hex-1228`. Use `--dir` to override it.

- Copy the contents of `android-hearth`, both executables from `android-hex`,
  and `bridge/android-exact/libhearth_match_parakeet.so`. Make
  `englishbench`, `whisperbench` and `hearthbench` executable.
- Copy WAVs from `corpus/wavs`, `hex-corpus/wavs` and
  `hex-corpus/vocabulary/wavs` into one `wavs` folder. Save the device
  output of `sha256sum wavs/*.wav` as UTF-8 in
  `build/hex-match/results/wav-hashes.txt`.
- Copy the five Hex weights, Hearth's Q4 Cohere Nano and Tiny Q5_1 files,
  the TinyASR English pack with Silero, the extracted `phonon-2.5` directory
  and Hearth's own Nemotron file renamed to `nemotron.gguf`.

Run one test at a time. The harness pauses between models if Android reports
moderate or greater thermal pressure. It records the status at both ends
of each process. The ABBA order for 110M uses one warmup per process and
forward, reverse, forward clip ordering in each block. The 110M exact-library
comparison excludes an earlier control build with a different registry.

```powershell
$runner = "scripts/speech/hex-compare/phone.py"
python $runner --out stock hearth-phonon hearth-nano4 hearth-tinyasr hearth-nano8 hearth-nemo
python $runner --out exactA --rounds 3 hearth-110 hex-110
python $runner --out exactB --rounds 3 hex-110 hearth-110
python $runner --out vocabulary --suites vocab hex-110 hearth-110 hearth-nano8
python $runner --out whisper hex-tiny hearth-tiny hex-small hearth-small
python $runner --out unified hearth-unified hex-unified hex-nemo hearth-nemo-hex
```

## Windows

Run the [Hearth JNI tests](windows/README.md), then the [Hex native CPU
benchmark](hex/README.md) and the [official Windows release](official/README.md)
sequentially. The service runner uses the isolated local Hex API. Copy the
six JSONL files from the official runner's printed suite directory under
`results` into `build/hex-match/results`. Keep each timing method separate.

## Verify and view

```powershell
$tool = "scripts/speech/hex-compare"
python "$tool/collect.py"
python "$tool/report.py" build/hex-match/report
```

Open `build/hex-match/report/index.html` locally. The generator checks
each submitted run for complete coverage and validates the WAVs. The
vocabulary report also runs the pinned Hex scorer. For a standalone
rescore, run `python scripts/speech/hex-compare/score.py` with a corpus TSV
and one or more matching JSONL files. Select `--normalization hex-vocabulary`
for vocabulary, `--normalization hex-android` for JFK and `--metric release`
for stream finishes.
