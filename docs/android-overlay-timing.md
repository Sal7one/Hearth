# Live captions and translation timing on Android

This guide covers the current Android source. The [0.34.0 APKs](releases/0.34.0.md)
predate Auto timing, Parakeet previews and the expanded sentence context.

## Pick a setup

In **Easy setup**, choose the local translation option and your target
language. The live presets enable both language tracks, draft captions
and sentence context. Select **Original captions** to see CC alone.

| What you hear | Choose | Speech | Translation |
|---|---|---|---|
| English with Spanish, Chinese or Russian subtitles | Live English translation | Parakeet 110M Q8 | SMaLL-100 INT8 |
| English with Arabic subtitles | Live English translation | Parakeet 110M Q8 | QuickMT English → Arabic |
| English, Russian, Arabic, Spanish or Chinese | Live translation · multilingual | Nemotron 3.5 | SMaLL-100 INT8 |
| Longer phrases with a known spoken language | Translate complete phrases | Nemotron 3.5 | Hy-MT2 1.8B Q4 |

For one pair of models across all five languages, tap **Detect the spoken
language automatically**. Choose the language you want to read. You can
also set an explicit spoken language without changing weights. This is
useful for short utterances and noisy audio. When Nemotron identifies
speech already in the target language, the overlay shows the text once.
Detection can be wrong, especially if the language changes mid-sentence.
If you only need English speech, choose English explicitly to see Parakeet.
For English to Arabic, **Live English · multilingual translator** also
keeps SMaLL-100 instead of downloading another translator.

Select a spoken language to see the larger Hy-MT2 preset. It waits for
recognition to finalize each phrase and can fall behind continuous speech.
The [Samsung comparison](benchmarks/2026-12-29-android-overlay/multilingual.md)
includes five-language recordings, translation timings and examples.

On a [Samsung Galaxy S22 Ultra replay](benchmarks/2026-12-29-android-overlay/README.md),
Parakeet 110M on Auto showed a first draft as quickly as Eager and made
14 final word errors versus 38 on the same 140 words. If you already have
Patient saved, choose **Use Auto · 6 s max** to try it. The six seconds
limit the final phrase. A draft can arrive much sooner.

## Why fast models can still feel slow

A **draft** can change as the model hears more. A **final** closes a phrase.
Some engines only produce finals. They wait for a pause or a maximum amount
of speech before decoding. An engine can process four seconds of recorded
audio in a fraction of a second and still need to hear those words first.
The window limits how much audio a model groups together. Processing and
network time come on top.

In **Live captions → Caption delivery**, choose **Adjust timing** to
override Auto for that model. Try **Standard** (4 s, 600 ms pause) before
**Responsive** (2 s, 400 ms). **Eager** (1.2 s, 320 ms) can split names
or sentences and force extra decodes. For longer uninterrupted speech, try
**Patient** (12 s, 600 ms) on NVIDIA Parakeet or Cohere Nano Q8. Choose
**Use Auto** to restore the recommendation. Changing the active timing
restarts recognition and clears the live overlay.

**Eager disables Parakeet previews.** The 110M model needs at least a
two-second window and can try its first preview after 1.2 seconds of
speech. Unified needs a four-second window and can try after two seconds.
These are audio thresholds. Decoding takes extra time. Turn on **Show live
drafts** if offered. Showing or hiding Parakeet drafts keeps the current phrase.
Hearth skips previews while catching up on audio and can pause them for
30 seconds of audio after a slow preview. The experimental tstt version
of Parakeet always delivers finished phrases.

## Model guide

The table covers the [69 local speech profiles](../common-jni/src/main/java/com/sal7one/common_jni/speech/SpeechModels.kt).
The two numbers are the **maximum window / pause** that Hearth requests.
Streaming models can detect an endpoint themselves. A preview is an extra
recognition pass on the current phrase. A native draft comes directly from
the recognizer.

