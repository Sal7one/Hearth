# Live translation on the Galaxy S22 Ultra

## Which setup to use

For English speech and Spanish subtitles, choose **Live English translation**.
For English, Arabic, Spanish, Russian and Mandarin speech with the same
downloads, choose **Live translation · multilingual**. This uses Nemotron
3.5 Q8 and SMaLL-100 INT8. Pick the language you want to read. For a
known spoken language, setting it explicitly avoids detection errors.

**Translate complete phrases** uses a larger local Hy-MT2 model. Try it for
short exchanges with pauses. It was slow enough here that ongoing speech
could build a queue. [Setup guide](../../android-overlay-timing.md).

## English speech to Spanish subtitles

The Galaxy S22 Ultra (SM-S908E) replayed the same seven recordings through
Parakeet 110M Q8 on Auto with local SMaLL-100, live drafts and sentence
context. All seven showed a Spanish draft before the first English final.
Both versions produced the same seven final transcripts and translations.
This comparison isolates delivery changes. Translation mistakes remain.

| Android overlay | First English | First Spanish | Lag per clip |
|---|---:|---:|---:|
| [Initial draft scheduler](data/combined.json) | 1.43 s | 2.27 s | 0.54 s |
| [Updated draft scheduler](data/parakeet-live.json) | 1.43 s | 2.07 s | 0.34 s |

Each cell is a median. Lag is measured within a recording, then summarized.
On recording 1958 a recognition correction changed “city” to “cities”.
Hearth now drops the contradicted ending and keeps the earlier translation
of “The city is in” while preparing the next revision. The translated
line stayed visible from 1.62 s through the last update at 7.94 s.

[Play the timing and original audio locally](../../../scripts/speech/overlay/README.md#watch-the-measured-parakeet-replay).

## Five spoken languages with one pair of models

The phone replayed one FLEURS recording of sentence 1746 per language with
Nemotron 3.5 Q8 and SMaLL-100. English went to Spanish. The other four
went to English. The numbers show seconds from the start of each recording
to the first nonempty text event. A draft can change substantially.

| Speech | Auto CC | First translation before | First translation now | Explicit language |
|---|---:|---:|---:|---:|
| English | 1.77 s | 6.28 s | 2.52 s | 2.46 s |
| Russian | 1.76 s | 7.28 s | 3.20 s | 3.15 s |
| Arabic | 1.41 s | 6.54 s | 1.89 s | 1.79 s |
| Spanish | 1.77 s | 6.98 s | 2.21 s | 2.12 s |
| Mandarin | 2.07 s | 7.24 s | 2.84 s | 2.78 s |
| **Median** | **1.77 s** | **6.98 s** | **2.52 s** | **2.46 s** |

The [earlier Auto pass](data/nemotron-before.json) waited for a language
tag. Nemotron sometimes supplied that tag only at the end of a sentence.
The [updated Auto pass](data/nemotron-auto.json) could translate the
current words early because SMaLL-100 takes the target language alone.
The provisional translation is display-only. All five final translations
matched the earlier pass. [Explicit language results](data/nemotron-fixed.json)
provide a comparison using the same speech weights.

In a separate test, the five recordings played in order through one
recognition session with 1.5 seconds of silence between them. All five
nonempty finals had the right language. The last flush also emitted an
empty event. This test checks language changes between utterances. It
does not establish accuracy for spontaneous code-switching. For example,
the Mandarin speech model heard “volume” where the recording meant “shade”.
In Russian, SMaLL-100 omitted the clause about shade. In Arabic, it used
“photovoltaics” for “photosynthesis”.

## The translators on identical text

Each translator received three aligned public reference sentences in all
20 directions. This separates translation errors from speech recognition.
The median of 60 warm translations was **0.56 s for SMaLL-100 INT8** and
**4.25 s for Hy-MT2 1.8B Q4**. The latter had higher character overlap in
15 directions. Three short sentences per pair are too few to pick a
general quality winner. Character overlap cannot measure meaning reliably.

* For English to Spanish, SMaLL-100 produced “un chatro político” for
  “political chatter”. Hy-MT2 used “charla política”.
* For English to Russian, SMaLL-100 turned a pencil into a pen. Hy-MT2
  kept “карандаш”.
* For English to Arabic, Hy-MT2 replaced the Middle East with East Asia.
  SMaLL-100 kept “الشرق الأوسط”.

Each row shows median translation time and corpus chrF2 across the three
sentences. The scorer compares lowercase character sequences of length
one through six, omits whitespace and uses effective order. Compare two
models within the same row. Scores are not percentages of correct words.
See [SMaLL-100 outputs](data/small100.json) and [Hy-MT2 outputs](data/hy-mt2.json)
for the exact source text, predictions and references.

| Pair | SMaLL-100 | Hy-MT2 | SMaLL-100 chrF2 | Hy-MT2 chrF2 |
|---|---:|---:|---:|---:|
| en → es | 0.54 s | 3.63 s | 40.75 | 42.45 |
| en → ru | 0.59 s | 4.22 s | 60.10 | 76.71 |
| en → ar | 0.61 s | 4.02 s | 43.73 | 37.98 |
| en → zh | 0.48 s | 3.18 s | 30.78 | 29.60 |
| es → en | 0.58 s | 3.52 s | 48.42 | 54.82 |
| es → ru | 0.62 s | 4.89 s | 32.19 | 46.68 |
| es → ar | 0.58 s | 4.50 s | 34.53 | 37.25 |
| es → zh | 0.52 s | 3.71 s | 16.53 | 18.63 |
| ru → en | 0.65 s | 3.91 s | 62.04 | 62.64 |
| ru → es | 0.58 s | 4.74 s | 39.84 | 43.08 |
| ru → ar | 0.69 s | 4.79 s | 46.58 | 46.27 |
| ru → zh | 0.52 s | 3.95 s | 16.40 | 19.86 |
| ar → en | 0.51 s | 4.25 s | 51.50 | 67.15 |
| ar → es | 0.54 s | 4.93 s | 39.74 | 38.60 |
| ar → ru | 0.58 s | 5.23 s | 37.10 | 62.78 |
| ar → zh | 0.52 s | 4.25 s | 14.00 | 21.23 |
| zh → en | 0.52 s | 3.23 s | 50.33 | 57.38 |
| zh → es | 0.55 s | 4.27 s | 40.12 | 32.62 |
| zh → ru | 0.59 s | 4.37 s | 37.98 | 45.88 |
| zh → ar | 0.59 s | 4.37 s | 34.61 | 36.95 |

## Scope and reproduction

Android FOSS Debug on one Samsung SM-S908E, 29 December 2026.
Timed speech runs opened the speech model before the clock, replayed
16 kHz audio in real-time 50 ms chunks, and started the local translator
concurrently. The single-session language check ran without pacing.
Microphone capture, screen drawing and sustained thermal behavior were
outside the measurement. The text-only runs used one warm-up and recorded
model opening separately. Hy-MT2 ran later on a warmer phone. The device
reported thermal status 0 or 1 at the start and end of each recorded run.

[Commands and scoring](../../../scripts/speech/overlay/README.md).
Recordings and parallel transcripts come from [Google FLEURS](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd),
Conneau et al. (2022), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Hearth selected matched clips, normalized audio and removed spaces between
Chinese characters for the three text probes.
