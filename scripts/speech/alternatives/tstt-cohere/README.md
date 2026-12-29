# Cohere Nano Q4 and Q8 for tstt on Android

Both files are SPE Labs conversions of [Cohere Transcribe 2.0 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano)
under Apache 2.0. The [tstt engine](https://github.com/spelabs-ai/tstt) uses MIT.
Keep the model attribution and license with any redistributed weights.
Hearth stores these files under the ignored `build/` directory.

| Export | Bytes | SHA-256 |
| --- | ---: | --- |
| [Q4 manifest](https://tstt.spelabs.ai/models/cohere_nano.q4.tstt.json) | 257,251,836 assembled | `6aa6585dd473c971d7029cbce13bf3293f885aee09c13f0fe8aa21b6093809ca` |
| [Q8 release](https://github.com/spelabs-ai/tstt/releases/tag/v0.5.0) | 445,565,308 | `f0a4de440b240bf4703122749826814f3f21194d1568dac0f14887fcc48762fe` |

Use the [tstt runner](../tstt/) for the ARM64 build. To stage both models,
run the following from the repository root with Python 3.11 or newer.

```sh
python scripts/speech/alternatives/tstt/fetch.py cohere_nano --out build/alternatives/tstt-cohere
python scripts/speech/alternatives/tstt-cohere/fetch_q4.py
```

The Q4 script checks the pinned manifest and each of its 11 parts, then verifies
the full file before installing `build/alternatives/tstt-cohere/cohere_nano.q4.tstt`.
The [upstream Q4 recipe](https://github.com/spelabs-ai/tstt/blob/25a4f6602c93e3d04a7bf45077aecb45f444cc42/docs/WEB.md)
uses groups of 32 and keeps the embedding at 8 bits. Both exports use version 3 of
the tstt format. They require the Cohere-enabled tstt build.

Run each command in its own process from the phone's test directory after staging
the runner, weights, `wavs/` and [order.tsv](../../hex-compare/android/README.md#inputs).

```sh
./tsttbench cohere_nano.q4.tstt 4 order.tsv
./tsttbench cohere_nano.q8.tstt 4 order.tsv
```

Use the same spoken language, audio, thread count and whole-clip timing for both.
Report each export separately from Hearth's GGUF results. The conversion, weight
precision and decoder can all affect the transcript.
