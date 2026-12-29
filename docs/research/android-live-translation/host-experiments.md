# Windows translation experiments for Android

**Try Melser v67 for English → Spanish on the phone first.** It took 42 ms per sentence at the median on Windows, compared with 229 ms for SMaLL-100 on the same 100 inputs. Keep the multilingual baseline available. Melser mangled a place name and got stuck repeating characters on another sentence.

These are saved Windows CPU runs. They measure translation of supplied text, including some text from [recorded Parakeet events](../../benchmarks/2026-12-29-android-overlay/data/parakeet-live.json). They establish no Android latency, heat, battery or speech recognition improvement. See [the earlier phone results and pilot](evidence.md) for the separate Samsung baseline. Each table compares runs within one harness. Thread settings, runtimes and inputs differ across tables.

## English → Spanish

CTranslate2 4.9.5, four threads, INT8, 100 FLEURS text inputs, 384 output token limit. Melser disabled unknown tokens. All three runs finished without truncations. chrF2 measures character overlap with references. It cannot tell us how many sentences a speaker would judge correct.

| Model | Median ms | p95 ms | Corpus chrF2 |
| --- | ---: | ---: | ---: |
| SMaLL-100 greedy | 228.61 | 352.08 | 51.50 |
| Melser v67 greedy | 42.38 | 64.69 | 51.88 |
| Melser v67 beam 2 | 54.93 | 88.55 | 53.22 |

The Android [catalog](../../../common-jni/src/main/java/com/sal7one/common_jni/translation/Ct2Catalog.kt) includes `ct2-melser-v67-en-es` in this direction only. The [native adapter](../../../common-jni/src/main/cpp/translation/ct2/ct2_model.h) uses greedy decoding. CTranslate2 4.8.3 on Android rejects beam search with the cancellation callback.

Melser translated *Sahel* as *safeón*. On FLEURS 1760 it repeated characters instead of finishing the sentence. In a separate 50-input follow-up, blocking repeated three-token sequences lifted chrF2 from 52.25 to 52.81 and restored most of that sentence. The animal name was still garbled. This experimental guard was absent from the 100-input Melser measurement. Check names, intentional repetitions and numbers on fresh material before changing defaults.

### Hearth's native wrapper on Windows

In a separate x64 run, Hearth's actual `Ct2Model` opened the local ZIP's
verified files with CTranslate2 `8c8cab2a`, SentencePiece `17d7580d`,
mode 6, two threads, INT8_FLOAT32, greedy decoding and the cancellation
callback. The wrapper added one source EOS. The runner checked all five
files, including the two distinct tokenizer mappings. The x64 build used
AVX2. The app uses an ARM64 build on Android.

| Measurement | One Windows run under load |
| --- | ---: |
| Cold open | 225.7 ms |
| Median on three FLEURS texts | 197.3 ms |
| Median on ten Parakeet finals | 255.9 ms |
| Exact output matches against the earlier Python greedy pilot | 10/13 |

The [repeatable native probe](../../../scripts/translation/melser-probe/README.md)
reproduced all 18 output strings in a [second run](melser-windows.json).
Cold open took 358.4 ms and the medians were 238.9 ms on the FLEURS texts
and 297.9 ms on the Parakeet finals. The difference illustrates the
sensitivity of these small runs to concurrent work on the PC.

The model changed `$3.50` to `$350 dólares` and repeated an unfinished
phrase on 1880. Literal special tokens arrived as ordinary pieces but
the translation sometimes changed their spelling. The Kotlin layer
bypasses purely decorative input. An idle native abort allowed a subsequent
request and retirement rejected the next request. Interrupting a running
decode was outside this probe. Kotlin session
`cancel()` still closes the session to future translation requests.
The app discards stale draft results and does not interrupt those native
calls in place.

## SMaLL-100 vocabulary experiments

