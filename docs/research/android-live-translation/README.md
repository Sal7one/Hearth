# Hearth • Android live translation engineering plan

29 December 2026 · **Android implementation in progress** · Default models unchanged.

Start with the [implementation and test record](implementation.md) and the
[Windows experiment results](host-experiments.md). The Android catalog now
offers Melser v67 for English → Spanish as an experimental option. SMaLL-100
remains the Spanish and multilingual control. Keep QuickMT INT8 for English ↔
Arabic comparisons. The original research plan below includes future work.

**Goal.** Keep original captions immediate. Translate a changing sentence early enough to read along, then settle one accurate translation with the benefit of recent conversation. Support English, Spanish, Russian, Arabic and Mandarin speech with Simplified Chinese text. Start with Android phones, including the Galaxy S22 Ultra. Keep the interfaces usable by Quest and desktop later.

**First experiment.** Replay English Parakeet → Spanish with existing SMaLL-100, Melser v67, VoxNexus and PLaMo 3 Sub on the same phone. In parallel, replay the five-language Nemotron path. The hardest test is the cost of running speech and translation together while the phone warms up. A missing Android runtime is a work item. A candidate advances according to evidence, licensing and the cost of maintaining that runtime.

## Read this first

| File | Who needs it | Decision it supports |
|---|---|---|
| [Evidence and source pins](evidence.md) · [portable pilot data](pilot.json) | Everyone | Which observations are real, which need replication, and what is the correct baseline? |
| [Android runtime and overlay](android.md) | Android, Kotlin, native, UX | Where do requests enter, how are drafts and context handled, and what can cross JNI? |
| [First model ports](engines.md) | Model and runtime owners | How do we reproduce PLaMo Sub, VoxNexus, Melser, Zhiyi and MiniTranslator? |
| [New runtimes and other candidates](native-ports.md) | C++ and research owners | Which native components should we write, which can we reuse, and when do we stop? |
| [Measurement and release criteria](verification.md) | Performance, language reviewers, QA | How do we compare the same work, detect regressions and decide eligibility? |
| [Work allocation and review packet](swarm.md) | Swarm coordinator and independent reviewers | Who writes what, in what order, and what evidence comes back? |

Paths to code in this packet are relative to the **Hearth** repository, not its parent. Read Hearth's `AGENTS.md` and the actual working tree before execution. This packet can be reviewed away from that tree. The embedded measurements survive a clean of `build/`.

## Decisions proposed for review

1. **Ship one useful vertical slice first.** Prove install → selection → live caption → clear/stop → history in a private Android test build. Start with Melser English → Spanish using the existing ARM64 CTranslate2 backend. It is a small integration experiment with known semantic errors. Keep the current preset during evaluation. Use this first slice to validate the shared path without waiting for a GGUF dependency change.
2. **Run two five-language contenders.** Make PLaMo Sub the first experiment in paired history. Make VoxNexus the first new encoder-decoder runtime. Test them both on all 20 directed pairs, with source-language availability reported separately. Neither may inherit SMaLL-100's special unknown-source behavior by assumption.
3. **Separate three decisions.** Speech determines when to publish CC. The overlay decides whether a partial translation is still useful. The translator decides how to use preceding text. Never increase a speech window to give a translator more time. An explicit user timing override continues to win.
4. **Spend native effort where it can change a decision.** Run an English ↔ Chinese ARM investigation with QingYi in parallel. Establish a reference and memory budget before implementing RWKV kernels, Marmot assembly, or a new ExecuTorch dependency. Keep negative results, exact revisions and reasons to revisit them.
5. **Respect the user's runtime choices.** Local mode stays local. Network options remain deliberate choices in supported builds. Existing typed, camera, reading and conversation selections keep working. No automatic upload, remote fallback, paid requests or new device permissions.
6. **Choose by route and device.** A model can qualify for one fast language pair, final translations only, manual import only, or research only. One pair passing cannot qualify a five-language automatic preset. Selecting a model for previews and a second model for finals is a separate memory experiment.
7. **Defer adjacent products.** Use a portable request contract and reusable C++ implementations. This phase changes Android only. PC-assisted translation is an experiment. Quest packaging, headset testing, new PC services and a release require separate work.

