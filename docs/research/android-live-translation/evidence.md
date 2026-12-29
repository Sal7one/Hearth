# Evidence, model identity and limitations

[Plan](README.md) · [Structured observations](pilot.json) · [How to rerun and extend](verification.md)

Use this packet to decide which experiments deserve engineering time. None of these measurements establishes a new Android default. The previous PC comparison depended on ignored files under `build/overlay-voxnexus/`. The JSON here preserves the public test texts, per-line outputs and timings, software-independent model identifiers, and context examples. It contains no model weights, device serials, keys or private conversations.

## 1. Reproduce the current phone baseline first

The original experiment ran on a Samsung Galaxy S22 Ultra SM-S908E, Android FOSS Debug, with local SMaLL-100 INT8. The clock starts at the first audio chunk. The endpoint is an application event. The display compositor, live microphone and long-session heat are outside this test. Each paced session started with speech ready and could prepare translation while audio arrived.

| Test | Current observation | What it constrains |
|---|---|---|
| Parakeet 110M Q8, English → Spanish, seven clips, Auto with drafts | 1.43 s first original, 2.07 s first Spanish, **344 ms median paired delay**. Spanish arrived before the first English final in all seven. One delay was 2.12 s. | Compete with the updated draft scheduler. The older 2.27 s and 540 ms run is historical. Investigate the slow first clip separately. |
| Nemotron 3.5 Q8, five clips, automatic source | First CC median 1.77 s. First translation median 2.52 s with target-only preview vs 6.98 s waiting for a tag. Explicit-language run 2.46 s. | Treat source identification as a measured stage. Five different recordings of one sentence cannot establish switch accuracy. |
| Parakeet original captions only | Prior Auto sweep produced 14 word errors on 140 words vs 38 for Eager with a similar first-text time. | Keep the same audio, speech settings and final transcript when measuring a translator change. |
| Direct text translation, 60 requests after warm-up | 563 ms median SMaLL-100 and 4,254 ms Hy-MT2 Q4 on this phone. | These are whole text calls. The overlay can start a shorter draft earlier. The Hy run was later and warmer. |

Subtract timestamps **per clip**, then take the median. The difference of two independent medians answers another question. Do not turn the 344 ms historical result into a universal budget.

Original local records are under `docs/benchmarks/2026-12-29-android-overlay/`. Read `multilingual.md` before `README.md`. The updated logs are `data/parakeet-live.json`, `nemotron-auto.json`, `nemotron-fixed.json`, `small100.json` and `hy-mt2.json`. The full draft and queue histories remain in those logs. The portable JSON retains the first and last event times for the two updated live runs.

## 2. Windows screening

The inputs in **caption replay** were the ten final English lines produced by the seven Samsung Parakeet recordings. The inputs in **reference translation** were clean parallel transcripts, three distinct FLEURS sentence IDs (1871, 1880, 1957) in every tested direction. Neither test involved running the new engines on a phone. Timings in the two columns are different workloads.

| Candidate | Median of 10 English → Spanish caption calls | Median reference call | Reference requests | Main limitation |
|---|---:|---:|---:|---|
| Melser v67 greedy | 29.7 ms | 21.2 ms | 3 | Only EN → ES tested. The Sahel became “safeón”. |
| Melser v67 beam 2 | 36.3 ms | 26.3 ms | 3 | Android callback incompatibility. Same geographic error. |
| VoxNexus INT4 | 237.8 ms | 184.5 ms | 60 | Translated “dragonflies and mayflies” as two instances of “libélulas”. |
| Zhiyi V5-1226 Q4 | 248.1 ms | 204.5 ms | 36 | No Arabic. Correctly distinguished bank senses, then turned a flying bat into a turtle. |
| PLaMo 3 Sub Q4 | 309.4 ms | 217.0 ms | 60 | Translated Romance language as “idioma romántico”. Paired context cannot reliably fix a missing source word. |
| MiniTranslator Q4 | 972.6 ms | 736.8 ms | 60 | Correct on “lengua románica”, left “mayfly” untranslated. |

