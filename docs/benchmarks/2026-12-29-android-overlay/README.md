# Samsung Galaxy S22 Ultra · Android overlay replay

See the [follow-up live translation tests](multilingual.md) for the newer draft
scheduler, five-language Auto and the comparison with Hy-MT2. The results
below record the original timing and context tests for comparison.

**For English on this phone, start with Parakeet TDT-CTC 110M Q8, Auto
and live drafts on.** To see Spanish too, select English as the spoken
language, Spanish as the target, local SMaLL-100, both languages visible
and sentence context on. [Timing choices for all Android models](../../android-overlay-timing.md).

These are development measurements from a Samsung SM-S908E on 29 December
2026. They cover one phone, seven short recordings and a small translation
exercise. The phones of other users may behave differently.

## When do the first words appear?

The test fed 55.96 seconds of [English speech](../2026-12-29-android-speech/data/bench-en.tsv)
in 50 ms chunks paced to the clock. The first text may be tentative.
Accuracy counts only final words. Times are medians from the start of a clip
to a nonempty event on the Android main thread. Each row uses the same 140
reference words and the same model.

| Parakeet 110M timing | First text | First final | Word errors | WER | Inference across all clips |
|---|---:|---:|---:|---:|---:|
| Auto, 6 s maximum, drafts | 1.42 s | 6.32 s | 14 | 10.0% | 8.20 s |
| Eager, 1.2 s | 1.42 s | 1.42 s | 38 | 27.1% | 4.96 s |
| Responsive, 2 s | 2.15 s | 2.15 s | 41 | 29.3% | 4.18 s |
| Patient, 12 s | 7.55 s | 7.55 s | 13 | 9.3% | 3.25 s |
| Control, 6 s, drafts disabled | 6.35 s | 6.35 s | 14 | 10.0% | 3.52 s |

The fixed presets here use the earlier finals-only behavior for comparison.
New manual windows can allow previews too. Auto and its six-second control
returned identical final text on all seven clips. Eager and Auto gave
nearly identical time to first text. Auto made 24 fewer errors but took
more processing. It revised some early words. Of 29 words in initial drafts,
24 matched the start of the corresponding final after normalization.
For example, “Well, no one knows” became “While no one knows for certain…”.

These numbers exclude loading the speech model. Sessions reopen between
clips, so the test does not characterize prolonged load or battery drain.
[Timings and transcripts](data/events.jsonl) · [Summary](data/summary.json)

## What does translation context change?

A second test supplied ten English fragments 900 ms apart to Hearth's
overlay controller. It used local SMaLL-100 INT8 and Spanish as the target.
Each pass tested both settings, with the order reversed on pass two.
The in-memory history writer checked which translations settled.

| Across two passes, after warm-up | Context off | Context on |
|---|---:|---:|
| Median time to publish the incoming original | 6.0 ms | 8.6 ms |
| Median time to a visible translation update | 193 ms | 267 ms |
| Translation updates per pass | 10 | 10 |
| Settled translations per pass | 10 | 4 |

The times above start **after** the recognizer supplies a fragment.
Context preserved immediate access to the original. It allowed the translator
to revise incomplete thoughts instead of speaking or storing every fragment.
For “Please turn off the” followed by “light.” the independent translations
were “Por favor apague el” and “luz.” Together they became “Por favor apague
la luz.” Both runs gave the same final strings.

For “I need to book a table for two”, context fixed the isolated “Libro A”
but the complete result still used “hacer una mesa” instead of “reservar una mesa”.
This exercise tests behavior and illustrates individual errors. It is too
small to estimate general translation accuracy.

[First pass](data/context-1.json) · [Reverse order](data/context-2.json)

## How fast do English and Spanish arrive together?

For a third test, the phone replayed the seven recordings through Parakeet
110M Q8 on Auto and the Android overlay controller with local SMaLL-100 INT8
and sentence context enabled. The speech model was already open at the start
of each clip. The translator could start while speech arrived.

| Event | Median | Range |
|---|---:|---:|
| First English text from the start of the clip | 1.43 s | 1.32–2.99 s |
| First Spanish text from the start of the clip | 2.27 s | 1.78–3.73 s |
| Delay from first English to first Spanish within each clip | 0.54 s | 0.46–2.30 s |

The last row uses paired times for each recording. The first words in
either language can change. The last translated history update came a
median of 0.40 s after the last audio chunk. In some recordings a pause
closed the phrase before the recording ended. All seven produced translated
history without saving provisional drafts or duplicating final translations.

These tests ran in Android FOSS Debug, with prerecorded audio and no
network service. They measure app events. Microphone capture, drawing
the overlay on screen and long conversations still need separate testing.
The speech-only sweep preceded a change that lets users toggle drafts
during recognition. The context and combined runs used the updated build.

[Combined replay events](data/combined.json) · [Run and rescore the tests](../../../scripts/speech/overlay/README.md)
