# Android evaluation, decision rules and rollback

[Plan](README.md) · [Evidence](evidence.md) · [Swarm handoff](swarm.md)

Every numerical criterion below is a **proposed experiment rule**. Agree or amend it before looking at held-out results. The historical phone and PC observations are in the evidence chapter. Preserve them as observations, independent of these decision rules.

## 1. Establish a reproducible base

Run commands from Hearth root. The following checks are offline and require no phone. The local overlay tools and data must be present. See checkpoint 0 of the [handoff](swarm.md) if files are missing.

```sh
git status --short
git rev-parse HEAD
python -B -m unittest discover -s scripts/speech/overlay -p "test_*.py"
python -B scripts/speech/overlay/translation_matrix.py --score docs/benchmarks/2026-12-29-android-overlay/data/small100.json
python -B scripts/speech/overlay/translation_matrix.py --score docs/benchmarks/2026-12-29-android-overlay/data/hy-mt2.json
```

**Pass.** Both original reports validate their exact input digest, model identity, output completeness and scores. Report 20 directions per complete model. The scorer also supports [declared specialists and explicit direction subsets](../../../scripts/speech/overlay/README.md). Keep checksums and coverage checks enabled. Compare English → Spanish against SMaLL-100 and English → Arabic against QuickMT INT8 on matching inputs. A single-direction run cannot establish multilingual coverage.

For an independent review without a checkout, run this standard-library example from the packet directory. It verifies shape and recomputes selected statistics. The reference metric implementation remains in `scripts/speech/overlay/translation_matrix.py`.

```python
import json
from pathlib import Path
from statistics import median
p = json.loads(Path("pilot.json").read_text(encoding="utf8"))
r = p["android_events"]["parakeet_live"]
assert len(r) == 7 and len(p["captions"]) == 10
print("Android paired lag in ms", median(t["first_target_ms"] - t["first_source_ms"] for t in r))
for engine in p["captions"][0]["windows"]:
    print(engine, median(t["windows"][engine]["ms"] for t in p["captions"]))
pairs = p["directions"]
assert len({(t["source"], t["target"]) for t in pairs}) == len(pairs) == 20
assert all(len(row["outputs"]) == 3 for t in pairs for row in t["tests"].values())
print("Sub higher than Vox", sum(t["tests"]["sub"]["chrf2"] > t["tests"]["vox"]["chrf2"] for t in pairs))
```

Expected paired lag is approximately 344.17 ms. The last count is 10. No time in this snippet includes drawing the subtitle on a phone screen.

## 2. Extend the runner without weakening validation

| Current file under `scripts/speech/overlay/` | Proposed change | Automated check |
|---|---|---|
| `translation_matrix.py` | Introduce a versioned test manifest with per-model required files, hashes, legal directions, model-specific options and expected fixture IDs. Validate the exact subset for specialists. Keep historical scorer behavior available. | A bilingual model runs three EN → ES inputs without pretending to cover 20 pairs. Missing expected rows, swapped directions, duplicate IDs, altered references, missing hashes, zero or nonfinite time fail. |
| `translation_replay.py` | Parameterize local package, speech profile, known/unknown source, target, draft policy, history mode and control order. Keep existing flags valid. | An old invocation still selects SMaLL-100. Unknown identifiers fail before device staging. No silent switch after native failure. |
| `multilingual_replay.py` | Keep Auto and fixed-source passes. Add mixed, same-language, changed source, missing metadata and repeated-source controls. | Compare only complete expected sets. Distinguish a tag error from an unsupported pair. Record language-identification time separately. |
| `android_replay.py` and `generate_replay.py` | Reuse the paced input clock and display first source, first target, stable target, correction, settle and drain. Label recorded vs simulated output. | Synthetic events with known times reproduce exact statistics. Event order remains stable under equal timestamps. No fabricated audio or interpolation. |
| DEVICE/OverlayTranslationMatrixTest.kt, OverlayTranslationReplayTest.kt, OverlayMultilingualReplayTest.kt, OverlayParakeetReplayTest.kt | Resolve through the production opening code. Verify staged assets on Android, report the actual backend and fail if a requested model was substituted. Add explicit failures and cancellation traces. | A test-only fake cannot be mistaken for a production run. The UI path and harness report the same model ID, revision, configuration and library variant. |

Add structured records under a unique, ignored `build/` output directory. Keep stable baseline logs read-only. Record at least the following.

