# Choosing speech engines after Whisper

26 December 2026 · Local Android speech recognition

Choose by the audio task and language. For live subtitles, check how early a useful
partial appears, how often it changes, and how long the final caption takes after
speech ends. Seven short English recordings can test a batch path and reveal a broken
backend. They cannot answer those three live questions.

See the [Samsung speech benchmark](2026-12-26-samsung-speech.md) for measured
processing times, word errors and memory on one physical Android phone.

## What to try in Hearth

| Need | Candidate | Why it belongs on the shortlist |
| --- | --- | --- |
| Captions while someone is still talking | [NVIDIA Nemotron 3.5 ASR Streaming 0.6B](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b) | Cache-aware recognition, configurable right context and partial output. The transcription locales include Spanish, Russian and Arabic. Test noisy rooms and pauses. |
| Compact multilingual transcription | [Cohere Transcribe 2 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) | 450M parameters. The 14 languages include Spanish, Mandarin and Arabic. The publisher describes timestamps and language detection. Hearth’s current GGUF path uses an explicit language and returns utterance finals. |
| European languages on CPU | [Phonon 2.5](https://huggingface.co/FermionResearch/Phonon-2.5) | Includes Spanish and Russian. Compare [Phonon 2](https://huggingface.co/FermionResearch/Phonon-2) for English. The publisher's compact download and Hearth's converted INT8 package have different sizes. |
| One model covering Spanish, Chinese and Russian | [Qwen3-ASR 0.6B](https://huggingface.co/Qwen/Qwen3-ASR-0.6B) | All three appear in the model card and Hearth’s language table. The Android integration currently scores final utterances. Check memory and finalization delay on the target phone. |

[Hearth's capability table](../../common-jni/src/main/java/com/sal7one/common_jni/speech/SpeechModels.kt)
defines which features the app exposes. [The Android catalog](../../app/src/main/java/com/sal7one/transiber/models/SpeechArtifactCatalog.kt)
records the package-specific sources and license metadata. Keep the code, model weights,
converted archives and test data separate when redistributing a build.

## Candidates outside this Samsung run

| Candidate | What to verify before adding it |
| --- | --- |
| [NVIDIA Nemotron Labs Unified ASR 0.6B](https://huggingface.co/nvidia/nemotron-labs-unified-asr-0.6b) | One model for offline and streaming recognition in 25 European languages. Its 160 ms lower bound describes the algorithm. Measure actual caption delay and language-prompt behavior in an Android adapter. |
| [Moonshine Streaming Tiny](https://huggingface.co/moonshine-ai/moonshine-streaming-tiny) | Evaluate its sliding-window encoder for English partials. Bench’s current Moonshine Tiny EN uses a separate encoder and decoder package. It cannot establish performance of the streaming checkpoint. |
| [VoxNexus-ASR v1](https://arxiv.org/abs/2612.14803) | The authors describe separate 24M English and 28M Mandarin models. Try the causal path first, verify checkpoint licenses and graph support, and test Mandarin character errors on the phone. |
| [Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) | A useful multilingual batch reference for the smaller Phonon conversions. Compare identical utterances and use the same text normalization. |

## What would change a recommendation

Use native-language clips with verified transcripts. Report Spanish and Russian word
errors separately and specify the Mandarin segmentation or character-error rule.
Include an always-on session with background noise, short interruptions and two
speakers. Track memory, thermal state, energy use, partial revisions and p50/p95
caption delay. Keep diarization accuracy separate from recognition accuracy.
Speaker attribution and translation introduce their own errors and latency.
