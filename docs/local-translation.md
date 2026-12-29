# Optional local translation bridge

For proposed Android ports, live subtitle benchmarks and instructions for reviewers, see the
[Android live translation engineering plan](research/android-live-translation/README.md).
The plan distinguishes experiments from available models.

Qwen3-ASR, Nemotron and Moonshine produce original-language speech transcripts. Translation
is a separate text model; it never changes the ASR model's language capabilities.

## Use

1. Import/select a speech model in Models. Expand **CC language support** to
   see the speech model's supported languages.
2. Under **Local translation bridge**, choose ML Kit language packs (play only),
   a small Marian language pair, a CTranslate2 package, Hy-MT2, HY-MT1.5, or TranslateGemma. Marian
   offers 12 direct pairs: English ↔ Arabic, Russian, Chinese, French, German
   and Spanish. Each direction uses its own 220–242 MiB package. Explicit
   two-model routes connect those six non-English languages through English;
   both packages must be installed. Hy-MT2 offers experimental Q2_K (about
   741 MiB), Q3_K_M (about 907 MiB), Q4_K_M (1080 MiB), Q6_K (1406 MiB), and
   Q8_0 (1820 MiB). Smaller quants save storage; they are not presumed to improve
   speed or translation quality. TranslateGemma Q4_K_M is 2.49 GB.
   Weights are separate from the APK. Total RAM also includes both inference
   contexts and speech weights.
3. Download using the model button (network-enabled build). Catalogued
   downloads verify and install automatically; the Marian button fetches its
   four pinned publisher files in one action. New originals go to
   `Downloads/Hearth/models` on Android 10 and later.
   Existing app-stored downloads also install directly; no export is needed.
   Alternatively import a publisher GGUF with the matching model selected. Exact
   pinned SHA-256 and size are required. The offline build only imports local files.
   Android 9 retains app storage without requesting broad storage permission.
4. Choose a target supported by the selected translator, then enable the bridge.
   CC appears immediately; translation attaches to its original line later.
   The bubble settings can disable/re-enable translation while ASR keeps running.
5. To compare another model, import/select it. The old translator is cancelled
   and released before the next one loads. The bubble separates preparation,
   queue and inference time for each completed translation. These are not
   audio-to-display latency or an accuracy score.

Automatic routing uses the language reported by ASR. Unknown/mixed language shows
an actionable notice and retains CC. A user-selected spoken language overrides
that metadata for routing; it must be the language heard, not the target. Qwen and Nemotron also forward the selected supported language to their native
recognizers, bypassing automatic language selection. Moonshine uses its selected
checkpoint's fixed language.
Scribe and Deepgram can use the same bridge; choose the spoken language explicitly
when the cloud callback has no detected-language metadata. OpenAI and Soniox
integrated translation take priority over a remembered local bridge preference.

## Melser v67 English → Spanish

On ARM64 Android, open the experimental CTranslate2 models, choose
**Melser v67 · English → Spanish**, and install its five files. Play can
download them on request. FOSS uses a local ZIP. The model takes about
74 MB before runtime overhead. Neither APK contains the weights.

In Live captions choose Translation, set the spoken language to English,
choose Spanish as the target and select Melser as the local translator.
Use Parakeet 110M Q8 with drafts and sentence context on to try changing
subtitles. Melser supports this direction only. Switch back to SMaLL-100
for multilingual use or remove Melser from the model browser.

**Check amounts and names against the original.** In a Windows run the
model rendered `$3.50` as `$350 dólares`. It also repeated a phrase and
mistranslated a place name. [Host measurements](research/android-live-translation/host-experiments.md)
and [phone test instructions](../scripts/speech/overlay/README.md) are separate.
The recommended English → Spanish preset still uses SMaLL-100.