- **Run.** Code and base SHA, dirty status, app flavor, build type, ABI, Android release, device class, RAM, core topology, thermal state, battery/charging mode, thread count, acceleration requested and used, speech settings, license/source IDs and every package/runtime digest. Exclude serials and device identifiers.
- **Input.** Corpus revision, split, clip ID, segment order, reference source and target IDs, known language, source mode, speaker label when supplied, silence schedule, audio duration, real-time vs fast pacing, warm/cold state.
- **Event.** Monotonic timestamp, generation, line, revision, context revision, lifecycle state, queue depth, source tag and status, operation, cause, backend, useful target text or redacted length, provisional/final status, and failure code. Keep text only for public or explicitly authorized fixtures.
- **Outcome.** Expected vs delivered finals, first and stable delays, missing or late events, peak memory, thermal transitions, edits, transcript, translation, metric version, reviewer labels, resource failures, cancellation latency and clean teardown. Preserve raw timings before aggregation.

**Pass.** A second reviewer can recompute the table from immutable public traces and recover the same run counts. Version schema changes. Reject records with an unexplained missing event instead of excluding slow or failed clips.

## 3. Separate the experiments

| Pass | Inputs and controls | Required output |
|---|---|---|
| A. Native parity | Same tokens, weights, quantization, greedy policy and stop markers as reference. Include empty text, punctuation, long input, emoji and control strings. | Token traces, first divergent step, normalized text, stop reason, resource accounting and documented tolerances. |
| B. Clean text | Three historical references first. Then a frozen development set and disjoint held-out set, proposed minimum 100 distinct sentences per promoted direction, balanced across short/long and domain. | Accuracy independent of speech. Publish corpus chrF2 per pair and optional human/semantic metrics with exact versions. |
| C. Fixed ASR trace | Reuse original partials, timestamps, speaker tags and errors across engines. Include ten prior fragments and seven Parakeet clips. | Compare scheduling and translation without changing what ASR heard. Label replayed source traces explicitly. |
| D. Paired context | Current line only, existing fragment joining, prior source tail, prior bilingual turns, both stages where supported. Include correct, wrong, unrelated and absent history. | Number helped, harmed, unchanged, leaked prior text, copied names and changed referents. Include model-generated history separately from supplied pairs. |
| E. End-to-end replay | Real 16 kHz PCM in 50 ms chunks. Parakeet English → Spanish first. Nemotron Auto and fixed next. Use at least 30 distinct clips per proposed live route and three interleaved repetitions per device. | App-event timeline, paired delay, word errors, ASR corrections, translated finals, queue and thermal traces. Label the 1.5 s gap continuous language test separately from paced runs. |
| F. Long sessions | 30 minutes per finalist on the reference phone. Mix speech, silence, rapid dialogue and source/target changes. Run the control under equivalent conditions. | First vs last five minutes, p95 drift, memory, thermal status, backlog slope, dropped samples, failures and battery method. |
| G. User experience | Authorized physical device, overlay over moving text/video, both languages, CC only, read-aloud, pause and resume. Include microphone and playback capture as separate tests. | Screen evidence, visual timing, readable Arabic/Chinese, no wrong speaker attachment, duplication, disappearing originals or late speech after Stop. |

**Test matrix.** For English, Spanish, Arabic, Russian and Simplified Chinese enumerate all ordered unequal pairs. Report direct, explicit pivot, unsupported and untested cells separately. Test identity as a no-op outside the 20. Track Mandarin transcription, Modern Standard Arabic and colloquial varieties separately. A model advertised for Arabic must show which variety was evaluated. Include everyday conversation, family speech, proper names, time, addresses, prices, units, negation, code-switches, interruptions and sentence endings without punctuation. Do not send private conversations to a provider.

**Controls.** Start with original CC alone, then existing local defaults, then one candidate at a time. Compare one variable per experiment. Fix speech settings and audio order within each matched run. Alternate engine order AB/BA, log seed, report cold open separately, then warm. Cool to comparable conditions and record exceptions. Measure one primary ARM64 phone and, before a broad default change, a second materially different device class. Record unsupported ABIs as such. Emulator results can establish functional compatibility only.

## 4. Define the clocks and quality checks

