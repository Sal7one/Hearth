# Android architecture and behavior

[Plan](README.md) · [Models](engines.md) · [Verification](verification.md)

The left side of this diagram exists today. The capability checks, immutable history snapshots and optional native ports described below are proposed changes. Keep the current application service in charge of capture and the controller in charge of timeline state.

```text
16 kHz input → existing bounded speech processor → CaptionEngineController
                                                      │
                          ┌───────────────────────────┴───────────────────────────┐
                          ↓                                                       ↓
                publish original now                                   route and source check
                 CC and current draft                                   /          |         \
                                                              integrated      local        network
                                                                speech          |           finals
                                                                              /   \
                                                   sample changing partials      phrase or final
                                                                      \           /
                                                                  bounded bridge
                                                                        ↓
                                                         request + optional context
                                                                        ↓
                                                      Kotlin session → JNI → native model
                                                                        ↓
                                                        generation and revision check
                                                                   /           \
                                                         replace preview     settle once
                                                                            /         \
                                                                       history       optional TTS
```

## 1. Locate ownership before changing code

Use these directory abbreviations in this packet. Names following them are paths, not proposed packages.

| Name | Directory from Hearth root |
|---|---|
| APP | `app/src/main/java/com/sal7one/transiber` |
| JNI | `common-jni/src/main/java/com/sal7one/common_jni/translation` |
| CPP | `common-jni/src/main/cpp` |
| CORE | `hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core` |
| DEVICE | `app/src/androidTest/java/com/sal7one/transiber/caption` |

| Current location | Current responsibility | Planned boundary |
|---|---|---|
| APP/caption/CaptionTranslationRoute.kt, CaptionTranslationReadiness.kt | Original, integrated speech and explicit text route selection | Resolve a single effective route before startup. Explicit text translation prevents double translation. Original mode opens no translator. |
| APP/translation/CaptionTranslatorChoice.kt, ConversationTranslationSettings.kt, LocalTranslationModels.kt | Saved selection, translator snapshot, local installation and opening | Snapshot immutable model, source policy, target, execution options and package version at open. Keep camera, reading, typed and conversation callers stateless by default. |
| APP/caption/CaptionEngineController.kt | Session lifecycle, local partials, line IDs, compatible translated prefixes, history, read-aloud | Sole owner of generation, turn identity and publication. Invalidate UI prefixes on any binding change. Capture model-facing history only after successful settlement. |
| APP/caption/CaptionDraftTranslation.kt | Samples the latest draft. Currently recognizes specific CT2 IDs. | Consult the same capability and route decision as the bridge. Preserve revision checks, retries and headroom. |
| APP/caption/CaptionSentenceContext.kt | Joins fragments of an unfinished thought under one ID | Keep this separate from the history of completed bilingual turns. Preserve first-fragment deadlines. |
| JNI/CaptionTranslationBridge.kt | Opens a worker, bounds the queue, prioritizes finals, checks stale results, network deadline and cache | Carry an optional immutable request snapshot. Preserve the old entry points for stateless callers. Never publish a late result into another turn. |
| CORE/CaptionTranslations.kt | Up to 32 local results keyed by text and source, assuming fixed target/model | Initially bypass for context-sensitive requests. Add a stronger key only if profiling justifies it. |
| JNI/TranslationAdapter.kt, LocalTranslationSession.kt, Ct2TranslationSession.kt | Maps models and owns Kotlin-to-native sessions | Add optional live capabilities. Leave the existing text contract and typed translation behavior intact. |
| APP/setup/LocalBundlePreset.kt, PortableSetupCatalog.kt, PortableSetupPlan.kt, PortableSetupActions.kt, LocalBundleUi.kt | Resolves packages and applies presets | One coherent route for setup, picker, readiness, package manager and service. Preserve saved custom selections. |

**Acceptance.** Trace Original, integrated speech, explicit local, explicit remote and unavailable-model cases from persisted config through open and final delivery. Count opens. Exactly one intended translator runs for a translated line. Original and already-integrated paths open zero secondary translators.

## 2. Express what a session can actually do

Start with internal types, implemented next to their real consumers. Reuse existing Kotlin language normalization, direction and timing types. The following signatures are design sketches. No interface with these names is assumed to exist.