## Product behavior to design toward

| Setup choice | Speech | Translation | What the person sees |
|---|---|---|---|
| Original captions | Current engine and Auto or saved override | None | First words as soon as the recognizer supplies them. No translator checks, model loads or context waits. |
| Live English translation | Parakeet TDT-CTC 110M Q8, English, Auto, drafts on | Current SMaLL-100 control, test other direct pairs individually | Original above a revisable translation. Keep the Spanish line readable through harmless source extensions. A correction may retract the wrong ending. |
| Live translation · multilingual | Nemotron 3.5 Q8, Auto or explicit language | Current SMaLL-100 control, challenge with Sub and Vox | One installed speech package and one translator for all five languages. Show CC while a required language tag is missing. Show why a translation is delayed. |
| Translate complete phrases | Same speech settings | Compare Hy-MT2 against qualified history-aware models | CC still updates immediately. Translation may wait for a phrase. History and read-aloud use only the chosen settled result. |
| Custom | Preserve manual choices | Installed, verified models or explicitly configured provider | Display supported directions, local or remote processing, download size, readiness, draft availability and the reason for any limitation. |

The first three named translation paths above refer to the current local checkout. Proposed labels and behavior changes should be checked against the live settings before implementation. Avoid a separate “speed” control for every translator. Default to automatic delivery with an advanced override and a reset that removes only that override.

## Execution order

| Checkpoint | Deliverable | Exit test |
|---|---|---|
| 0 • Freeze inputs | A reviewed base containing the overlay work, model provenance register and repeatable baseline | Fresh checkout contains the replay tools and latest data. Both existing translators rescore. Reviewers agree on measurement definitions. |
| 1 • Prove the route | Additive capability contract, isolated test translator, safe queue, replay evidence | Existing routes and settings remain unchanged with capabilities absent. An artificially slow translator cannot delay CC or publish after reset. |
| 2 • Run one real package | Melser test-only ARM64 package, same app path as existing models | Device or emulator with appropriate ABI actually loads the native library, translates, cancels and releases. Timings for selection require a physical phone. |
| 3 • Compare contenders | Sub, Vox, Zhiyi, Mini and specialist reports, each with a control | Each produces a reproducible output trace or a documented failure with a bounded next experiment. Unsupported routes are unavailable. |
| 4 • Measure sustained use | Blind review, paced replays, thermal and memory reports | Each proposed role passes its own [decision criteria](verification.md). Publish unresolved and losing cases in the review. |
| 5 • Integrate winners | Approved local packages, localization, upgrade and removal tests, release evidence | Both app flavors pass. The selected package runs through the production overlay on authorized hardware. A reviewer reproduces the rollback. |

A successful **research** outcome can be a documented decision to keep the current engine. A successful **product** outcome requires a working production path on Android. A benchmark-only library does not close an integration task.

## What has already been checked

- The original two Android translation reports pass the repository scorer. The offline suite now has 16 replay tests. No new Android phone measurements are included.
- The review snapshot has 114 model/configuration and direction scores from 342 text outputs. Each was recomputed from its three predictions. The separate seven-clip caption replay contains ten final English lines. The exact model file hashes were checked against the local screening assets.
- The pinned GGUF backend recognizes the PLaMo 3 architecture but rejects its tokenizer. See [the host results](host-experiments.md) for the isolated loader test. The CTranslate2 cancellation callback still requires greedy decoding.
- Local commits `39702b75` and `1c6f84d2` preserve the overlay and research baselines. [Verification](verification.md) describes the further checks needed before changing presets.

## Review boundary

This plan was written against local HEAD `8f4da277` plus substantial uncommitted overlay, preset, native and replay changes. A new checkout at that commit alone lacks some inputs. Do not reset, blindly stage, or split that tree between agents. [Checkpoint 0](swarm.md) explains how to establish a safe baseline.

The owner controls device testing. No ADB, device installation, authentication, cloud usage, push or release is authorized by this plan. Where permission or distribution rights are uncertain, proceed with the independent fake, host and design checks. Record the exact unresolved question for the coordinator.
