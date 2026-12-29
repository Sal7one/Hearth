# Matched FLEURS speech sets

Use Python 3.11 or later with NumPy. From the repository root run

```sh
python scripts/speech/alternatives/corpus/build.py --download
python scripts/speech/alternatives/corpus/verify.py
```

Append `--languages es ru` to both commands to fetch and check just Spanish and
Russian audio. The builder needs all five small reference tables for alignment.
The full build downloads 2.08 GB, keeps about 2.24 GB under the ignored
`build/alternatives/corpus/` folder and checks each source file by SHA-256.
Omit `--download` for an offline rebuild. Verification needs only Python.

| Language | Code | Pilot, 8 clips | Held out, 100 clips |
| --- | --- | ---: | ---: |
| English (US) | en | 44.86 s | 838.50 s |
| Spanish (Latin America) | es | 58.32 s | 1086.00 s |
| Arabic (Egypt) | ar | 49.74 s | 1044.84 s |
| Mandarin (simplified text) | zh | 48.60 s | 903.94 s |
| Russian | ru | 49.98 s | 998.82 s |

Each `pilot/<code>/` and `heldout/<code>/` contains a `manifest.tsv` for the
[paired scorer](../score.py), an `order.tsv` for the [Android runner](../../hex-compare/android/)
and `wavs/<id>.wav` with the matching `wavs/<id>.txt`. Run one language at a
time. The order contains only measured clips. Insert a warm-up separately
and discard that observation. Use the pilot for tuning. Reserve the held-out
set for final comparisons. Score Mandarin by character, the others by word.

All five languages use the same ordered publisher sentence IDs. From eligible
test recordings between 1 and 18 seconds, use the shortest per sentence,
breaking ties by filename. Exclude the seven bundled speech IDs and the
Spanish diagnostic 1764. Sort remaining common IDs by the SHA-256 of
`hearth-alternatives-v1:<id>`. Take the first eight with duration at most
10 seconds in all five languages for the pilot, then the first 100 remaining
for evaluation. This is a sentence split, with no guarantee of distinct
speakers or independence from a model's training data.

The [Google FLEURS test release](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd)
by Conneau et al. (2022) is licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Each subset includes attribution in `LICENSE.txt`. Preserve it when sharing.
Transcripts come from the publisher's normalized field. Audio is rounded to
16 kHz mono PCM16, then raised to 90% peak when the original PCM16 peak is
between 0.01% and 50% of full scale, following Hearth Bench. All comparisons
must use those same final WAVs.
