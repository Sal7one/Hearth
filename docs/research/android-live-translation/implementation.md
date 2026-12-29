# Android live translation implementation

The Android overlay keeps original speech visible while the translator works.
English → Spanish now has an [experimental Melser v67 option](../../local-translation.md#melser-v67-english--spanish)
on ARM64. Use SMaLL-100 for the recommended Spanish and multilingual paths
and QuickMT INT8 for English → Arabic. No default model, speech timing preset
or network permission changed.

**No new phone timings are available.** The earlier seven-clip Samsung
Parakeet replay measured 344 ms median between the first visible source and
the first target in application events. That includes scheduling. It does
not measure screen latency, translation accuracy or the impact of this patch.
See [the original evidence](evidence.md) and [separate Windows runs](host-experiments.md).

## What changed

| Area | Behavior | Main files |
| --- | --- | --- |
| Caption delivery | Display and speak an already-matching language once. Keep integrated translation output separate. Retry a confirmed final if the draft it inherited fails. Count waiting work by object identity. | `CaptionPresentation.kt`, `CaptionEngineController.kt`, `CaptionTranslationBridge.kt` |
| Drafts | Recheck a visible draft after a backlog. Retry the same partial after bounded retries expire. Wake the sampler for incompatible corrections. Track recent audio load over three seconds. | `CaptionDraftTranslation.kt`, `LiveSpeechProcessor.kt` |
| Sentence joining | A slower translator can join a sentence without decoding its incomplete lead-in. The first fragment sets the deadline. End of local speech flushes the last confirmed fragment. Clear abandons it. | `CaptionSentenceContext.kt`, `CaptionEngineController.kt` |
| Session changes | Block queued pre-Clear results and notices. Retain settled lines when switching translators for the same target. Drop mismatched targets. Queue Marian release on the serial translation dispatcher. | `CaptionEngineController.kt`, `CaptionTranslations.kt` |
| Replay | Compare simulated finals, historical PCM injection and production controller startup. Distinguish cold from reused sessions. Record sampler decisions, admission attempts, worker timings and visible revisions. Check each required final and each advertised direction. | [Replay tools and test instructions](../../../scripts/speech/overlay/README.md), `Overlay*ReplayTest.kt`, `OverlayTranslationMatrixTest.kt` |
| Melser | Select, import, check readiness, translate and remove the English → Spanish package through existing CT2 paths. Five components, 73,948,856 bytes. Mode 6, separate SentencePiece tokenizers, INT8_FLOAT32, two CPU threads, greedy search and the native cancellation callback. | `Ct2Catalog.kt`, `Ct2TranslationSession.kt`, `Ct2ModelsUi.kt`, [packager](../../../scripts/translation/ct2/package.py), [inventory](../../handoff/models/translation.json) |

The controller creates its callback guard before the translation worker
starts. The worker can report progress immediately. Clearing the transcript
invalidates already queued callbacks after synchronizing with the bridge.
The bounded local cache is scoped to one model, target and timeline. An
unidentified SMaLL-100 preview is display-only. A confirmed direction is
still required to settle it. Conversation history and guessed language
identification remain outside this change.

## Regression evidence

The starting points are `39702b75` for the previous overlay, native
speech and replay work, and `1c6f84d2` for the research packet. The table
uses failures captured during development and the corresponding passing
tests. A separate isolated JVM comparison compiled the presentation and
bridge files from `1c6f84d2` and from this implementation against identical
test classes. Five of 53 tests failed before the fixes. All 53 passed afterward.

| Earlier failure | Passing test |
| --- | --- |
| Same-language text disappeared in translation-only mode | `CaptionPresentationTest.sameLanguagePassThroughWorksAcrossAllEnginesInTranslationOnlyMode` |
| A language setting change hid a previously settled matching line | `CaptionPresentationTest.multilingualTargetLanguageIsVisibleOnceWithoutLeakingOtherSources` |
| Same-language completion invoked failure cleanup | `CaptionTranslationBridgeTest.sameLanguageFinalIsExplicitPassThroughWithoutInferenceOrFailure` |
| A failed draft swallowed its matching final | `CaptionTranslationBridgeTest.inFlightFailingDraftNeverSilentlyPromotesOrDropsIdenticalFinal` |
| A replacement for the running ID admitted extra waiting work | `CaptionTranslationBridgeTest.replacingRunningLineCountsTowardQueueCapacityByRequestIdentity` |
| A repeated partial stalled after retry exhaustion | `CaptionDraftTranslationTest.unchangedPartialRecoversAfterRetryExhaustionWithoutWedging` |
| Corrected words waited for an obsolete sampler delay | `CaptionDraftTranslationTest.incompatibleCorrectionDuringSampleDelayCancelsSleepAndInvalidatesStaleDraft` |
| A queue spike hid the next chance to translate | `CaptionControllerDeliveryTest.unchangedPartialRecoversAfterMultiPollAudioBacklogAndStartup` |
| The phrase translator decoded the lead-in twice | `CaptionControllerDeliveryTest.finalsOnlyTranslatorJoinsCompletePhraseWithoutSpeculativeDoubleDecode` |
| The original matching language was never read aloud | `CaptionControllerDeliveryTest.sameLanguageFinalSpeaksOnceWithoutTranslationOrDoublingIntegratedEngines` |
| Old callbacks could repaint a cleared timeline | `CaptionControllerDeliveryTest.lateBridgeCallbacksAfterClearStopModelSwitchAndTargetChangeDoNotRepaint` |
| Model changes removed settled translations | `CaptionControllerDeliveryTest.modelSwitchPreservesSettledTranslationsForSameTargetAndDropsMismatchedTarget` |
| Marian ownership persisted through Stop | `CaptionControllerDeliveryTest.stopInternalReleasesOnnxMarianTranslatorInsteadOfRetainingItAcrossStopStart` |
| Cumulative load obscured a recent slowdown | `SpeechDeliveryTest.realTimeFactorReflectsRecentLoadWindowInsteadOfCumulativeAverage` |
| Overwriting a cache entry left it first for eviction | `CaptionTranslationsTest.rememberExistingKeyRefreshesRecencyBeforeEviction` |

The Marian test checks release of the controller's reference to a test
engine. It cannot establish leaked bytes or physical memory recovery.
Additional coverage exercises end-of-speech flush, cloud and legacy
pass-through, model browser selection, package rejection and uninstall.
The sampler tests use virtual time for the debounce and retry schedule.
The Android wiring tests use stand-ins for the native model. The
[Windows probe](../../../scripts/translation/melser-probe/README.md)
uses the actual C++ wrapper and verified weights.

## Reproduce the checks

| Check | Result on this checkout |
| --- | --- |
| Focused app and JNI regression run | 123 passed, including the 17 controller delivery tests and five Melser wiring tests. Android instrumentation code compiled. |
| Full Gradle run | 537 tasks, 9,171 passed, 217 skipped, zero failed. Counts include repeated executions across variants and results from up-to-date tasks. |
| Android app within that total | Six variants, each with 1,408 cases. Each FOSS variant skipped 41 and each Play variant skipped 13. |
| Desktop-only Gradle check | 433 passed, 53 skipped, zero failed. Five module suites overlap with the full run. The desktop app and shared core tests also passed. |
| QA APKs after rebuilding Chatterbox | 10/10 passed the original verifier. Play and FOSS each covered ARM64, ARMv7, x86, x86_64 and universal. Checked signatures, version, libraries, ELF alignment and permissions. QA uses debug signing. |
| Offline Python | 16 replay, four CT2 packaging and three ABI tests passed. Model metadata validated for 28 records and 85 default components. Both archived matrices matched 20/20 directions each. Seven archived caption/context reports rescored. |
| Linux native | All 21 common tests, 12 speech cases, Marian and Vosk passed. The GGUF wrapper passed 2,351 checks. OpenCL and Vulkan policies passed 25 checks each. These policy tests do not run GPU inference. |
| Rust and Windows | Six Rust tests passed. All 70 tokenizer inputs matched each archived VoxNexus trace. The Melser probe reproduced 18/18 outputs including the translation mistakes. |
| Device | No emulator or physical phone runs. Audio, battery, memory, sustained speed and the live UI still need a handset. |

Run from Hearth's root with the SDK configured. The offline commands use
already cached dependencies. The optional model probes use local files.

```powershell
.\gradlew.bat --offline --console=plain :app:testFossDebugUnitTest --tests '*CaptionControllerDeliveryTest' --tests '*CaptionDraftTranslationTest' --tests '*CaptionControllerPassThroughTest' --tests '*Ct2MelserIntegrationTest' --tests '*CaptionPresentationTest' :common-jni:testDebugUnitTest --tests '*CaptionTranslationBridgeTest' --tests '*Ct2*Test' --tests '*SpeechDeliveryTest' :app:compileFossDebugAndroidTestKotlin
.\gradlew.bat --offline --console=plain --continue :app:compileFossDebugAndroidTestKotlin :common-jni:externalNativeBuildDebug :hearth-tts:externalNativeBuildDebug :app:compilePlayQaKotlin :app:compileFossQaKotlin :app:assemblePlayQa :app:assembleFossQa test
.\gradlew.bat --offline --console=plain :hearth-tts:test :app:compilePlayQaKotlin :app:compileFossQaKotlin :app:assemblePlayQa :app:assembleFossQa
$env:PYTHONUTF8 = '1'
python -B scripts/verify-release.py
.\gradlew.bat --offline --console=plain -PhearthDesktopOnly=true :hearth-core:desktopTest :desktop-runtime:test :desktop-data:test :desktop-media:test :desktop-integration:test :desktop-service:test :desktopApp:desktopTest
python -B -m unittest discover -s scripts/speech/overlay -p 'test_*.py'
python -B -m unittest discover -s scripts/translation/ct2 -p 'test_*.py'
python -B -m unittest discover -s scripts -p 'test_native_abis.py'
python -B scripts/validate-model-handoff.py
python -B scripts/speech/overlay/translation_matrix.py --score docs/benchmarks/2026-12-29-android-overlay/data/small100.json
python -B scripts/speech/overlay/translation_matrix.py --score docs/benchmarks/2026-12-29-android-overlay/data/hy-mt2.json
cargo test --locked --offline --manifest-path common-jni/src/main/cpp/translation/bpe-rust/Cargo.toml --target-dir build/handoff-rust
python -B scripts/translation/check_voxnexus_tokenizer.py
```

On Linux x86_64, from `common-jni/src/main/cpp`, run the following with
Clang, a JDK and the sanitizer runtimes available.

```sh
bash common/tests/run_common_utils_tests.sh
bash speech/tests/run_speech_tests.sh
bash marian/tests/run_marian_tokenizer_tests.sh
bash vosk/tests/run_vosk_api_tests.sh
cd ../../../..
bash scripts/voice/run-chatterbox-jni-contract-test.sh
```

The local Linux container used Clang 14, JDK 17 and a CXX wrapper adding
`-fno-pie -no-pie` to test executables only. The default PIE sanitizer
process intermittently failed even with an empty main. ASan and UBSan
remained enabled. `ASAN_OPTIONS=external_symbolizer_path=/usr/bin/addr2line`
allowed the existing JVM suppressions to resolve. The negative control
still caught a deliberate native leak.

### Shared tokenizer and packaging

The first package verification found a stale Chatterbox source record.
Both CTranslate2 and Chatterbox statically link Hearth's Rust tokenizer.
Rebuild **both** providers when those sources change. The Android rebuild
used NDK 27.0.12077973, API 28, ARM64 and locked Cargo dependencies. The
Windows build used CMake 4.3.3 and the same source checks as the
[Chatterbox recipe](../../../scripts/voice/build-chatterbox-runtime.sh).
The five upstream files came from the pinned Git objects to preserve LF
line endings. Their hashes and the prepared watermark hash matched the
existing record. The [manifest](../../../hearth-tts-chatterbox/src/main/assets/licenses/chatterbox/runtime-build.json)
identifies the rebuilt binary and source set. The JNI contract uses a fake
backend. It checks cancellation, PCM callbacks and lifetime. It does not
run the real TTS model.

The separate Chatterbox frontend test requires a 72,765-byte tokenizer
that was missing from the local cache. No model was downloaded to replace it.

## First authorized phone comparison

Use the [FOSS Debug setup and staging instructions](../../../scripts/speech/overlay/README.md#run-on-an-authorized-test-device)
on an ARM64 test device. Keep the same seven Parakeet recordings, speech
package, target and volume. Pass each translator's unpacked, verified files.
For each model, run once without `--warm-steady-state` and once with it.
Give each run its own output directory.

```sh
python scripts/speech/overlay/translation_replay.py --serial "$ANDROID_SERIAL" --ct2 /path/to/ct2-small100-int8 --model ct2-small100-int8 --passes 0 --combined --injection-mode controller_start_production --out build/small-cold
python scripts/speech/overlay/translation_replay.py --serial "$ANDROID_SERIAL" --ct2 /path/to/ct2-melser-v67-en-es --model ct2-melser-v67-en-es --passes 0 --combined --injection-mode controller_start_production --out build/melser-cold
python scripts/speech/overlay/translation_replay.py --serial "$ANDROID_SERIAL" --ct2 /path/to/ct2-melser-v67-en-es --model ct2-melser-v67-en-es --passes 0 --combined --injection-mode controller_start_production --warm-steady-state --out build/melser-warm
python scripts/speech/overlay/translation_replay.py --serial "$ANDROID_SERIAL" --ct2 /path/to/ct2-small100-int8 --model ct2-small100-int8 --passes 0 --combined --injection-mode controller_start_production --warm-steady-state --out build/small-warm
```

Repeat with the opposite order. Compare matched clips within each startup
mode. Check original caption latency, eligible and rejected drafts, first
target, final coverage, revisions, queueing and inference. Read numbers,
names, negations and repetitions against the source. Test Clear, Stop,
model changes and removal in the UI. Collect memory and thermal data
separately. Keep the existing preset until physical measurements and human
review support a change. Follow with QuickMT INT8 English → Arabic and
Nemotron Auto with SMaLL-100 across the five languages.