The harness chose the first 50 numerically sorted FLEURS IDs common to the five languages. Each ID contributed English → Spanish, Arabic, Russian and Chinese, plus Arabic → English. The 250 requests cover five directions. Scores average the five corpus chrF2 values equally. Exact matches compare each output string with the original model at the same thread count.

| Vocabulary | Threads | Median ms | p95 ms | Macro chrF2 | Exact / 250 | Peak MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Original | 2 | 354.48 | 513.17 | 47.60 | 250 | 414.10 |
| Script shortlist (V1) | 2 | 195.98 | 323.84 | 47.15 | 241 | 477.45 |
| Shortlist with source token passthrough (V2) | 2 | 240.70 | 597.61 | 47.43 | 243 | 488.54 |
| Five-language pruning (P1) | 2 | 416.04 | 745.33 | 47.42 | 246 | 368.19 |
| P1 + V2 | 2 | 187.10 | 447.29 | 47.27 | 241 | 442.45 |
| Original | 4 | 288.38 | 489.96 | 47.60 | 250 | — |
| P1 + V2 | 4 | 122.76 | 264.33 | 47.27 | 241 | — |

- P1 cut the vocabulary from 128,112 to 85,943 tokens and `model.bin` from 338,727,246 to 295,377,514 bytes. Four input tokens fell outside the new vocabulary. Pruning alone slowed this run.
- P1 + V2 gave a **2.35×** median speed ratio at four threads. Nine outputs changed. The separate two-thread memory probe found *higher* peak working set with the combined approach. Peak MiB includes the whole fresh Windows process. Four-thread peak measurements are unavailable for these rows.
- A later shortlist with case variants (V3) matched 247/250 original outputs on the reused set. All three changes were English → Chinese on IDs 1708, 1779 and 1798. Use fresh names and mixed scripts for validation.
- Even the original Windows model matched the archived Android text on only 34/60 pilot reference requests and 10/10 caption requests. Keep all shortlists and pruned models experimental.

## Reusing translated words while speech continues

The host replayed 34 English → Spanish draft and final requests from ten Parakeet lines. The sums cover translation calls only. Time to first subtitle remains unmeasured here. Erasures count characters removed between revisions. Fewer means less rewriting.

| SMaLL-100, four threads, greedy | Calls using a prefix | Sum ms | Character erasures | Finals identical to full decoding |
| --- | ---: | ---: | ---: | ---: |
| Decode every request from scratch | 0 | 5,148.71 | 342 | 10/10 |
| Batch the previous prefix, back off two tokens | 16 | 2,987.53 | 370 | 7/10 |
| Same rule for drafts only | 9 | 3,726.68 | 624 | 10/10 |

Forcing prefixes through the final also changed 7/10 Melser greedy finals. Unconstrained finals avoid locking in mistakes, but draft-only reuse increased flicker here. The two-draft agreement rule used a prefix just twice. Leave forced prefixes out of the live path.

## GGUF context and thread counts

Windows `llama.cpp` at `64e9bceb`, ten short Parakeet lines, prefix cache enabled, polling set to 50, F16 key/value cache, two decode threads. Timing columns show medians at 2,048 tokens when increasing prompt processing from two to four threads.

| Model | Prompt ms | Total ms | Cache MiB at 2,048 → 512 tokens |
| --- | ---: | ---: | ---: |
| Zhiyi V5-1226 | 96.26 → 64.29 | 380.92 → 442.72 | 160 → 40 |
| Hy-MT2 | 374.79 → 165.01 | 1,536.25 → 1,092.60 | 128 → 32 |

Both F16 runs at 512 tokens preserved all ten outputs for each model. A Q8 cache at 512 changed three Zhiyi and two Hy-MT2 outputs. The [Android adapter](../../../common-jni/src/main/cpp/translation/text_model.h) reserves 384 output tokens in a 2,048-token context. A blanket cut to 512 would leave only 128 tokens for instructions, history and the current sentence.