1. **First CC and first translation.** First nonempty source or target event minus clip start. Record acquisition, speech callback, UI state change and rendered frame separately where available. A blank placeholder, copied source in a different-language route or spinner cannot count as useful translation.
2. **Paired lag.** For each clip subtract first CC time from first translated event time. Report median, p90, p95, max, sample count and missing outcomes. Use nearest-rank for upper percentiles and ordinary median. Suppress general tail claims on the seven-clip pilot.
3. **Stability.** For a settled target, walk backward through its nonempty compatible prefix events until the first incompatible event. The earliest remaining event is the stable onset. Count dropped/replaced target graphemes between successive drafts, per final grapheme. Record blank time, incompatible speaker/line attaches and revisions to supposedly stable prefixes. Count a wholly different final as a correction.
4. **Final delay.** Settled target minus final speech callback and separately minus last audio chunk. Preserve negative values when a pause closed the thought early. Separate preparation, queue, encoder, first token, decode, detokenization, main-thread dispatch and actual drawing. Do not add independent medians.
5. **Coverage.** Reconcile every speech final with its source line and every settled translation with the source span it covers. Several fragments may legitimately settle once. Track final-only, dropped, same-language, merged and failed outcomes explicitly. Count draft promotions, superseded work, late callbacks, cancelled calls and repeated read-aloud.
6. **Accuracy.** Score speech independently with language-appropriate WER or CER. Compare each translator on clean text and on identical recognized text. A recognition error remains in the end-to-end score even when attributed to ASR. Analyze dialects and direction separately. Never conflate chrF2 with percent correct or with the publishers' BLEU, chrF++ or COMET.
7. **Human review.** Blind model names, randomize left/right and provide source plus local context. Ask two qualified readers per promoted direction for preference or tie, meaning adequacy 1–5 and error labels. Resolve disagreements on negation, quantity, entity, direction, omitted clause or dangerous instruction with a third reader. Keep disputed samples in the report.
8. **Resource cost.** Report model and native download bytes, installed and temporary update storage, peak process PSS, native heap, mapped assets and memory after repeated open/switch/close. Compare a steady interval with the ASR-only control. Record battery energy only if the measurement method supports it.

**Useful preview rule.** Retain the raw first-event clock for baseline continuity. Additionally time the earliest prefix with at least one complete translated content unit judged meaningful by a blinded reader using the source available then. It must remain readable for at least 300 ms or carry forward unchanged to the settled result. Accept an equivalent paraphrase only after review. A number or name alone counts only when it conveys the entire current utterance. Exclude wrong-language text, fillers, contradictions and output unrelated to the supplied words. Record disagreement. If none qualifies, count a missing useful preview. Publish both curves and require useful delay to meet the live target. Re-evaluate the original control using this definition before comparison.

**Statistics.** Keep exploratory and held-out prompts disjoint. Resample paired differences by independent clip or conversation, never by partial event. Publish a 95% paired bootstrap interval with a fixed seed and 10,000 resamples for main comparisons. Repeats of the same clip improve timing estimates and do not multiply the independent quality sample size. Treat wide intervals as inconclusive. Any tuned setting returns to a fresh holdout.

## 5. Proposed promotion rules

Apply safety and correctness to every route. Use the remaining thresholds as initial review targets for a live default. A failing engine can still be evaluated as an explicit phrase-only or specialist option if the failed criterion is disclosed and irrelevant to that role.

| Area | Target to approve | What to do if it fails |
|---|---|---|
| Correctness | Zero stale results after reset, duplicate history/TTS, silent provider changes, unrequested traffic, blank-success translations, crashes, hangs, leaked sessions or lost originals in validation. | Block integration and add a minimal regression case. |
| Completeness | All expected, supported source spans settle exactly once in clean runs. Every source fragment belongs to one declared span. Report expected failures, deliberate cancellations, unsupported routes and identity cases outside this denominator. | A missed supported final blocks default promotion even if the remaining events are faster. |
| CC independence | Same deterministic final ASR text on fixed controls. Median first CC regression ≤50 ms and p95 regression ≤100 ms versus CC only. No extra dropped PCM. | Suppress speculative work, reduce translator threads or block live use. |
| Live English → Spanish | Median paired lag ≤400 ms, p95 ≤1.2 s and ≥95% of eligible clips show a useful translated preview before the first source final. Eligible means a source draft exists at least 500 ms before final. Report ineligible clips and all-clip results too. | Compare the remeasured SMaLL control. Record startup outliers and try a fixed-source path or phrase role. |
| Multilingual Auto | All 20 explicit directions pass functional checks. Test each spoken language with delayed tags. Median first-target time no more than 200 ms behind the matched current Auto run per source. | Keep fixed-language selection available. No “instant Auto” claim for a tag-dependent path. |
| Meaning | No new unresolved critical error in the curated challenge set. For speed-only promotion, lower bound of the paired reader adequacy change ≥−0.15 on a 1–5 scale. For a quality claim, positive lower bound on net preference. | Separate critical cases, expand the sample or retain the previous default. |
| Context | Positive net preference on ambiguous lines, no cross-session contamination, no regression outside the noninferiority margin on unrelated turns. Measure the incremental cost against history off. | Reduce history or disable it for the affected model/pair. |
| Sustained use | No backlog growth across the final five minutes, no thermal shutdown or memory kill, no persistent allocation growth across 20 switches and p95 paired lag in the last five minutes ≤1.25× the first five after warm-up. | Reduce work, publish device limits or restrict to manual phrase use. |
| Speed claim | Median improvement ≥15% against the named same-device comparator and a paired interval excluding zero, with accuracy and tail guardrails met. | Publish raw numbers and uncertainty without a speed claim. |