```kotlin
enum class HistoryInput { NONE, SOURCE_TAIL, PAIRED_TURNS }
enum class DraftInput { NEVER, KNOWN_SOURCE, TARGET_ONLY }
data class LiveCapabilities(
    val directions: Set<TranslationDirection>,
    val history: HistoryInput,
    val drafts: DraftInput,
    val abortOneRequest: Boolean
)
data class SettledTurn(val source: String, val translated: String)
data class LiveRequest(
    val generation: Long, val line: Long, val revision: Long,
    val source: String?, val target: String, val text: String,
    val speaker: Int?, val historyRevision: Long,
    val turns: List<SettledTurn>, val provisional: Boolean
)
interface ContextualCaptionTranslator : CancellableTextTranslator {
    val live: LiveCapabilities
    suspend fun translateCaption(request: LiveRequest): String
}
```

- Model metadata supplies the maximum supported directions and history shape. Intersect with the ABI, installed assets, actual open backend and measured role. A descriptor cannot override a failed open or an unverified package.
- Default unadapted models to stateless final text. Map today's validated SMaLL-100 and QuickMT behavior explicitly before replacing string checks. All other preview entries start disabled until the draft tests pass. Keep native request cancellation distinct from closing a translator.
- A display draft is a replacement translation of the current text. Incremental decoding with irrevocable commits is a different protocol. Add a streaming interface only for a model that can consume partial source and recover from source edits. A token callback by itself provides no such guarantee.
- Build the request on the serialized timeline. Copy the bounded list. Keep model fingerprint, prompt version, target, context mode and backend immutable for the lifetime of a generation. Use a new generation when any changes. Never accept model-produced text as trusted prompt syntax.
- Keep Android clocks, handles, files, prompt tokens and device policy out of common code. Move value types to CORE only once a portable consumer benefits. Do not change the public desktop SDK to run this experiment.

**Acceptance.** A fake old translator still handles its original call. A paired fake receives the expected list. A current-only model cannot see an earlier turn. Missing capability data never silently enables drafts or outbound traffic.

## 3. Schedule without blocking CC

1. **Publish first.** Use the same original text path whether translation is cold, failed, busy or disabled. No disk verification, download, tokenization or native call inside the audio callback or main-thread state update. Measure times immediately before and after publication.
2. **Check every existing gate.** Update the CT2-specific check in controller startup, draft eligibility in the sampler and worker admission in the bridge together. Keep current input guards and start from the present headroom rules. Inspect ASR time divided by audio duration, currently below 0.7, and backlog, currently at most 3,200 samples at 16 kHz. A slow device drops speculative work first.
3. **Sample.** Current delays are 40 ms for Parakeet, 120 ms otherwise, a 500 ms sample interval and up to twelve 100 ms retries if the worker is busy. Preserve these control values initially. Coalesce to the latest revision. Avoid retry loops across clear, pause, supersession or stop. Profile before tuning.
4. **Prioritize.** Preserve a single local worker, three waiting final slots by default and one opportunistic draft only when idle. A new final invalidates conflicting provisional work. Replace a newer revision of the same ID in place. A full queue preserves CC, emits the existing actionable failure and records the reason. Do not create a second unbounded worker behind the bridge.
5. **Treat running calls honestly.** Invalidating a result is immediate. It does not guarantee native compute stops. Where aborting one request is unsupported, allow it to finish and discard the stale output. If that delays finals unacceptably, disable that model's drafts. Preserve the existing 20 s local age limit and 4 s network budget as outer failure checks. Add separate usefulness measurements for previews.
6. **Commit on the owning timeline.** Before attaching any output, recheck bridge identity, generation, line, revision, source, target and context identity. Confirm ownership again after dispatch back to Main. A final may be promoted from a draft only if its full inputs match and source was confirmed. History-aware promotion starts off. A stale success, failure or status update changes nothing.

**Acceptance.** Inject 100 rapidly changing partials, a 2 s noninterruptible request, four finals, retraction and stop. Report every offered, accepted, replaced, dropped and settled event. No lost original, duplicate TTS, orphaned preview or stale notice. A draft never extends the required end-of-audio drain.