Host was a Ryzen 7 7800X3D, CPU only, four inference threads, single requests and a warm-up. Context was off for the table. All times include per-call tokenization and decoding. GGUF times also include a loopback HTTP round trip. The runs were sequential exploratory measurements with different runtimes, incidental machine load and no repeated randomized trials. Do not publish a speedup ratio or extrapolate to ARM.

| Match on the same three references per direction | Result |
|---|---|
| Vox vs SMaLL-100 | Higher character overlap in 17 of 20 directions |
| Vox vs Hy-MT2 | Higher in 11 of 20 |
| Sub vs SMaLL-100, Hy-MT2 and Vox respectively | Higher in 16, 10 and 10 of 20 |
| Mini vs Vox | Higher in 4 of 20 |
| Zhiyi vs Vox | Higher in 5 of the 12 directions both covered |

The metric is corpus chrF2, lowercased, whitespace removed, character orders 1–6, effective order. A larger score means closer spelling to the reference. The small set, language-specific segmentation and alternative valid translations preclude a general ranking. A name, number or negative can be wrong even with a high score. Compare within one direction. No translation quality percentages should be derived from these counts.

## 3. Reproduction details

- **GGUF** used one local llama.cpp server slot with zero GPU layers, greedy decoding, prompt caching and at most 128 generated tokens. Sub and Mini used b13793, context 4,096 and reasoning off. Sub used the embedded template with explicit source and target, `zh-hans` for Chinese. Mini used the publisher's English target-only instruction. Zhiyi used b8994, context 2,048 and the raw publisher prompt. Never treat these host context limits as Android capacity.
- **CT2** used CTranslate2 4.9.5, SentencePiece 0.2.3, integer weights, one inter-op thread, source pieces plus one EOS, target detokenization and a 128-token cap. Run beam 1 before 2 per line. Dormant settings in Hearth may affect unknown tokens and length limits.
- **Vox** used ONNX Runtime 1.32.0, one inter-op thread and tokenizers 0.23.2. The [sherpa conversion](https://github.com/k2-fsa/sherpa-onnx/releases/tag/mt-models) ran directly through the graphs with explicit source and target tags and greedy output through EOS. The measured export is separate from the publisher's QAT GGUF and proprietary SPT1.
- **Paired history** used earlier finalized lines from the same clip and the model's own previous translations. Only three later lines had history. Zhiyi received only earlier source text. Ten separate handwritten bilingual context probes used supplied translations. Keep these three kinds of history distinct.
- **Error attribution** on clip 1738 matters. Parakeet delivered “T Rex would.” and “no match for it.” The joined replay still missed “be”. The hand-corrected experiment added “be” and changed punctuation. This is evidence for a source boundary investigation. No automatic insertion of missing words is proposed.

## 4. Portable data contract

`pilot.json` is a research snapshot. Do not wire it into production downloads. All file lengths are bytes. Digests identify exact artifacts for reconstruction. Any new conversion needs its own digest.

| Field | Contents and audit check |
|---|---|
| `windows_artifacts` | Five model sources, pins, files and SHA-256. The Vox release tag can change, so compare the archive digest as well as the extracted files. Melser filenames are relative to `ctranslate2/tiny-en-es-int8/`. |
| `android_pins`, `android_events` | Hashes of the observed main weights and selected event times in ms. Runtime manifests and tokenizer files still require separate verification. |
| `references`, `directions` | Three reference IDs × five languages. Each directed pair has tests keyed by engine, three predictions with individual times, and one corpus score per engine. Missing entries mean untested or unsupported. |
| `captions` | Ten ordered, zero-based lines from seven clips. Match by clip and line. Each has one saved Android output and six host configurations. `history_windows` appears only when an earlier line exists. |
| `controlled_sub`, `controlled_zhiyi` | Handwritten examples and controls, including manual repairs explicitly separated in `joined`. Inspect every output, including errors. |

**Provenance.** [Google FLEURS, Conneau et al. (2022)](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Selected aligned normalized transcripts, removed inter-character Chinese spaces for the three text probes and transcribed the English clips with Parakeet. Predictions are machine outputs. Powered by VoxNexus. Model links and terms are in [first model ports](engines.md).
