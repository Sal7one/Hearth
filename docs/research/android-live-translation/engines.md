# First model ports • five work packages

[Plan](README.md) · [Code locations and semantics](android.md) · [Other runtimes](native-ports.md) · [Exit criteria](verification.md)

Each package is an experiment. Names below are research IDs, never persisted settings. The [pilot](pilot.json) pins the exact host files. Record a fresh manifest for each Android package. No commercial or redistribution clearance is inferred from access to a model. Preserve all upstream notices, conversion provenance and attribution. Keep weights separate from the APK.

## Shared prerequisites

- Build a tiny runner against the **same source and build flags as Android** for each native path. Expose input token IDs, control tokens, mask dimensions, first-step top tokens, generated IDs, stop reason, decoded text and memory high-water marks only on public fixtures. Keep normal user logs text-free. Where the arithmetic differs, quantify the first divergence rather than tolerating arbitrary output.
- Exercise the current pins first. The local llama.cpp tree at `64e9bceb2c3a856efed96feda784a50947049feb` recognizes the `plamo3` architecture, `qwen3` and the `minicpm5` pre-tokenizer. Its vocabulary loader fails with `unknown tokenizer: 'plamo3'`. A one-line alias in an isolated test allowed loading but did not establish tokenizer parity. Hearth's `CPP/translation/text_model.h` currently admits Gemma 3, Qwen3.5, HunYuan dense and specific Llama modes.
- Add explicit model families, source/target tables, prompt modes, stop tokens, license information and device policies in `JNI/TranslationCatalog.kt` and the session adapter. Avoid default Hy/Tencent metadata. Existing GGUF prompt protocol is 3 and CT2 protocol is 2. If semantics crossing the boundary change, version the protocol, fail clearly against an old library and test both sides. Keep old settings IDs stable.
- Add each experimental recipe and its fixture directory in isolation. One integration owner edits shared catalog, protocol and selection files. A real working slice uses the normal local opening path, translation bridge and existing UI. No model appears in production merely because it loads in a runner.

## E1 • Melser v67, compact Spanish