**Startup is independent of draft eligibility.** The controller's CT2 check allows translation preparation to overlap ASR startup. Retain the current CT2 behavior. For a new backend, compare sequential and overlapped starts with peak PSS, first CC and cancellation during model open. Until those pass, open after speech readiness in the background. Do not infer that a model is safe to load alongside ASR from its ability to decode drafts.

**Three independent switches to test.** The live sampler currently requires both `showPartial` and `useSentenceContext`, a translated display, a local eligible model and a short input with letters. The initial migration must reproduce those existing rules. Prior-turn history is new and initially off. Never enable bilingual memory just because phrase joining is enabled. Run all eight combinations of source partials, same-turn joining and previous-turn memory with the following expectations.

| Source partials | Join unfinished fragments | Expected behavior with previous-turn memory off or on |
|---|---|---|
| Off | Off | No partial preview. Translate each confirmed source. Only history-on can include previous settled turns. |
| Off | On | Confirmed fragments can join. No ASR drafts. Only history-on adds prior completed pairs to the joined input. |
| On | Off | Show source drafts immediately. Preserve existing final-only translation behavior in this combination initially. A later independent draft setting needs its own controlled trial. |
| On | On | Use eligible translation previews, retaining the current 4–240 input guard and language-specific boundary rules. Changing history alone must not suppress otherwise eligible drafts. |

The bridge rejects captions above 2,000 Kotlin string units before the independent native byte and token caps. Test all boundaries with non-ASCII text. In `offer`, matching can reuse either a removed draft or a pending final for the same ID. Cover both, including same text and source with a new history revision. Never let reusing an old request silently replace its delivery function for a different context.

## 4. Decide what to translate

| Source state | Known-source model | Existing proven target-only preview | Final policy |
|---|---|---|---|
| English Parakeet or explicit supported source | Translate when eligible | Same | Resolve validated direction and settle once. |
| Nemotron Auto, tag still missing | Show CC, wait for valid source | Current SMaLL-100 may attempt a local display-only preview | Never store, reuse or promote the guess. Resolve again on the confirmed event. |
| Mixed label, conflicting or unsupported source | Withdraw incompatible preview | Withdraw any guess | For new history-aware Auto routes, preserve the original and explain the limitation. Keep existing stateless final routing compatible as described below. |
| Same source and target | No model invocation | No duplicate line | Keep original and mark the route as a pass-through. |
| Source changes after a tentative result | Invalidate the prior binding | Drop provisional result | Clear incompatible turn memory and reissue only a current supported request. |

Use `TranslationSourceEvidence`, `sentenceLanguage` and existing route policy. The current stateless resolver can recover one matching source from majority script even for `mul`, as exercised in `TranslationSourceEvidenceTest.kt`. Preserve this legacy final path. For new context-sensitive Auto routes, retain the raw ASR tag and reject mixed input before that fallback. Test a majority-Latin bilingual line, Cyrillic plus Latin, two same-script candidate languages and a user-selected explicit source. An explicit supported setting controls final routing, but a conflicting ASR tag must break the context chain. A model that accepts a target-only prompt still requires evidence before it can translate unidentified drafts safely. Do not imply Parakeet 110M recognizes all five languages. Test Mandarin text tags separately from speech tags and preserve Arabic dialect choices where supported.

**Acceptance.** Test tag arrives early, late, never, after a correction, after a target switch and after Stop. Repeat with mixed, unsupported and same-language input. No preview becomes an unconfirmed final.

## 5. Preserve context without adding a mandatory pause

**Unfinished text.** The existing fragment path uses up to four parts, 320 characters and 5 s from the first fragment, shortened to 1.2 s for read-aloud. A join is constrained by speaker, language, wall time, audio sample time, script and punctuation. Keep those controls as the baseline. Offer a translated preview immediately when eligible. A new word must not restart the original deadline. Do not hold original captions until expiry.

**Completed history.** Prototype zero, one and two preceding settled pairs. Default experiments to one. Keep history in process memory only. Bind it to one generation, language pair, speaker and model. With no speaker IDs, treat the active continuous segment as one provisional speaker, clear on detected turn boundaries and explicitly test cross-speaker contamination. Start with a proposed 15 s idle cutoff based on captured audio and elapsed monotonic time. Compare against no history. Do not invent speaker identity or gender.