| Model or family | Before the final | Auto window / pause | Manual timing |
|---|---|---|---|
| NVIDIA Parakeet TDT-CTC 110M Q8 | Preview | 6 s / 600 ms | Yes |
| NVIDIA Parakeet Unified English 0.6B | Preview | 8 s / 600 ms | Yes |
| Nemotron 3.5 ASR 0.6B | Native drafts | 6 s / 600 ms | Automatic |
| TinyASR, all 38 language packs | Native drafts | 4 s / 600 ms | Automatic |
| Voxtral Mini Realtime | Native drafts within each window | 4 s / 600 ms | Yes |
| Moonshine Tiny and Base, all 10 packs | Final only | 4 s / 400 ms | Yes |
| Phonon 2 and 2.5 | Final only | 4 s / 400 ms | Yes |
| TranscribePsy 250M | Final only | 4 s / 400 ms | Yes |
| Experimental tstt Parakeet 110M, Conformer Small and Cohere Nano Q8 | Final only | 4 s / 400 ms | Yes |
| Cohere Arabic, Transcribe 2 Nano Q4/Q8, 2B and Nano with Nemotron 3 speaker labels | Final only | 4 s / 600 ms | Yes |
| Qwen3-ASR 0.6B and 1.7B, Omnilingual CTC 300M | Final only | 4 s / 600 ms | Yes |
| Fun-ASR MLT Nano, Audar Flash, OWSM v4 Base | Final only | 4 s / 600 ms | Yes |

The [Samsung window comparison](benchmarks/2026-12-28-hex/data/production-android.md#earlier-parakeet-window-sweep)
found 24 word errors at 4 seconds and 14 at 6 seconds for Parakeet 110M.
Unified made 21 errors at 4 seconds and 13 at 8 seconds. These are seven
English clips with 140 words. The [recommendations](../app/src/main/java/com/sal7one/transiber/caption/SpeechDeliveryPolicy.kt)
are starting points. The 400 ms pause for fast phrase models is a heuristic.

## Other speech engines

These engines control their own timing. Cloud speech requires Play,
a network connection and a provider key. The FOSS edition runs offline.

| Engine | What appears in the overlay |
|---|---|
| Local Vosk | Live partials and recognizer endpoints. Choose a model for the language you hear. |
| Local Whisper | Drafts that can take longer to decode. Its built-in English translation can produce English directly. |
| OpenAI streaming | Source drafts for transcription. Its integrated live translation returns target text. |
| Soniox streaming | Source drafts and optional translated text arrive independently. |
| ElevenLabs Scribe, Deepgram or AssemblyAI streaming | Interim words, then provider-confirmed segments. |
| OpenAI, OpenRouter or custom batch speech | Final responses after a pause of about 650 ms or 4 seconds of audio, plus network and server time. This includes OpenRouter models with “streaming” in the name when used in Batch. |

Android's system voice reads captions aloud. It does not recognize speech
in the overlay.

## Giving translation more context

Choose **Original + translation** to keep reading the source while the
translation catches up. If you prefer **Translation only**, turn on
**Show original while translating** to fill gaps with the original words
when the engine provides them. Leave it off to show only the target language.

With a local profile from the first table and a local text translator, leave
**Use sentence context** on. Original CC can appear as soon as the recognizer
produces text. Hearth can translate “Can you give me” immediately, then
revise that translation when it hears “a hand with these boxes?”.

With context on, **SMaLL-100**, **QuickMT English ↔ Arabic** and the
experimental [Melser v67 English → Spanish](local-translation.md#melser-v67-english--spanish) can
translate a visible draft if the local worker is idle. Hearing enough for
a draft still takes time. After that, Hearth waits 40 ms for Parakeet or
120 ms for native streaming models, then samples changes at most once
per 500 ms. An incompatible correction starts a new coalescing delay
immediately. Each attempt to reach a busy worker retries for up to 1.2 seconds.
An unchanged phrase can try again on a later poll. While speech is catching
up, the controller can check again after 80 ms without a new speech event.
The app can keep the translation of a still-matching beginning on screen
while a new ending is being translated. A draft may change or disappear.
Only settled translations go to read-aloud and saved history.

Other local translators such as **Hy-MT2** can join a phrase without also
decoding its unfinished beginning. The original still appears immediately.
Translation starts when the phrase ends, the joining window runs out or the
recognizer delivers the end of the audio. Clearing the transcript discards
outstanding previews. Changing models keeps settled translations for the same
target and removes them when the target changes. If the confirmed speech
language already matches the target, the text translator is skipped. You
can still see that line in translation-only mode and hear it once.

Nemotron can report a language late. For Auto, SMaLL-100 can translate
an early draft using just the requested target language. This only runs
on the phone. The draft cannot become a confirmed translation without
the usual language checks. On ARM64 the updated speech engine also
delivers language tags during recognition as soon as they are available.

Hearth looks for unfinished English, Arabic, Spanish, Chinese or Russian
phrases. Set the spoken language explicitly if the model cannot report it.
Hearth can combine up to four neighboring final segments within five
seconds and 320 characters. Read-aloud reduces the limit to 1.2 seconds. A
speaker number, language or script change breaks the group. If unlabeled
voices keep getting mixed together, turn context off. Saving
[caption history](caption-history.md) is optional.