To build a ZIP from an existing local copy of the
[pinned upstream directory](https://huggingface.co/melser/es-en-translate-tiny-en-es-v67/tree/43ef953b176c06f4b48fe30f9ce1eb068f917cb9/ctranslate2/tiny-en-es-int8),
run this from the repository root with an unused output path.

```sh
python -B scripts/translation/ct2/package.py ct2-melser-v67-en-es /path/to/tiny-en-es-int8 build/ct2-melser-v67-en-es.zip
```

The packager verifies sizes and SHA-256 values before mapping `source.spm`
and `target.spm` to `src.spm.model` and `tgt.spm.model`. Import the ZIP
intact. The [model inventory](handoff/models/translation.json) records the
revision and component digests. Review upstream notices before redistribution.

## Models and coverage

The Marian ONNX catalog contains 12 pinned direct language pairs: English ↔
Arabic, Russian, Chinese, French, German and Spanish. A direct pair needs one
220–242 MiB package. These fixed-direction encoder/decoder models are the
smaller alternative to the multilingual GGUF translators. Weight size does not
include live memory or the concurrently loaded speech model.

Thirty explicit two-model routes connect any two different non-English
languages in that set through English. A Russian→French route, for example,
requires Russian→English and English→French. A route loads both sessions,
runs the stages in order, and surfaces either stage's failure. The existing
Russian→Arabic and Chinese→Arabic route IDs are preserved. This adds language
choices at the cost of two-model memory and two inference passes; it does not
make a single Marian package multilingual.

All nine added pairs match the current Marian decoder's six layers, eight
attention heads and 512-wide hidden state. Their source SentencePiece models and
joint tokenizers passed 29 reference cases against the production C++ tokenizer.
That comparison exposed and fixed a tokenizer bug: unknown source-SPM text such
as Spanish `€` can still have a valid joint-vocabulary token. The adapter now
preserves the unknown surface, including contiguous runs, before looking it up.

The production C++ engine with ONNX Runtime 1.20.1, two CPU threads and
AddressSanitizer/UndefinedBehaviorSanitizer loaded all nine added packages after
their four files passed exact size and SHA-256 verification. Each model completed
three requests, for 27 full-model requests covering tickets, negation and
currency/number contrasts. No native runtime or sanitizer failures occurred.
These are compatibility smokes, not Android speed or accuracy results. Arabic
`السعر هو خمسة دولارات اليوم.` became “The price is $5 a day,” changing
“today” into a daily rate. French→English preserved a price contrast but produced
the awkward “The total is € 5, no € 50.” The pairs remain optional choices. The original
three pairs' [phone smoke](marian-phone-smoke-2026-09-23.md) also includes a
meaning-changing English→Arabic error; choose with bilingual review, not timing
alone. All ONNX conversions use CC-BY-4.0; the original English→German model also
uses CC-BY-4.0, while the other originals use Apache-2.0. The chooser shows the
selected pair's terms.

The GGUF runtime supports the publisher's HY-MT1.5 1.8B GGUFs in Q4_K_M,
Q6_K and Q8_0, and Hy-MT2 1.8B in Q2_K, Q3_K_M, Q4_K_M, Q6_K and Q8_0. The
Q2/Q3 files are ordinary GGUF conversions pinned by exact revision and hash;
they use the same supported Hunyuan adapter. Loader compatibility does not
establish successful translation or quality for every prompt/quantization.
Both families are translation-specialized models. Their
catalogues publish mutual translation across 33 languages plus variants; the UI
lists the supported normalized language set. Chinese script variants share the
zh route here; there is no separate Traditional Chinese output selector.

Sources (publisher claims, not our independent multilingual benchmark):

- https://huggingface.co/tencent/HY-MT1.5-1.8B-GGUF
- https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF
- https://huggingface.co/Qwen/Qwen3-ASR-0.6B
- https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b

Qwen lists 30 languages plus 22 Chinese dialects. Nemotron exposes 28 base
languages (32 locales) in its transcription-ready and broad-coverage tiers.
NVIDIA's eight adaptation-only locales are excluded; those need fine-tuning.
A translation model supporting Thai does not make the shipped Nemotron model
Thai-capable. The source/target pair is validated again for each finalized line.

HY-MT1.5 weights use Tencent Hunyuan community terms; Hy-MT2 uses Apache-2.0.
TranslateGemma uses Gemma terms. These are separate from this app and the
MIT-licensed llama.cpp runtime. Read the model card before use or
redistribution. The APK contains no model weights.

## Architecture and limits

- `TranslationCatalog`: pinned model identity, source/target sets, publisher
  hashes, URLs and family-specific prompts. No arbitrary GGUF is treated as a
  compatible translation model just because of its file extension.
- `LocalTranslationModels`: app-private atomic imports through `ModelIntegrity`.
- `LocalTranslationSession`: common JNI implementation of `SpeechTextTranslator`;
  owns one native handle, re-verifies its model before opening, and exposes cancel.
- `MarianTranslationSession`: common JNI adapter for a verified ONNX pair;
  advertises exactly one source→target direction. The legacy English→Arabic
  Whisper fallback selects only the pinned English→Arabic package, never an
  arbitrary installed Russian or Chinese model.
- `MarianCascadeTranslator`: owns two independently verified Marian sessions
  for an explicit source→English→target route. It validates both directions,
  keeps intermediate text within the request, and cancels/releases both engines.
- `CaptionTranslationBridge`: independent serial worker, final utterances only,
  three queued lines plus one in flight. Each result is attached by line ID and
  bridge generation. Late results from a stopped/replaced bridge cannot attach.
- Native runtime: pinned llama.cpp, CPU/two threads, 2048-token context,
  384-token output cap, 20-second decode deadline. One resident worker pool sleeps
  between jobs. Models without sliding-window attention can reuse matching prompt
  tokens; previous generated output and changed prompt tokens are removed before
  the next request. This adds no conversation history. Sliding-window models keep
  full prefill, and failures invalidate reusable state. User caption content cannot
  inject native special tokens into the chat envelope.
- Queue age cap: 20 seconds after preparation; caption cap: 2000 characters. Overflow, stale work,
  unsupported languages, load failures, empty or incomplete output are visible
  notices. Original CC continues; source text is never presented as translation.
- Model preparation starts with the bridge, before the first final caption. Startup
  loading time does not consume the first queued caption’s age budget. Old cleanup
  finishes before the new model loads. Disabling the bridge unloads it without
  restarting Qwen/Nemotron. Switching ASR still uses the existing lifecycle.
- `libtransiber_translation.so` keeps llama/GGML symbols private and exposes only
  its JNI entrypoints. It does not link Vosk or the ASR plugins. No HTTP server,
  localhost bridge, provider key or cloud call is involved.

To add a different model family, implement its prompt/runtime adapter and validate
its weights and language directions. Do not advertise untested architectures as
compatible. The queue consumes the common `SpeechTextTranslator` interface.

## Native performance follow-up — 2026-10-18

The GGUF wrapper now keeps one two-thread CPU pool with idle polling disabled,
instead of creating workers for each decode graph. Fixed prompt markers are
tokenized once. Safe prefix reuse skips repeated instruction processing on
non-sliding-window models, while re-decoding the final prompt token for fresh
logits. TranslateGemma's sliding-window path retains full prefill.

An exact-model CPU check also found why experimental Hy-MT2 Q2_K could appear
to run indefinitely: its metadata labels an ordinary `$` token as EOS, so the
old generic stop check ignored the actual Hunyuan assistant-end control token.
It kept generating until the 384-token cap instead of returning the completed
answer. The Hunyuan adapter now validates and recognizes that exact control
token and ignores ordinary tokens mislabelled as EOS. Literal caption text
cannot trigger it. A valid control EOS/EOT still works when the named marker
is unavailable; a Hunyuan model with no safe terminator fails setup. Gemma's
stop handling is unchanged. See the
[diagnostic evidence](native-performance-research-2026-10-18.md#real-model-diagnosis-a-missed-hunyuan-end-token).
All four fixed-Q2 host smoke requests completed, including `$5` preserved in
English output. Its Arabic greeting remained malformed, so Q2 stays experimental;
completed output is not evidence of correct translation.

Marian now passes owned decoder cache tensors directly between token steps and
reuses invariant tensor views and its logits output within a caption. Padding
masking, greedy decoding, language directions, cancellation and output limits
are unchanged. This removes wrapper-side copies and allocations; it does not
eliminate ORT's graph allocations or the model's encoder/decoder work.

Both changes reduce avoidable CPU work while preserving independent STT,
translation and TTS choices. Accuracy and Android speed still need measured
comparison. Final speech and translation plugins are rebuilt/staged for all four
ABIs. The full Gradle test/QA Kotlin gate, native Debug build and both QA APK
variants passed after the Hunyuan fix; release verification passed all 10 APKs.
In the controlled two-thread M4 Pro CPU test, official Q4 warm-request median
fell from 445 ms to 270 ms (39% less time; 10 observations per wrapper from
three unique captions). Prefix reuse changed one faithful wording choice;
four further distinct validation cases matched exactly. These results do not
establish Android speed or general translation quality.
See [source evidence and validation](native-performance-research-2026-10-18.md).

## Rebuild

```sh
bash scripts/translation/build-runtime.sh android
python3 scripts/translation/stage-runtime.py
bash scripts/translation/build-runtime.sh host
build/translation-runtime/host/translation_smoke MODEL.gguf 'Translate the following segment into Arabic, without additional explanation.

The weather is pleasant today.'
```

For six aligned reference samples with timings and automatic WER/CER/chrF++
scores, see [the macOS/phone benchmark instructions](local-benchmark.md#run-speech-and-translation-samples-on-macos).

llama.cpp revision and adapter hashes are recorded in
`common-jni/src/main/assets/licenses/translation/runtime-build.json`. Source
checkouts and weights stay in ignored build directories. Normal APK builds use
the bundled runtime and do not download llama.cpp or weights.

## ML Kit language packs (play only)

Expand **ML Kit**, select it, and download the spoken and target packs on Wi-Fi.
English needs no separate pack. Download/remove actions are explicit; inference
never starts a download. Missing packs report which languages are required.
Original captions follow the selected display mode and the optional **Show original
while translating** choice. Packs stay in ML Kit-managed app storage, not the
public GGUF download folder. The foss build excludes this SDK and option.

Translation uses Google Translate on-device models. Non-English pairs pivot through
English; this is the lightweight option, not a promise of specialist-model quality.
See [Google’s translation guide](https://developers.google.com/ml-kit/language/translation/android)
and [privacy disclosure](../PRIVACY.md).

## TranslateGemma and smaller HY artifacts

The catalog pins `mradermacher/translategemma-4b-it-GGUF` at
`35a7486e128b19642cdc72d7b91b21ba388aaf42`, Q4_K_M. The adapter accepts `gemma3`
explicitly and uses the conversion’s embedded TranslateGemma language instructions
inside Gemma turn tokens. The initial adapter exposes 35 normalized language codes;
this is not a tested quality matrix for every pair. This is a larger optional model.

Existing HY-MT1.5 and Hy-MT2 Q4/Q6/Q8 artifacts remain supported. The separately
published HY-MT1.5 2-bit SEQ artifact was tested and rejected by our pinned runtime
(tensor offsets are incompatible). Its publisher says the required llama.cpp
kernel is forthcoming. It is deliberately absent from the download choices;
that failure says nothing about the existing working HY quantizations.

Hy-MT2's separate [1.25-bit artifact](https://huggingface.co/tencent/Hy-MT2-1.8B-1.25Bit-GGUF)
is a different format from that older HY-MT1.5 SEQ package. Its publisher requires
the STQ kernel in [llama.cpp PR #22836](https://github.com/ggml-org/llama.cpp/pull/22836),
which remained open and unmerged when checked on 2026-10-18. Hearth's pinned
runtime does not include that kernel. The advertised 440 MB footprint is a
publisher claim for this special artifact, not the size of our Q4 model or a
measured Android performance result. It is an integration candidate, not an
available download option in Hearth.

Hy-MT2 Q2_K and Q3_K_M are catalogued from the pinned
[community conversion revision](https://huggingface.co/mradermacher/Hy-MT2-1.8B-GGUF/tree/d760e9708bbded7cee9aa135b4f1dedb42ed2fc4).
Their hashes and lengths were verified against the model repository. Smaller
artifacts may trade translation quality for storage; use the in-app quick
reference set and review each output before choosing one for live captions.
Q2_K remains experimental; repairing its termination metadata does not validate
translation quality across the model's advertised languages.

Nemotron now requests an endpoint after four seconds of decoded speech with a
nonempty transcript, in addition to natural endpoints. This gives the final-only
translator bounded phrases during continuous audio. It does not guarantee four
seconds of wall-clock latency under load. Original captions remain visible in
Original/Both. Translation only hides them unless **Show original while translating**
is enabled; this shows available source text until a translation arrives. Actual
translation errors remain visible with either choice.
