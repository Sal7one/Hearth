# Work allocation and independent review

[Plan](README.md) · [Architecture](android.md) · [First ports](engines.md) · [Native ports](native-ports.md) · [Verification](verification.md)

This is a handoff for a **future** engineering run. The coordinator owns the integration branch and decisions. A reviewer can work from the packet without access to the phone. No one should start coding merely because a task appears in this table.

## 0. Preserve the actual starting point

1. In the standalone Hearth checkout, read `AGENTS.md`, `git status --short`, `git rev-parse HEAD`, the ordinary and staged diffs and the list of untracked files. Review native binary provenance separately. Preserve existing work and identify unrelated tasks. A patch of tracked files alone omits the untracked replays and data.
2. Locate `CaptionDraftTranslation.kt`, `CaptionSentenceContext.kt`, current `CaptionTranslationBridge.kt`, `scripts/speech/overlay/`, `docs/android-overlay-timing.md` and `docs/benchmarks/2026-12-29-android-overlay/`. Confirm the updated `parakeet-live.json` and `nemotron-auto.json`, test sources and required pinned libraries exist. Never copy secrets, private APK signing data or downloaded model directories.
3. Establish a reviewed baseline commit or deliberately prepared local snapshot before creating isolated implementation worktrees. Do not assume a new checkout of `8f4da277` is enough. Record SHA, dependency pins, source digests, local-only prerequisites and a hash of the pilot JSON. A release branch or a push is unnecessary.
4. In a fresh copy of that baseline reproduce both offline scores, check the tests in [verification](verification.md), verify inventory and record pre-existing failures. If prior changes remain disputed, continue independent review and fixture design against the documented snapshot. Resolve the disputed base before integration.

**Exit.** One reproducible build base shared by every worker, with a named coordinator, handset operator and reviewer. No uncommitted source from a different checkout is silently missing.

## 1. Work owners

The following 16 assignments are independently reviewable. They are work packages, not a requirement to run 16 concurrent compilers. Give each implementation agent one worktree and one owned scope. Assign one integration owner per shared file.