Use a predeclared skip reason for missing artifacts, hardware or rights. Never score unavailable experiments as passing. A global recommendation needs evidence across device classes. A conditional Android recommendation must state the tested hardware and route.

## 6. Build, installation and release evidence

**Native development.** Follow the pinned scripts in a clean compatible build environment. Current GGUF builds use NDK 27.0.12077973, API 28 and flexible page sizes. CT2 is ARM64 only. GGUF CPU has arm64-v8a, armeabi-v7a, x86 and x86_64 variants. Optional dot-product, Vulkan and OpenCL variants have separate checks. The examples below build individual targets. Staging writes tracked artifacts and belongs to the packaging owner only.

```sh
bash scripts/translation/ct2/build-runtime.sh host
bash scripts/translation/ct2/build-runtime.sh arm64-v8a
bash scripts/translation/build-runtime.sh android arm64-v8a cpu
# Only after artifact review, in the integration checkout
python3 scripts/translation/ct2/stage-runtime.py arm64-v8a
python3 scripts/translation/stage-runtime.py arm64-v8a cpu
```

Gradle alone does not rebuild staged GGUF or CT2 libraries. Repeat affected builds for every promised ABI and backend. Reconcile `scripts/build-arm-dotprod.py` and its shared pins before changing dependencies. Verify CPP/CMakeLists.txt for Gradle-built code and shared `hearth-onnx-runtime` linkage. Update source manifests, checksums, notices, `scripts/native_abis.py`, exported JNI surface and `scripts/verify-release.py` together. Verify ELF architecture, alignment, missing dependencies, API-level compatibility and clean-install behavior. No unsupported instruction may execute on the fallback path.

**Host and app checks.** Follow the current `.github/workflows/android.yml` and Hearth AGENTS file. Use `gradlew.bat` from PowerShell. The Bash examples assume the same host prerequisites as CI. Commands are future implementation checks, not results from drafting this plan.

```sh
./gradlew test :app:compilePlayQaKotlin :app:compileFossQaKotlin
bash common-jni/src/main/cpp/common/tests/run_common_utils_tests.sh
CXX=clang++ bash common-jni/src/main/cpp/speech/tests/run_speech_tests.sh
./gradlew :common-jni:externalNativeBuildDebug :hearth-tts:externalNativeBuildDebug
python3 scripts/validate-model-handoff.py
python3 -m unittest discover -s scripts -p 'test_native_abis.py'
./gradlew :app:assembleFossDebug :app:assembleFossDebugAndroidTest
./gradlew :app:assemblePlayQa :app:assembleFossQa :app:assemblePlayRelease :app:assembleFossRelease
python3 scripts/verify-release.py
```

**Device runs.** Once the owner explicitly authorizes device use, follow `scripts/speech/overlay/README.md`. Reserve one serial and one operator. Verify the two disposable debug package IDs are free. Never overwrite or uninstall an existing user installation. Use fresh output directories. Reproduce existing control commands before requesting new benchmark flags. Verify exact model hashes again after staging. Clean up only this run's installs, model files and logging. Preserve the owner's settings and apps.

**Integration regression list.** Run the existing bridge, draft, context, timing, preset, install, capability and translation route tests. Add a failing case per changed invariant. Exercise FOSS without network permissions, Play with no keys, missing provider, interrupted download, corrupted weights, invalid archive, unavailable ABI, simulated memory pressure, unsupported GPU, offline start, upgrade from saved manual timing, switch during an unfinished sentence and rollback. Confirm no model weights or private logs are included in an APK.

**Rollback.** Disable one new route or preview capability at a time. Reselect the last verified translator locally, retire its replacement exactly once, clear tentative context and preserve originals and historical settled text. Revert catalog and JNI protocol changes together with matching binaries if needed. Verify the previous package still opens after a failed upgrade. Before any later release, attach the exact APK hashes, benchmark report, failures, license decisions, settings migration evidence and user-visible limitations. No automatic push or release is part of this packet.
