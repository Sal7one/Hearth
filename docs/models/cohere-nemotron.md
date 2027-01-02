# Cohere Transcribe 2 and Nemotron 3 Diarization

These optional local speech models are available in [Android 0.30.6](https://github.com/Sal7one/Hearth/releases/tag/v0.30.6) on ARM64 and in Apple silicon source builds. Windows keeps its existing speech options. Models download separately. No speaker enrollment, reference recordings or network speech service are required.

## Choose a model

| Speech selection | Files | Download size | Use |
| --- | --- | ---: | --- |
| Cohere Transcribe 2 Nano | Q4_K_M | 334,728,224 bytes | Lowest CPU cost in the short English replay below |
| Cohere Transcribe 2 | Q4_K_M | 1,404,711,296 bytes | Larger model to compare for difficult recordings; default precision |
| Cohere Transcribe 2 | Q5_K_M | 1,660,023,168 bytes (≈ 1583 MiB) | Higher-precision option for the same 2B card; select it in the model card's precision picker |
| Cohere Nano + NVIDIA Nemotron 3 | Nano Q4_K_M and diarizer Q8_0 | 443,392,608 bytes | Up to eight numbered speakers |

In the speech model browser choose Cohere Transcribe 2. On Android the two-file speaker option is under advanced models. Select the spoken language before starting. The choices are Arabic, Chinese, Dutch, English, French, German, Greek, Italian, Japanese, Korean, Polish, Portuguese, Spanish and Vietnamese. The [upstream decoder](https://github.com/handy-computer/transcribe.cpp/blob/fcdf11ce393741db1bf7a84c9d3b6d74c6684866/docs/models/cohere-v2.md) can infer a language internally but never reports its code. Hearth needs that code for translation and read-aloud.

In Android builds starting with version code 124, **Spoken language (CC)** keeps your selection when you switch to a Cohere model that supports it. If the previous selection was **Auto**, Hearth uses the selected local translator’s input language when only one language fits. Otherwise, it shows a default language. Check that it matches the audio before you start. On RC4, select the language manually after switching models.

The speaker model assigns temporary labels such as [S1] and [S8]. A new session starts a new mapping. Numbers do not identify people. During overlapping speech Hearth keeps the active speaker when possible and sends each audio span to the recognizer once. Simultaneous voices can be missed or misattributed. The caption shows the speaker number. Translation and speech synthesis receive just the words.

On Android, open the overlay settings and choose **Appearance → Suggest speaker
names from spoken introductions** while the eight-speaker model is running.
It starts off. When enabled, a short, explicit introduction such as “My name is
Alex.” or “اسمي أحمد” can produce a tentative label like [S2 · Alex?] on
that and later lines. A conflicting introduction stops suggestions for that
number. Clear, stop or turn off the option to discard the mapping. The
preference persists across sessions. The inferred label stays out of saved
history, copied text, translation and read-aloud. Any name actually spoken
remains part of the transcript. Speaker numbers also appear in translated-only
view. Check attribution when speakers overlap or someone quotes another person.

On Android, the recorder delivers 50 ms of audio at a time. For the paired
Nano and Nemotron model the worker groups these reads into 200 ms blocks
before calling native code. It flushes the last short block on finish. The
live capture queue holds up to one utterance window plus one second, with
a minimum capacity of three seconds. This includes the in-flight block.
The limits below apply inside the native adapter.

The speaker map stays loaded across the recording. Live input uses the [low-latency preset](https://github.com/handy-computer/transcribe.cpp/blob/fcdf11ce393741db1bf7a84c9d3b6d74c6684866/include/transcribe/nemotron3_diar.h) with about 1.04 seconds of model context. That is only part of the time to a final caption. Mac file input uses a separate 30.4-second preset to reduce repeated computation. The adapter limits pending audio to two seconds live or 32 seconds for files, plus the current utterance. A file can finish early and flush the tail. Final caption times are audio boundaries, without word alignment.

## Models and provenance

The Android catalog pins lengths, revisions and SHA-256 digests in `SpeechDownloads.kt` and `SpeechComponents.kt`. The desktop catalog mirrors them in `desktop-data/src/main/resources/desktop-models.json`.

- [Cohere Transcribe 2 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) and its [GGUF conversion](https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf/tree/e964315c3683c5c767418452ccce0819f455ac11)
- [Cohere Transcribe 2](https://huggingface.co/CohereLabs/cohere-transcribe-2.0) and its [GGUF conversion](https://huggingface.co/handy-computer/cohere-transcribe-2.0-gguf/tree/c5ee570b152bafdede71a08da15a10526d889209)
- [NVIDIA Nemotron 3 Diarization](https://huggingface.co/nvidia/Nemotron-3-Diarization) and its [GGUF conversion](https://huggingface.co/handy-computer/Nemotron-3-Diarization-gguf/tree/dfb4385f5adcd8a108821404b787dbf3835b4590)

The Android Nano integration adapts Apache-2.0 source from Ice0828/Hearth commits [292846e](https://github.com/Ice0828/Hearth/commit/292846e), [fff9ec5](https://github.com/Ice0828/Hearth/commit/fff9ec5) and [49d2e57](https://github.com/Ice0828/Hearth/commit/49d2e57). This branch changes language validation, adds the full model, separate speaker tracking and desktop support, and rebuilds the native libraries from [pinned source](https://github.com/handy-computer/transcribe.cpp/tree/fcdf11ce393741db1bf7a84c9d3b6d74c6684866).

## Offline Android import

Use the original filename for a single Cohere GGUF. For the speaker option, place only the two verified GGUF files in a new directory named `pair`. From the repository root run the following commands. The packaging tool records local file hashes and assumes the files came from a trusted source.

```sh
python3 scripts/speech/make-package.py pair --profile cohere-nano-nemotron-3-speakers \
  --role model=cohere-transcribe-2.0-nano-Q4_K_M.gguf \
  --role encoder=Nemotron-3-Diarization-Q8_0.gguf
(cd pair && zip -0 ../cohere-speakers.zip hearth-speech.json *.gguf)
```

Import the ZIP in local speech setup. The FOSS app performs no downloads. The `encoder` role holds the independent diarizer.

## Build and check

Follow the [Android native build steps](stt-native-expansion.md) for the CPU and optional Vulkan libraries. The adapter checks the requested backend and the two model identities. Test the live path on a Mac with the prepared package and a public Arabic fixture.

```sh
bash scripts/speech/build-expansion-runtimes.sh host cpu
bash scripts/speech/run-expansion-tests.sh
bash scripts/speech/run-host-smoke.sh pair app/src/main/assets/benchmark/audio/ar/1677.wav ar
python3 scripts/desktop/build-native.py --stage backend --speech-backends transcribe_cpp
HEARTH_COHERE_MIX="$PWD/build/speech-expansion/src/transcribe.cpp/samples/nemotron3-diar-8spk-mix.wav" \
HEARTH_COHERE_ROOT="$PWD/models" HEARTH_COHERE_WAV="$PWD/app/src/main/assets/benchmark/audio/en/1677.wav" \
  ./gradlew -PhearthDesktopOnly=true :desktop-runtime:test --tests '*DesktopCohereTest' --rerun-tasks
```

The final command expects all three original model files in `models`. The smoke test exercises the desktop bridge and checks final captions. The optional `HEARTH_COHERE_MIX` fixture checks all eight speaker tags through the shared pipeline. Use a public test fixture as the host smoke prints transcript text.

## CPU replay on 13 December 2026

On one M2 Pro, with four inference threads and the Android build running, a 5.94-second English FLEURS clip took a median of 0.29 seconds with Nano and 1.37 seconds with full Cohere. Five warm iterations per model followed one initial pass, excluding model load. Both produced the same sentence. For this quiet file the default live gate of −45 dB skipped the speech. The Cohere desktop file gate uses −70 dB. Live microphone settings are unchanged.

The upstream `samples/nemotron3-diar-8spk-mix.wav` replay used Nano with 200 ms feeds. Three file-mode passes over 92 seconds took 9.2, 11.4 and 26.0 seconds under changing build load. Each produced 21 finals. A live-mode replay took 70.2 seconds and produced 22 finals. All runs emitted all eight labels. Different chunk sizes can change the turn boundaries. The fixture mixes languages and was decoded with English selected. This checks execution and label coverage only. Speaker attribution accuracy, recognition error rates, sustained live latency and phone speed remain unmeasured.

The shared runtime also produced final text for Cohere Arabic, Fun-ASR and Voxtral. With the volume-adjusted English fixture, the 4B Voxtral CPU replay stalled during the build and was stopped. It completed after the build in 55.1 seconds under high memory pressure. The two runs used different system loads from the Cohere timings, so these results do not establish a change in Voxtral speed.