1. At request creation take the last contiguous, already settled pairs in timeline order. Never wait for a pending predecessor. Keep a snapshot stable while decoding. A pending gap cannot be filled by an unrelated older line. New history can affect future requests. It never rewrites a committed line.
2. For PLaMo, budget the entire rendered prompt plus reserved output in actual model tokens. Drop oldest pairs whole. Preserve the entire current line or split at safe boundaries through the established text chunker. For Zhiyi use only the last 80 Unicode code points of preceding source text, without cutting a surrogate. Omit empty context fields.
3. Never seed history with UI drafts, provisional guesses, superseded fragments, failed translations, duplicate integrated output or text from another feature. Settle on the controller timeline and store one in-memory pair per settled source span. Disk history and read-aloud are optional independent sinks. Test with `saveCaptionHistory=false` and verify no disk write occurs. For overlong contextual input use `TextTranslationChunks.split` with token-budget checks, then issue contextual calls on one frozen snapshot. Its existing `translate` helper calls the stateless interface. Return all chunks in order or fail the entire line. Never persist intermediate chunks.
4. Clear on Clear, Stop, pause boundary, audio seek/restart, incompatibly changed source or target, route, model, speaker, or context setting. Preserve an already visible settled line when safe. On shutdown drain only still-owned finals as the existing controller permits. Respect muted/paused state.
5. Disable the text-only LRU, matching in-flight draft promotion and cross-turn UI prefix reuse for contextual paths until all three use the same identity. If restored, include model and template fingerprint, generation, speaker, source, target, input text, history revision and relevant decode settings. Keep a current-turn prefix only if the original remains compatible. Test “can” → “can't”, “cat” → “catch”, Chinese without spaces and Arabic punctuation.

**Acceptance.** For identical “The bat is black” after a cave and a baseball conversation, inspect the exact model inputs as well as Spanish output. Run both orders, back-to-back and across Clear. A prior validated answer must not leak through any cache. Test history-off parity and a missing, wrong or delayed previous translation. See [controlled examples](pilot.json).

## 6. Native ownership, installation and user experience

- Keep Kotlin handles in `com.sal7one.common_jni`. Give each open handle one serialized owner. On reset invalidate outstanding work without permanently cancelling the session. On close make pending requests stale, cancel once, wait for the worker outside locks, then destroy once. Do not destroy a buffer, graph or context still referenced by a native call. Test open failure, cancellation during open, duplicate close and concurrent switch.
- Keep package, tokenizer, template and native protocol versions together. Verify every file size and SHA-256 before activation. Stage to a fresh private location, validate the complete set and atomically promote. Preserve the last good version across failed upgrades and interrupted downloads. Keep existing root manifest, expansion, path, symlink and duplicate entry checks. Explicitly whitelist external graph data and reject path escapes.
- In Play, show required package size, estimated installed size, license and source before downloading. Gate network clients and download delegation with `ByokPolicy.FEATURE_BYOK`. Never send provider secrets to file hosts. In FOSS offer file import only. An unavailable license, ABI, backend or model is a visible limitation with a way to keep CC running.
- In setup show the language direction, “Live previews” or “Complete phrases”, on-device or network processing and a short preparation/error state. Changing target, context or translator must invalidate its binding without unnecessarily restarting speech. Do not reset saved per-model timing or change other feature providers on upgrade. Reuse existing localized strings and translation workflows. Check compact phone, font scaling, RTL Arabic, mixed numbers, Simplified Chinese wrapping and floating controls.
- A failed model switch leaves the previous package on disk. Offer reselect or CC-only. Never silently send data off device. Switching a live local translator cannot leave two heavyweight sessions resident without a separate measured memory decision.

**Acceptance.** Starting from a prior setup, upgrade, import while offline, interrupt an update, simulate low space, remove and reselect a model during speech and restart the process. Verify persisted choices, visible status, no surprise download and native allocations returning to the idle baseline. Include both flavors in the [release checks](verification.md).
