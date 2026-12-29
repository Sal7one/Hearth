# Samsung replay data

[summary.csv](summary.csv) has one row per configuration and suite. The
`baseline` column marks the reference for that suite. In Russian it is
GigaAM CTC. Each JSONL includes the measured clips in playback order for
each engine. Each pass starts a new process and discards one warm-up clip.

- `decode_ms` sums the median per clip across passes. `realtime` divides
  audio duration by that total. Neither measures live caption delay.
- `load_ms` reports median model load time. `peak_mib` is the highest
  process resident memory reading. The raw `rss_kib` covers the process
  up to that clip.
- `edits_by_pass` lists edit counts in order. The percentage uses the
  first pass, pooled across clips. Mandarin uses character errors, other
  languages use word errors. `changed_clips` counts exact transcript
  differences across repeats and is blank for a single pass.
- [runs.json](runs.json) records SHA-256 hashes for each JSONL, executable
  and model file. The four readings per pass are Android thermal status
  and battery temperature in °C at the start, then both at the end.
  File hashes for text use LF line endings.

Compare results within a suite. Different weight exports, decoding
settings and audio windows can all affect the result. One-pass pilots
help select follow-up tests. The 100 English clips in `heldout-en.tsv`
are distinct from the seven in `bench-en.tsv`.

## Recalculate

Use Python 3.11 or newer from the repository root. The first command
recalculates the whole summary offline. The second shows how to inspect
one suite. Neither needs a device, model files or audio.

```sh
python -B scripts/speech/alternatives/export.py --check
cd docs/benchmarks/2026-12-29-android-speech/data
python -B ../../../../scripts/speech/alternatives/score.py heldout-en.tsv helden.jsonl --baseline hearth-110-t4-w12000 --runs 2
```

To refresh from completed local runs, run
`python -B scripts/speech/alternatives/export.py` from the repository root.
It checks each local `summary.json` against the observations and the
recalculated public scores. An unfinished suite is excluded.

## Attribution

The reference transcripts are selected [Google FLEURS test data](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd)
by Conneau et al. (2022), *FLEURS, Few-shot Learning Evaluation of Universal
Representations of Speech*, under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
The TSVs retain the normalized reference text and identify the exact
16 kHz mono PCM16 WAVs by SHA-256. The JSONL text is model output.
The [seven-clip fixture builder](../../../../scripts/speech/hex-compare/fixtures.py)
and [multilingual corpus recipe](../../../../scripts/speech/alternatives/corpus/README.md)
describe clip selection, conversion and peak adjustments.