| Owner | Owns | Depends on | Hand back and stop when |
|---|---|---|---|
| 01 • Coordinator | Base manifest, architecture decisions, public Kotlin contracts, integration branch and final report | 0 | Frozen interface tests compile against old and fake sessions. Resolve cross-owner diffs here. |
| 02 • Provenance | Manifest data, model links, notices, original vs mirror checks and license review register | 0 | Each proposed file has source, revision, bytes, digest, applicable terms and decision for evaluation, import, direct download and redistribution separately. |
| 03 • Benchmark tooling | `scripts/speech/overlay/`, test schema, scoring, public fixtures and offline CI | 0 | Historical results still validate. Incomplete and wrong-model traces fail. A specialist reports only its verified directions. |
| 04 • Android replay and handset | DEVICE tests, device reservation, thermal log, raw app and frame traces | 03 for schema, 01 for build | One operator reproduces both controls on authorized hardware before candidates. Sanitized results are reproducible. |
| 05 • Scheduling | APP/caption/CaptionDraftTranslation.kt, controller, source evidence integration, visible prefixes | 01 | Slow and stale translator tests pass. CC-only never opens a translator. Candidate, controller and bridge agree on draft eligibility. |
| 06 • Bridge and lifecycle | JNI/CaptionTranslationBridge.kt, CORE/CaptionTranslations.kt and related concurrency tests | 01 | Race suite covers every matching request and stale callback, reset, close, timing, full queue and network deadline. |
| 07 • Context | APP/caption/CaptionSentenceContext.kt, new local history component and fixed context fixtures | 01 | No provisional or cross-speaker contamination. Toggle matrix, both clocks, wrong history and correction tests pass. Supply narrow controller integration instructions to 05. |
| 08 • Setup and packages | Local catalog and import wiring, readiness, preset and model settings, translations, regression tests | 01, 02, model descriptors | Upgrade preserves settings. Unsupported and unavailable models explain why. One package succeeds offline through visible selection and removal. |
| 09 • CT2 specialists | E1, optional reverse and Arabic specialist recipe data, CPP/translation/ct2 and CT2 session changes | 02, 03 | Greedy model parity, aliases for online/offline, unknown tokens and cancellation proven. Beam 2 remains isolated. |
| 10 • GGUF integration | Shared TextModel, translation JNI, local session and protocol changes. E2 PFML3 | 01, 02 | One pinned CPU path reproduces control IDs and known-language Sub messages. Existing GGUF prompts still pass. |
| 11 • GGUF experiments | E4 Zhiyi and E5 Mini, isolated prompt builders, test fixtures and parity notes. Hy-MT3 screening | 02, 03 | Separate prompt and tokenizer traces, failure cases and recommendation per family. Supply patches for shared wiring to 10 and specs to 08. |
| 12 • VoxNexus | E3, dedicated graph session, tokenizer, exporter and package fixture | 02 | ORT compatibility measured using packaged libs, external data verified, cache ownership and output parity proven or first blocking operator documented. |
| 13 • ARM specialists | N1 QingYi and N2 RWKV isolated reference/kernel harnesses, in that order | 02 | Reference before SIMD, differential tests, memory budget, cold/warm trace and explicit stop/go per port. No production loader changes. |
| 14 • Additional runtimes | N3 simultaneous policy simulator, N4 Arabic, N5 modular packaging and N6 ExecuTorch feasibility reports | 02, 03 | Independent design and resource estimate per candidate. Propose separate follow-up workers only where an experiment meets the expansion criteria. |
| 15 • Build and release engineering | CMake roots, ABI policies, pinned dependencies, manifests, staging, binary verification, APK audit | 0 for controls, selected port owners for staging | Every shipped binary matches source, license and ABI record. Optional backends report real placement. Both variants audited. |
| 16 • Independent quality review | Held-out split, blinded comparison, statistical analysis, accessibility and regression report | 0 for preregistration, 04 for evidence | Recompute results without relying on model-owner summaries. File explicit counterexamples and unresolved language-reader needs. No self-approval. |

**Collision rules.** Owner 01 controls the optional translator interface. If it shares `LocalTranslationSession.kt` with 10, establish the seam first or add a separate interface file. Owner 08 merges all changes to `Ct2Catalog.kt`, `TranslationCatalog.kt`, the shared local opener and setup. Owner 05 alone integrates calls into the controller. Owner 15 alone stages shared binaries and edits ABI lists, root build files and `SHA256SUMS`. Model owners submit isolated data and tests to those owners. Host probes write under unique ignored output directories. Do not point multiple builds at the same native dependency checkout or run timing tests alongside compilers.

## 2. Order and merge strategy

| Wave | Work | Merge condition |
|---|---|---|
| A • Review | 01, 02, 03, 15 and 16 establish base, evidence and test criteria. Remaining owners inspect their code read-only. | Reproducible inputs and accepted scope. Unknown rights explicitly marked. |
| B • Contracts | 01 lands the opt-in seam. 05, 06 and 07 implement against fakes. 08 preserves prior settings. Model owners produce isolated host traces. | Behavior of current models is unchanged under default capability values. Baseline scripts pass. |
| C • First production path | 09 → 08 → 15 → 04 integrate one verified Melser test package. 10 and 12 continue independently on Sub and Vox. | One real, removable model completes the normal controller path with no changes to production defaults. |
| D • Five-language comparison | Integrate E2 then E3 separately. Measure each before changing the next variable. Add E4 and E5 only when they address an open performance or quality question. | Confirm fixed and Auto coverage separately and publish the losing cases. |
| E • Native extensions | 13 and 14 return experimental data. Admit one bounded runtime change at a time, repeating ABI and existing-model controls. | A genuine benefit over the best existing pair, or a written decision to defer. |
| F • Selection | 04 and 16 independently verify finalists. 08 and 15 stage approved changes only. 01 reconciles the final report. | Exact devices, settings, use cases, failures, rollback and reviewer decisions accompany each proposed default. |