The pinned vocabulary loader lacks a `plamo3` tokenizer branch. An isolated build mapped it to `plamo2`. Loading a model this way leaves tokenization and stop behavior unverified. A **separate** PLaMo 3 Sub run on `b13793` measured 468.17 ms median wall time at 4,096 tokens with prompt caching and default sliding-window attention, 373.51 ms with full sliding-window storage, and 420.11 ms with full storage and prompt caching disabled. These runs do not validate a backport or a new Android runtime.

## VoxNexus INT4 on ONNX Runtime

Four CPU threads, ten caption texts and 60 reference requests from [the pilot](pilot.json). The two timed columns are median total translation times after warm-up. Load time and peak Windows working set are separate.

| Host runtime | Thread spinning | Load ms | Caption ms | Reference ms | Peak MiB |
| --- | --- | ---: | ---: | ---: | ---: |
| 1.20.1 | Off | 3,009.63 | 395.38 | 308.79 | 825.11 |
| 1.20.1 | On | 3,408.06 | 384.94 | 287.69 | 825.09 |
| 1.32.0 | On | 3,010.63 | 313.76 | 278.09 | 709.24 |

Both 1.20.1 runs passed encoder cancellation, decoder cancellation, step cancellation and deadline recovery with session reuse. Literal control-token text survived the test. The runtime versions agreed on all 70 input token sequences and 64/70 output sequences. A runtime upgrade needs its own quality check.

The [Rust tokenizer replay](../../../scripts/translation/check_voxnexus_tokenizer.py)
rebuilt the checked-in Rust library. It reproduced all 70 framed inputs and
decoded all 70 outputs per trace with their expected EOS flags. ORT 1.20.1
and 1.32.0 agreed on 69/70 first tokens. Fresh runs matched their respective
archived outputs. Two fresh timed cancellation probes fired before decoding
started, so only one of three repeats actually tested interruption mid-decode.
All three could translate again.

The shared [Rust tokenizer](../../../common-jni/src/main/cpp/translation/bpe-rust/src/lib.rs) supports literal special-token text and a 32 MiB model JSON limit. The Jisr C++ wrapper retains its separate 8 MiB limit. The experimental ARM64 library was cross-linked only. Android uses ONNX Runtime 1.20.0. Verify both graphs, cancellation, memory alongside speech recognition and [distribution terms](engines.md) before offering VoxNexus.

## Port feasibility checks

- The inspected CTranslate2 Marian converter reads an NPZ checkpoint with
  `special:model.yml` and YAML vocabularies. It requires a self-attention
  decoder. A Firefox/Bergamot binary with an SSRU decoder and a lexical
  shortlist needs a separate compatibility test. There is no demonstrated
  direct import or translation result for those binaries.
- The pinned llama.cpp tree contains RWKV-7 model and converter code.
  The inspected translator publishes a 1,714,218,655-byte `.rwkvq` artifact
  and a vocabulary. Its file set lacks the standard configuration and
  tensor checkpoint expected by the converter. Conversion remains unproven.
- The presence of `hy_v3` does not qualify Hy-MT3 1.8B. That code path
  handles a mixture-of-experts model. Verify the precise architecture,
  tokenizer and prompt of a dense translation checkpoint before enabling it.
  The Hy-MT timings above are for **Hy-MT2**.

## Local evidence index

These paths identify the original ignored build outputs for maintainers with the experiment workspace. The tables preserve the aggregate measurements without bundling weights, local binaries or traces.

| Under `build/` | Files |
| --- | --- |
| `exp-specialists/` | `exp1a_small100_results.json`, `rss_measurements.json`, `exp1b_target_prefix_results.json`, `exp1c_melser_results.json`, `exp_followups_results.json` |
| `exp-gguf/` | `clean_poll50_summary.json`, `make_plamo3_vocab.py`, `plamo_b13793_bench.json` |
| `exp-voxnexus/` | `ort120_final_spin0.json`, `ort120_final_spin1.json`, `ort132_ab_control.json` |
