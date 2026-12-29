# speech.cpp benchmark weights

Use the Q8_0 exports pinned by the [speech.cpp catalog](https://github.com/nyosegawa/speech.cpp/blob/94dd8f5fa0d622f88068a090306c3a88553d2dce/tools/catalog/catalog.json).
These files differ from [Hearth's own GGUF files](../../../../docs/models/gguf-speech.md).
Label comparisons as tests of the model export and runtime together.

| Model | Bytes | Publisher and conversion license |
| --- | ---: | --- |
| [Cohere Transcribe 2 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) | 493,259,520 | Cohere Labs, converted by sakasegawa, [Apache 2.0](https://huggingface.co/sakasegawa/cohere-transcribe-2.0-nano-GGUF/blob/4155e4a616703c5ca9c62e75b3fb73c12abaaecf/LICENSE) |
| [Nemotron 3.5 ASR Streaming 0.6B](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b) | 680,722,912 | NVIDIA, converted by sakasegawa, [OpenMDW 1.1](https://huggingface.co/sakasegawa/nemotron-3.5-asr-streaming-0.6b-GGUF/blob/5f72d56237241c7618d141509aafc0aa7f041c73/LICENSE) |

Run from the Hearth root with Python 3.11+ and curl. The first command fetches
both models. Add `--model cohere` or `--model nemotron` to fetch just one.

```sh
python scripts/speech/alternatives/speechcpp-models/fetch.py
python scripts/speech/alternatives/speechcpp-models/fetch.py --verify-only
```

Files stay in the ignored `build/alternatives/speechcpp-models/` directory.
The script checks exact size and SHA-256 before installing each file and
on reuse. It leaves a mismatched existing file untouched and exits with an error.