Do not hold the entire effort for a research-only dependency. If a candidate fails, retain the reproducible failure and advance the next independent candidate. Revert a failed dependency upgrade without throwing away a useful test harness.

## 3. Message for each implementation owner

Copy this after assigning a role, replacing every bracketed value.

> You own [number and scope] for Hearth Android live translation. Start at [base SHA] in [isolated checkout]. Read AGENTS.md, the plan index, your engine or runtime chapter, the current implementation and the verification gates. Write only [paths]. Use [frozen contract revision]. Send shared-file changes to [integration owner]. Preserve unrelated modifications. First report a baseline and a falsifiable hypothesis. Then return the smallest verified change with exact commands, evidence, known failures and a way to revert it. Label host, emulator and physical Android evidence separately. Do not publish, change other providers, drive the owner's device, supply credentials or run paid calls. Use the designated device operator for approved measurements. Report blockers with the failing operation, artifact revision and a minimal reproducer.

## 4. Message for independent AI reviewers

> Review this proposal as if you will maintain Hearth's native Android stack. Review only. List the highest-impact issue first, cite the plan section and code path or primary source, give a concrete failure trace, then recommend a smaller fix and a test that would catch it. Mark assumptions you could not check. Recompute at least one metric from pilot.json. Decide whether the first three integrations are ordered sensibly. Do not turn an unverified upstream benchmark into a phone claim.

Assign different reviewers one question each.

1. **Concurrency.** Can a cancelled or matching result survive Clear, source correction, model switch, speaker change, translated prefix fallback, history-off or a pending native open? Who owns a native pointer at each boundary?
2. **Native correctness.** Which tokenizers, BOS/EOS rules, templates, operator shapes, quantized layouts, ABI checks or GPU assumptions can make a plausible translation silently wrong? Where does a shared pin upgrade affect other speech engines?
3. **Quality and statistics.** Are the sampling units independent? What error would chrF miss? Can a translator game first-target timing? Which held-out pair or dialect would most likely invalidate a default?
4. **Product and accessibility.** Can an English or Arabic speaker start with one setup choice, recover from missing language tags, run offline, see the original during errors, change model and return without lost settings?
5. **Privacy and distribution.** Which exact artifacts may be evaluated, converted, shipped or fetched? Where could raw speech, translation history, model paths, keys or identifiers escape into logs or a provider?
6. **Simplification.** Which new abstraction, library or kernel can be deferred by reusing a verified path? What single counterexample would justify bringing it back?

## 5. Evidence required to close a task

```text
Owner / task / proposed role / status
Base SHA / change SHA or scoped patch / dependency pins
Model repository + revision / files + hashes / term and notice record
Exact direction(s), source mode, device, ABI, runtime and selected compute
Baseline and candidate, identical inputs, commands and sanitized trace paths
What improved / what got worse / missing evidence / sample and uncertainty
First failing input or stated absence of failures
Current package behavior / settings migration / failure and recovery
Files touched / proposed shared-file changes / rollback and retest
Independent reviewer / outstanding objections / recommended next decision
```

Use **unassessed**, **reference reproduced**, **host parity**, **Android functional**, **phone measured**, **eligible for a named role** and **deferred with reason**. A phone result does not imply redistribution approval. A passing architecture review does not imply a model is integrated.

## 6. Final review agenda

- Have every model owner demonstrate one failure, not only their best clip.
- Rebuild the comparison from the saved traces. Select the default, optional and hidden routes separately per language and device class.
- Confirm that missing or unsupported models have a legible failure state and an immediate CC-only recovery.
- Review the license and storage impact of every new runtime, including the no-model-installed case. Remove abandoned experimental dependencies from shipping variants.
- Verify the exact APK with all candidate-specific native code enabled and disabled, then test the rollback package. Record what remains untested. Do not announce measured speed or language coverage beyond those results.
