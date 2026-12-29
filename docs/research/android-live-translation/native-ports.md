# Native runtime investigations and additional engines

[Plan](README.md) · [First model ports](engines.md) · [Evidence requirements](verification.md)

These candidates have no new Android measurements in this packet. “Port” means taking responsibility for the weight format, tokenizer, incremental state, Android package, timing, error paths and ongoing upstream compatibility. Some candidates need only a small adapter. Others need a decoder or new operator kernels. Do the smallest experiment that identifies which case applies.

For each candidate, record the upstream revision, terms for code and weights separately, actual download bytes, active working set, supported directed pairs, conversion loss and artifact hashes. The dates below identify the releases or uploads inspected, not necessarily the age of underlying training data. Treat all file metadata as untrusted. Do not execute downloaded model code unreviewed.

## N1 • QingYi-MT 2, first independent ARM port

[December 21 release](https://huggingface.co/maximeIci/QingYi-MT-2-494M) · [reference C++](https://huggingface.co/maximeIci/QingYi-MT-2-494M/tree/main/runtime) · [turbo sources](https://huggingface.co/maximeIci/QingYi-MT-2-494M/tree/main/turbo) · [publisher measurements](https://huggingface.co/maximeIci/QingYi-MT-2-494M/blob/main/REPORT.md). MIT card. English ↔ Chinese only. Pin `c38311c596bb4d3024908a19c1f10bb35ea58570`. Each variant has 138,593,536 bytes of packed weights and an 804,478-byte SentencePiece model plus a tensor manifest.

1. Import **Final** as the primary experiment. Treat Base as an independent control. Preserve attribution and the manifest version. Hash every file and verify expected tensor names, lengths, shapes, scales, padding and offsets before mapping. Reject a Base/Final mixture.
2. Compile the portable C++17 implementation for a host. Trace the normalization, direction marker, tokenizer, encoder output, decoder start, beam rules, stopping criteria and detokenization. Save reference vectors in both directions. Separate model math from CLI parsing.
3. Build a CPU-only ARM64 target under a dedicated CPP directory. Use one frozen model mapping per session, bounded reusable scratch and existing JNI conventions. Compare the scalar path to the host before enabling accelerated kernels. Avoid copying packed weights or materializing a full floating-point matrix per request.
4. Integrate turbo in a separate compilation unit. Verify how five ternary values are packed, quantization groups, row strides and tail handling. Test all legal packed codes against an independent scalar unpacker, random extremal inputs and lengths just below/above block boundaries. Compare dot products, intermediate scales and logits. Gate optional instructions at runtime. An older phone must retain a safe path.
5. Compare identical Final weights with scalar and accelerated kernels, holding thread count, decoding and source constant. Then vary one/two/four threads, greedy vs the publisher beam setting and optional batching. Report individual translation differences, not just throughput. Test both directions on short speech, mixed Latin/Han text, names, numbers, Simplified vs Traditional, and split ideographs.
6. Profile packing cost, per-layer time, bandwidth, tokenizer and JNI calls before writing another kernel. Add a cooperative cancellation point at a bounded block interval and between decoding steps. Check reopen after cancellation and resource release on failed validation.

**Decision.** Advance the fast path only after reference parity or a fully explained numerical difference with passing language review. Compare with SMaLL-100, Vox and Sub in both directions. Retain the scalar path if faster kernels regress quality. Do not transfer upstream latency from another model variant or phone.

## N2 • RWKV-7 1.5B Translator, recurrent Android backend

**On hold.** First demonstrate conversion with the existing llama.cpp RWKV-7
support and compare tokens against the publisher. The [format audit](host-experiments.md#port-feasibility-checks)
found no compatible tensor checkpoint in the inspected file set. The steps
below describe a fallback investigation if conversion proves impractical.

[December 29 model](https://huggingface.co/RWKV-OpenWorks/RWKV7-1.5B-Translator) · [publisher runtime](https://github.com/w1c2j3/rwkv-translator). Apache 2.0 model card. Pin `817318feb84f86603d8b7e4a4688c3e90bd0ea99`. English ↔ Chinese plus Japanese → Chinese. The 1,714,218,655-byte W8A16 artifact targets CUDA. Android work starts with compatibility and memory.

1. Extract an independent format description from the upstream loader, including header, per-row scales, element type, packing, vocabulary bytes, special tokens and source prompt. Check version, dimensions, integer overflow and offsets. Reject unknown variants. Audit runtime source terms independently.
2. Generate reference traces on a supported host for short punctuation, multilingual characters, long source and common prefixes. Record layer states after selected tokens, logits, sampling policy and EOS. Use an authorized existing machine or a portable reference. Host CUDA is not an Android dependency.
3. Implement a small scalar reference for **one block** before porting the network. Compare time-mix, channel-mix, normalization, recurrent state update and output projection. Record the precision of each reduction and feedback buffer. Resolve drift across hundreds of steps before optimizing.
4. Estimate resident weights, scratch, logits, per-layer state and optional checkpoints. Test with a resident speech model under sustained memory pressure. If it cannot coexist, stop the phone experiment with measurements. Avoid an implicit cloud fallback.
5. Add ARM64 row-wise INT8 matrix-vector products with FP32 reference accumulation. Evaluate NEON, then dot-product variants with safe fallback. Prove a fresh independent line produces the same tokens after any preceding conversation. Recurrent state must be reset between requests unless the model specifically supports continued input.
6. For partial source experiments, checkpoint at an exact **source token** prefix, re-tokenize all changed text and restore only a true shared prefix. Never resume from generated target state. Bound checkpoint count and compare to complete recomputation after “can” → “can't”, punctuation edits and language changes.

**Decision.** Constant recurrent state does not establish low latency or true simultaneous translation. Require real gains in translated updates per CPU second after checkpoint and recovery overhead. Keep a clean CPU baseline even if a future Vulkan path is compelling.

## N3 • Confucius4-T3PO, incremental translation policy

[December 22 paper](https://arxiv.org/abs/2612.36232) · [upstream](https://github.com/netease-youdao/Confucius4-T3PO) · [Apache 2.0 GGUF](https://huggingface.co/netease-youdao/Confucius4-T3PO-GGUF/tree/main). A 14B model with an approximately 10.5 GB minimum official GGUF. English ↔ Chinese is the demonstrated scope. Use as a reference for Android scheduling. Keep the full model out of the default phone package.

1. Replay timestamped, changing Parakeet text through a host-only trace simulator. Separate source words merely visible from those stable across observations and those confirmed by ASR. Real ASR can retract earlier words. Never make an irreversible send on the strength of an arbitrary partial.
2. Model two actions, read another stable source unit or emit a target span. Track source consumed, source revision, committed target boundary, tentative suffix, waiting time and forced flush. A sentence end, explicit stop and silence must have distinct behavior. Reject invalid actions and bound stalls.
3. Compare current full-draft retranslation, fixed word delays, agreement across consecutive translations and the learned reference where available. Word splitting needs language-specific handling for Chinese. Test a configurable agreement policy first without a new model. Stable display spans stay provisional until settlement.
4. If revised speech conflicts with emitted content, invalidate the affected visual span and retranslate from a verified boundary. Keep an audit count of changes to allegedly stable words. An imperfect source must never trigger irreversible TTS or duplicate history.
5. Measure useful first words, stable-prefix length, target erasures, average lag and final adequacy. Test copied source, empty replies and long waits. Later PC-assisted operation would require explicit pairing, privacy and network policy work. Keep this experiment on local fixtures.

**Decision.** Adopt only the policy that improves the held-out phone replay without increasing meaning errors or starving speech. Credit a small-model policy experiment separately from running the published T3PO weights.

## N4 • Liquid LFM3, Arabic and English

[December 13 bilingual GGUF](https://huggingface.co/logand166/LFM3-1.7B-EN-AR-Q4_K_M-GGUF) · [fine-tune](https://huggingface.co/logand166/LFM3-1.7B-EN-AR-DPO). The Q4 file is approximately 1.10 GB. Review Liquid's terms before any catalog decision.

1. Pin the checkpoint, inspect its exact GGUF architecture and prompt, then test whether the pinned llama.cpp recognizes all operators. Keep a separate prompt mode. If layers are unsupported, capture the first failing tensor/operator and build a block-level reference before considering a runtime update.
2. Check Arabic tokenization, dialect words, English loanwords and generated language. Verify any recurrent or convolutional state resets between unrelated lines. Test translated output with optional reasoning disabled where supported. Reject instruction echoes.
3. Compare both directions with QuickMT, Jisr where the direction matches, SMaLL, Hy-MT2, Vox and Sub. Tag Modern Standard Arabic, Saudi colloquial and Egyptian samples independently. Ask native reviewers to score meaning and register separately. Include Arabic-Indic digits, names, place names, negation and RTL mixed with Latin units.
4. Reproduce the Middle East → East Asia failure case, user-facing captions and long-pause switches. Run Arabic speech through a multilingual or Arabic-capable recognizer. Use English Parakeet only on the English-input direction.

**Decision.** Qualify each direction and target variety separately. A bilingual card alone cannot justify a Saudi dialect label. Keep this a deliberate phrase option if fast previews are not viable.

## N5 • Helsinki Marmot, modular translation

[December 8 checkpoint](https://huggingface.co/Helsinki-NLP/marmot-16B-270M) · [MAMMOTH](https://github.com/Helsinki-NLP/mammoth). Pin `95089a728eec765cab9b8d9ba254356e68891ec7`. No explicit model license was identified in the inspected card. Record the rights decision before redistribution. Do not equate the library license with the weight terms.

1. Parse the published configuration as data. Map English, Arabic, Russian, Spanish and Chinese to the correct source and target component names, including `zho` vs `zho_Hans`. Reconcile the advertised direction table with actual files. The inspected table lists 18 trained directions among the 20. Arabic ↔ Chinese is zero-shot and disabled initially.
2. Generate a dependency graph for EN → ES, then EN → AR and a secondary non-English pair. Include tokenizer, source and target embeddings, encoder stacks, decoder stacks, wrappers and tied weights. Sum unique bytes, incremental download per language and actual peak resident bytes. Never assume the model name equals the working set.
3. Compare assembling a static per-pair model offline with dynamic shared components. Start with an export of one reviewed direction to an existing backend if graph parity permits. Otherwise build a small native Transformer runner and test positional encoding, attention masking, normalization, tied projections and beam scoring against upstream.
4. Give shared components content-addressed identities. Install complete dependency sets in a transaction. Validate reference counts on upgrade/delete, retain components used by another pair, pin active mappings through inference, and test a crash before activation. Do not introduce a shared package manager until savings are established.
5. Quantize and remeasure only after a floating-point reference works. Compare initial installation size, extra pair size, switch time, download recovery and quality with two independent bilingual packages and a single multilingual model.

**Decision.** Advance if measured savings justify the additional lifecycle and format maintenance. Keep zero-shot results separate from trained directions. Unresolved distribution rights mean no public weights or install shortcut.

## N6 • versorMT-EU10, small shared European engine

[November 25 release](https://huggingface.co/software-mansion/versorMT-EU10) · [Software Mansion AI license](https://ai.swmansion.com/license/v1.0). Pin `11ebda936392a389bda04e6fd4a04c6799355fbd`. Of the five requested languages it covers English and Spanish. It is a 45M model across ten European languages.

1. Verify the published XNNPACK INT8 program (86,202,624 bytes), tokenizer and operator set against a pinned Android ExecuTorch runtime. Measure incremental compressed APK size, dependency duplication, native alignment and startup. Prototype in a separate build target first.
2. Record language ID mapping, source and target embedding rotations, post-encoder transformation, direction selection, masks, tokenization, beam 4 and repeat blocking in a reference. Compare greedy, beam 2 and reference search only with cooperative cancellation.
3. If the runtime dependency is excessive, test the smaller published INT8 tensor format with a custom C++ projection and decoder. Derive scale/layout from the actual format. Do not assume the browser artifact is interchangeable with the XNNPACK program. Compare operator outputs against FP32 and INT8 separately.
4. Benchmark both English–Spanish directions against Melser and the generalists. Include the cost of a second Melser package in storage comparisons, and count native runtime overhead even if other model downloads are optional.

**Decision.** Prefer the smallest verified end-to-end installation for equivalent quality and latency. Keep this optional if it only wins when users select several European languages.

## Additional candidates and controls

These are tracked follow-ups. Each starts with a short verification report. Allocate more time only where it can change an Android decision.

| Candidate | First test | Condition for expanding scope |
|---|---|---|
| [Hy-MT3 1.8B](https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF) | Pin the Apache 2.0 release, verify architecture and prompt separately from Hy-MT2, test reduced quants on fixed pairs. Read the earlier Mac experiment in `docs/benchmarks/2026-12-14-caption-translation.md`. | Enough Android quality gain to overcome queue delay. Never transfer Mac timing to this phone. |
| [Wren Translate 270M](https://huggingface.co/ELEJOAI/Wren-Translate-270M-6L) | Verify gated access, evaluation rights, tokenizer and export requirements. Do not bypass a gate. | Authorized evaluation and a reproducible advantage over the smaller local alternatives. |
| [Jisr dialects](https://huggingface.co/oddadmix/Jisr-MT-50M-AllDialects) and [reverse](https://huggingface.co/oddadmix/Jisr-MT-50M-Dialects2En) | Audit existing CT2 and Saudi `ars` paths. Compare dialect markers and MSA handling. Fingerprint mirrors before naming a new model. | Fill a real directional gap or improve a measured weak dialect. Avoid duplicate December reuploads. |
| [Miscovery Arabic/Egyptian → English](https://huggingface.co/miscovery/arabic-egyptian-to-english-77m-ct2-int8) | Inspect pinned CT2 INT8 tokenizers, EOS and source normalization. Compare Egyptian and MSA independently against Jisr. | A clear win on its actual variety without mislabeling Saudi performance. |
| [SIYAQ](https://huggingface.co/rassmos/siyaq-transformer-en-ar) and [AraT5v2](https://huggingface.co/NAMAA-Space/alexandriax-arat5v2-base) | Review model rights and reference code first. Check SIYAQ's custom pre-norm decoder with and without drafter. Check AraT5's dialect prefix and T5 relative position bias. | Verifiable rights and dialect gains beyond existing CT2. Keep SIYAQ off the catalog with unspecified terms. |
| [FeishengMT](https://huggingface.co/hsilvosa/feishengmt-v2-1.2B) | Compare its Chinese source context and glossary protocol with Sub on names and series vocabulary. | Speech-domain evidence for a Chinese-source specialist. Literary scores alone are insufficient. |
| [Qwen-MT Flash](https://docs.qwencloud.com/developer-guides/text-generation/qwen-mt) | Use a fake provider to test output deltas, timeout, cancellation and translation memory. Keep real evaluation optional, explicit and separate. | A later network-enabled experiment with consent, credentials and a spending limit. No provider key in the benchmark. |
| [Babelfish-SimulST](https://huggingface.co/timekettle/Babelfish-SimulST) and [LIVoice-Simul-4B](https://huggingface.co/tencent/LIVoice-Simul-4B) | Compare incremental audio input and commit policy on paper with N3. They replace part of the speech path. | Separate audio investigation with its own original captions and timing controls. Do not count these as Parakeet text translators. |

**Existing controls.** Inventory actual installed artifacts and direction checks in `TranslationCatalog.kt`, `Ct2Catalog.kt`, Marian packages and Play-only ML Kit before the experiment. Include QuickMT, SMaLL-100, Jisr, direct Marian and clearly labeled English pivots. Use HY-MT1.5, Hy-MT2, TranslateGemma, MiLMMT-46, Index-Translate 2B, EuroLLM and the existing English-paired Riva Translate 4B v2 as applicable. Pick the strongest available local baseline per pair and the existing user default. Avoid benchmarking every quantization before a family shows value. For prior rejected compact engines check `docs/research/compact-translation.md` before duplicating work.