**Current status.** [Android setup and ZIP instructions](../../local-translation.md#melser-v67-english--spanish) cover the forward package. It uses the existing mode 6 INT8 path. The [Windows tests](host-experiments.md) found number, repetition and name errors. The reverse package and physical phone results are pending.

**Question.** Does a small, directional CT2 package free enough CPU for frequent translation previews without degrading the final Spanish? [English → Spanish](https://huggingface.co/melser/es-en-translate-tiny-en-es-v67) and [Spanish → English](https://huggingface.co/melser/es-en-translate-tiny-es-en-v67) are separate files. December 17 releases of Marian/OPUS students. The EN → ES card retains the v66 checkpoint. [Training and evaluation](https://github.com/nglmercer/es-en-translate). Apache 2.0 card. Check base model, corpus and redistribution notices.

1. Reconstruct `ctranslate2/tiny-en-es-int8/` from revision `43ef953b176c06f4b48fe30f9ce1eb068f917cb9`. Verify config, model.bin, shared vocabulary, source.spm and target.spm. The model alone is 71,044,937 bytes. For reverse, independently verify `c3481e131216d72444fdb998bf707d2f35e4d545`, direction and files. Never interchange tokenizers on the basis of filename.
2. Use `Ct2File.downloadUrl` for nested pinned files and deterministic package names. Map source.spm and target.spm to `src.spm.model` and `tgt.spm.model` only after digest checks. Test corresponding offline package mapping in `Ct2Archive.kt` and APP/translation/Ct2Package.kt. Reject missing, duplicate, reversed or stale parts.
3. Use the current flat `hearth-translation.json` root manifest and exact spec file set. Keep the 16-entry and 500,000,000-byte CT2 limits. Compare Hugging Face reference tokenization and detokenization with existing CT2 mode 6. Check add_source_eos=false, exactly one source EOS, decoder start, unknown-token handling, Spanish accents, punctuation, long lines and literal control-token text. Mode 6 covers QuickMT English ↔ Arabic and Melser's stored INT8 weights with separate source and target tokenizers.
4. Start with greedy INT8 on the current ARM64 path, one inter-op worker and the existing two-thread policy. Sweep one, two and four intra-op threads under simultaneous ASR. Log the selected computation type and compare `disable_unk` behavior and 128 vs existing longer decode cap. Fail truncated results.
5. **Beam 2 is separate research.** CTranslate2 at `8c8cab2a954810216a45d65c1b8d56839c846e5b` rejects the generation callback with beam size other than one in `src/decoding.cc`. The callback enforces cancellation and the deadline. Keep it. Only test live beam 2 after adding and validating cancellable search in a separately reviewed native patch. Never bypass the guard or present the Windows beam run as Android support.
6. Replay “Sahel”, “Romance language”, “no match for it”, reservations, false friends and insects. Identify whether a bad token, segmentation, quantization or the model caused each failure. Compare past and current Spanish specialists, Vox and SMaLL. Test reverse separately.

**Exit.** A verified package translates through an actual FOSS Debug overlay, releases cleanly and holds the original caption baseline. Retain as a small optional download if quality only clears a restricted role. Repeated dangerous omissions or unstable previews block promotion even if it is fastest.

## E2 • PLaMo 3 Sub 0.8B, bilingual subtitle history

**Question.** Does the preceding translated turn improve meaning enough to justify extra prompt work? [Subtitle adaptation](https://huggingface.co/17slever17/translate-plamo-3-sub-0.8b), [573,127,296-byte GGUF](https://huggingface.co/17slever17/translate-plamo-3-sub-0.8b-GGUF), [base model](https://huggingface.co/pfnet/plamo-3-translate-0.8b). December 9, PLaMo Community License. Check adaptation and base rights separately. All five languages are listed. Fine-tuning emphasis varies by language.

1. Trace b13793's exact embedded PFML3 output for all five source and target codes. Map Mandarin text to `zh-hans`. Verify the BOS policy, dataset tag, alternating input/output records, language keys, message delimiters, empty final output header and termination. No automatic Japanese/English switch. Pin golden UTF-8 and token ID fixtures.
2. Add a dedicated prompt builder with trusted control tokens and separately encoded **literal** source and prior translations. Do not pass one composed untrusted string with special-token parsing enabled. Test literal PFML tags, fake assistant text, quotes, emojis, bidi controls and malformed/truncated bytes. Reject invalid requests without emitting partial successes.
3. Start with CPU, greedy and no prompt reuse. The measured file has sliding-window attention. Respect `llama_model_n_swa()` and the existing cache guard. The Android path has a 2,048-token context with space reserved for 384 generated tokens and its own byte limit. Calculate the actual available space after framing. Never copy b13793's 4,096 setting without a memory trial.
4. Run current-line only, one prior pair and two prior pairs on the **same** clips. Compare correct previous translations, the model's own previous outputs and a deliberately wrong earlier translation. Keep these scores separate. Compare with the base PLaMo model at similar quantization to isolate the subtitle fine-tune.
5. Validate gender, referents, omitted subjects, place names, mixed scripts and source changes. History must affect the new line only. Require model-facing inputs for both bat meanings and the doctor examples. Measure overcorrection when the previous turn is irrelevant. Do not infer personal attributes in the app.
6. Run finals first. Enable known-source previews experimentally only if the worker can keep up. Record how often the history revision changes between a draft and its final. Try the paired model on finals alone before testing two resident models.

**Exit.** Compare 20 explicit directions and all five Auto sources. Publish changes helped, harmed and unchanged, plus latency, memory and cancellation cost. If history adds no reliable benefit, keep it disabled even if the underlying model qualifies for stateless translation.

## E3 • VoxNexus 0.6B INT4, new encoder-decoder path

**Question.** Can the small cross-attention decoder sustain multilingual previews alongside ASR? [Publisher](https://huggingface.co/voxnexusai/VoxNexus-MT-0.6B), [sherpa export](https://github.com/k2-fsa/sherpa-onnx/releases/tag/mt-models), [reference loop](https://github.com/k2-fsa/sherpa-onnx/blob/master/scripts/voxnexus_mt/test_onnx.py), [distribution discussion](https://huggingface.co/voxnexusai/VoxNexus-MT-0.6B/discussions/1). Keep the VoxNexus community and Gemma terms, attribution, registration and commercial review together. No auto-bundling. Powered by VoxNexus.

1. Start with the exact 402,992,503-byte archive. Verify both ONNX graphs, tokenizer.json, tokenizer config, notices and 468,433,584-byte shared_weights.data individually. Budget compressed, unpacked, update and mapped sizes separately. Reject references outside the package. Do not duplicate external data into a Java byte array.
2. Build a graph-open test on the bundled ORT, then run one token on each supported ABI. The observed library was ORT 1.20.0, versus Windows 1.32.0. Verify opset 21, IR 8, actual kernel types and shapes for MatMulNBits and GatherBlockQuantized. Strings in a binary are insufficient. If incompatible, compare a validated re-export, a shared ORT upgrade with all consumers tested, and the [publisher runtime](https://github.com/VoxNexusAI/voxnexus-mt.cpp) for separately licensed GGUF. Record size and regression cost before selecting a path.
3. Use a distinct native session and graph schema. Reuse environment lifetime, cancellation and error patterns from CPP/marian. Its fixed attention constants do not describe this graph. Read decoder metadata, verify expected layer/head/cache dimensions and check allocation products before allocating. Avoid shipping another ORT copy.
4. Map en/es/ru/ar/zh to `eng_Latn`, `spa_Latn`, `rus_Cyrl`, `arb_Arab`, `zho_Hans`. Resolve exact source and target special IDs. Encode BOS, source tag, target tag, literal token IDs and EOS. Verify tokenization against the saved tokenizer, including normalization and special-looking user text. Never assume compatible SentencePiece files.
5. Run the encoder once per changed source. Keep cross-attention K/V for that request. Allocate self-attention cache with verified shape, start at decoder_start_token_id, increment offset and greedily select tokens through EOS. Bound token count and deadline. No stale cache across lines. Check cancel between calls and verify termination of a slow graph. Compare fresh vs reused buffers and two concurrent opens for memory safety.
6. Measure encoder, first token, decode loop, copies and peak memory separately. Try shared file mapping, reusable buffers and per-op thread tuning only after reference parity. Treat visible targets and source auto-detection separately. Explicit language tags are required by this export.

**Exit.** Every advertised pair completes, unsupported tags fail before inference, corrupted graph packages fail atomically, and memory remains stable under repeated switch/cancel. Compare direct EN → AR geography and ES → EN subject changes. Qualify fixed-source live, multilingual final or opt-in import individually.

**Packaging and interruption.** The measured archive is a tar.bz2. Use a reviewed offline conversion with an explicit file allowlist and bounds on path and expanded size. Produce a purpose-specific Android ZIP with a root identity manifest, exact external-data filenames, terms and notices. Record separate archive and component digests. Do not feed the tarball to CT2 or Marian. For a request-scoped abort, evaluate independent ORT RunOptions per call. If unsupported, discard obsolete results and measure drain time. The existing Marian session's permanent cancellation cannot serve as a reusable abort.

## E4 • Zhiyi V5-1226, short source context

[December 26 model](https://huggingface.co/zhiyi-ime/zhiyi-ime-translator-0.5B) · Apache 2.0 · 321,517,856-byte Q4_K_M · Qwen3 architecture with qwen2 pre-tokenizer. Covers EN/ES/RU/ZH in this project. Exclude Arabic.

1. Pin the plain GGUF without the part-of-speech metadata. Implement the exact publisher ChatML instruction, full English language names, optional preceding source field and final assistant newline. No Qwen3.5 thinking block. Verify `<|im_end|>` is encoded as a trusted terminal.
2. Run 0, 40 and 80 Unicode code points of immediate preceding source. Omit the field at zero. Never include the current text in its own context or a translation in the source field. Guard against history leaking into output.
3. Test all 12 pairs, ambiguous fragment and full-sentence controls, false friends, short numeric captions and invalid source settings. Include the failed bat example. An accepted “Text” language name is insufficient to enable unidentified Auto drafts.

**Exit.** Require a measurable advantage over Sub or Vox on a specific pair or resource constraint. Otherwise retain the fixtures and report the failed hypothesis.

## E5 • MiniTranslator 2B, larger quality comparator

[Publisher instructions](https://huggingface.co/Caldalis/MiniTranslator-2B) · [GGUF](https://huggingface.co/Caldalis/MiniTranslator-2B-GGUF) · November 20 · 1,561,318,176 bytes. Apache 2.0 with MiniCPM5 attribution. All five languages listed.

1. Confirm `general.architecture=llama` and the distinct `minicpm5` tokenizer. b8994 failed at that tokenizer. b13793 succeeded on Windows. Exercise the current native pin before changing dependencies. Do not route as EuroLLM or Riva.
2. Compare the embedded template with reference user messages, full language names and reasoning disabled. Test genuine stop IDs, absence of thinking text, language adherence and prompt echo. Preserve uncommon Unicode sequences.
3. Measure cold start, simultaneous memory pressure, time to first token and full output with zero prior pairs. Run all 20 directions and blind-review cases where smaller models fail. Screen for final-only use first. Benchmark accelerated backends separately if CPU is too slow.

**Exit.** Retain only where a repeatable quality win justifies additional RAM, battery and latency. An Android “too large” result is useful evidence. Do not hide the cost behind a faster speech preset.
