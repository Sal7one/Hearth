# What two Hearth forks teach us (December 2026)

Studied on 2026-12-12. Read-only: both forks were fetched into a scratch repository and read with git. No fork code was built or run. Claims marked *(inference)* come from reading code, not running it. Paths without a fork label are upstream paths in this repository.

| Fork | Branch studied | Size | Shape |
|---|---|---|---|
| [Ice0828/Hearth](https://github.com/Ice0828/Hearth) | `personal` @ 7ea0dde | 12 commits, 70 files, +1.0k/-0.4k (Dec 9–10) | Small, focused. Adds Cohere Transcribe 2 Nano, cloud auto-detect, "free" Google/Microsoft translation, and its own CI. Released `v0.30.5-fork.1` (arm64). |
| [4morrbronwordrhin1970t-star/Hearth](https://github.com/4morrbronwordrhin1970t-star/Hearth) | `hearth-language-integration-20261212` @ 7bfe1e7, which contains its other branches | 38 commits, 989 files, +60k/-6.7k (Nov 28 to Dec 12) | Big rewrite. Adds offline CT2/GGUF packs, a plugin host, dictionary/grammar/LLM features, a new Android UI and 16 QA releases. About 28k of the added lines are a vendored UDPipe. Its own audit says it was never tested on a device. |

Both forks branch from bc6823b (Desktop 1.0.8). Neither has our 0.30.5 RC1–RC3 screen-translation work.

---

## 1. Bugs in upstream (verified in our code)

1. **Desktop translation adds line breaks.** `DesktopEngines.kt:432-444` (GGUF) and `:484-489` (CT2) cut the text into pieces of up to 500 characters at sentence boundaries, translate each piece, and rejoin the results with `"\n"`.
   - Long paragraphs come back broken into lines, and blank lines and spacing are lost.
   - The fork's `DocumentTranslation` shows a better approach: keep separators and edge whitespace as untranslated spans, and pass the tail of the previous piece as context.
2. **Cloud translation with an unknown spoken language.**
   - **What happens:** `CaptionTranslationBridge.kt:56-59` refuses whenever the source language is unknown, even for providers that detect it themselves (Google v2, Azure v3, DeepL, LibreTranslate `auto`).
   - **Why it's confusing:** the setup check `TranslationReadiness.kt:19` validates the request with an arbitrary source (`sourceLanguages.first{…}`) and reports "saved connection and supported languages". So setup says ready, and then captions refuse with a message about *local* translation.
   - **The fork's fix:** Ice0828 commit 7cb85b2 fixes this cleanly. It adds `supportsAutoSource` / `translateAuto` with safe defaults and drops the source field from the request, with tests. It forgot that DeepL and LibreTranslate can detect too.
3. **CI has been dead since 2026-10-22, and was red then.**
   - **History:** the last runs were Android green and Desktop failed. Every commit since carries `[skip ci]`.
   - **What breaks if it ran today:**
     - `android.yml` never installs `gettext`/`autopoint`, although `scripts/downloads/build-aria2-android.py:5` needs them. `:app:stageAria2Runtime` fails on the current Ubuntu 26.04 runners (Ice0828 runs 48310405257 and 48315312617).
     - Our gitleaks step (`git --log-opts=--all`) reported 1 finding when the big fork ran it unchanged (run 46100412184). It is not yet known which one *(see open questions)*.
4. **A flaky test.** `BenchmarkVoiceProbeTest.kt:30-39` asserts `engine.cancelled`.
   - **The race:** `ArticleReader` only calls `engine.cancel()` if the worker has not finished yet, so the test races. It failed in Ice0828 run 48313135473.
   - **The fix:** `ArticleReaderTest.kt:87-104` already handles the same race with a handshake in its fake engine; copy that.
   - Ice0828 changed production code instead (f6015dc: always cancel when collection was cancelled). The downside is an extra `engine.cancel()` after speech had already ended. For Moss that means the next article destroys the handle, then reloads the model and re-checks its hashes (`MossSpeechEngine.kt:24`).
5. **Nothing shows which builds are official.** Both forks publish debug-signed APKs under our application ID. Their version codes collide with ours (fork A uses 128, Ice0828 uses 120, we are at 122).
   - We have no release key and pin no signer.
   - `verify-release.py` only checks that APKs in one delivery share a signer. It would not catch a different signer, and it would not have caught "the PC-built APK won't update the phone".
6. **Every new engine has to be wired by hand in many places.** Ice0828's commit 49d2e57 lists five UI paths that silently mistreated the new engine: acceleration choices, the benchmark plan, the setup note, the browser title and the Manage dropdown. The only check that catches the ABI map is an instrumentation test that never runs on the host. Adding an engine touches about 25 files, and nothing checks that all of them were updated.

---

## 2. What we are missing, ranked

### Speech and translation
1. **Cohere Transcribe 2 Nano.** It covers 14 languages, Apache-2.0, a 456M model (334 MB Q4_K_M GGUF). Ice0828 commits 292846e, fff9ec5 and 49d2e57 are a good map of the work.
   - **What we can reuse:** a new `cohere_v2` kind in `transcribe_cpp_backend.cpp`, the export and `exports.map` entries, `speech_session.cpp` routing, `SpeechBackend`/`SpeechProfile`, a download pinned to a revision with size and SHA-256 (`handy-computer/cohere-transcribe-2.0-nano-gguf` @ e964315), native fixture tests, and the five UI paths above.
   - **What we must do ourselves:**
     - Rebuild the natives with our own toolchain. The fork built them with NDK shaderc v2022.3 instead of v2026.4, and its Vulkan library shrank from 39.5 to 25.0 MB.
     - Retest Cohere Arabic, Fun-ASR and Voxtral, because the transcribe.cpp pin bump (1dc22fa → fcdf11c) also changes the code under them.
     - Set `automaticSourceLanguage = false` until auto-detect is verified (the fork leaves Auto on while its own comment says it is unverified).
     - Test on a phone.
   - **Desktop has no Cohere engine at all** (not v1 either). That is a separate piece of work.
2. **Cloud auto-detect** (bug 2). Mark Google, Azure, DeepL and LibreTranslate as able to detect the source; local routes keep requiring a known source.
3. **Choose the speech model per language in Talk.** Ours runs both speakers through one caption model and only changes `streamLanguage` (`conversation/ConversationController.kt:162`), so an English-only model fails the Arabic speaker. The fork stores a model per capability and language, with Automatic as the default (`WorkspaceSpeechRoutes`).
4. **Translation routes beyond the English pivot.** The fork searches a graph of model edges (`OfflineTranslationRoutes`). Adopt it with:
   - a limit of 2 hops;
   - the user's explicit model choices preferred;
   - the pivot shown to the user;
   - one resident engine per leg. The fork funnels CT2, GGUF and a 2.5 GB "understanding" model through one slot, so mixed routes reload weights on every leg *(inference)*.
5. **Import your own CT2 packs.** The fork's `LocalModuleArchive.kt` validates imports carefully:
   - strict keys and regexes;
   - flat entries only, with Windows reserved names rejected;
   - size limits matching ours;
   - atomic publish that refuses to overwrite.

   Adopt the parser, with these changes:
   - Label imports "unverified", because the pack author writes the hashes.
   - Add Kotlin tests for the rejections (the fork only tests a Python copy).
   - Do not raise the 500 MB limit for ordinary catalog imports (the fork's `Ct2Archive.kt:16` does).
   - Start with CT2, since a stranger's GGUF would be parsed by llama.cpp.

### Product and UX
6. **Pick any language, then prepare it in place.**
   - **The gap:** our typed-translate picker only offers pairs the current model supports (`TypedTranslateScreen.kt:131`), so a new language means a trip to Models.
   - **The fork's flow:** the picker lists every catalog language (favourites, then widely spoken, then the rest). A missing pair opens a "prepare" sheet showing the models needed, the size (each shared file counted once) and free storage, with a confirmation. The requested translation waits and runs by itself once the files are ready (`LanguageWorkspace.kt:110-125`).
   - **Verdict:** good idea, rough UI. Rebuild it rather than copy it. Foss needs an import-only version.
7. **History for typed and camera translations, plus a draft that survives the app being killed.** The fork has search, reuse, share, export and multi-delete. Build it the same way as our caption history, with a schema version, and keep it out of backups. The fork writes the plaintext draft to backed-up SharedPreferences.
8. **Camera extras:** a torch, saving the image, Original / Translation / Text-box views, and retrying the translation without re-running OCR.
9. **A live caption transcript inside the app while the overlay runs.** The fork's `CaptionRunningPage` follows new lines until the user scrolls up.
10. **Model library by language, with bulk actions.** "What's ready for Arabic", select all/invert, a total-size preview, and bulk pause/resume in the download queue.
11. **Free the translation model before the mic or camera starts** (`TypedTranslationController.releaseForCapture`), so two heavy native models are never in memory together. We will need this if typed translate gets a mic.
12. **Desktop webcam capture for camera OCR.** The fork has a native Media Foundation / AVFoundation path in `hearth-media-decode --capture-photo`, with bounds, a 2048 px cap, a timeout and error output. This is in scope; review it before adopting.

### Architecture
13. **A shared engine and task core in hearth-core.**
    - `EngineLifecycle`: one resident engine per owner, keyed by config. It opens without being cancellable and publishes the handle before returning, and it supports retire and join.
    - `TaskService`/`TaskInbox`/`FinalContentLedger`: bounded queues, finals in order and exactly once, all-or-error.
    - Today each adapter re-implements this inline (`HearthPipeline.kt`, `DesktopEngines.kt` handle fields). This is the most reusable code in either fork. Port it with its own concurrency tests in hearth-core.
14. **One shared model catalog.** `ModelDescriptor` keeps the download pin (`ResourcePin`, byte ranges supported) separate from the installed-file pin. `ModelRegistry.pins` rejects two models that pin the same file differently. This fits our KMP direction; today Android and desktop each keep their own catalog.
15. **Native errors as codes, not text.** The fork decides whether to retry by matching native error strings (`HyMt2DocumentPrompt.budgetFailure`). Do the same thing with typed codes. Its `understandingProtocolVersion` symbol, which lets the app detect what the native library supports, is a good pattern.

### Build, CI and release
16. **Bring CI back, or replace it on purpose.** Fix the autopoint install and pin `ubuntu-24.04`. Then decide what `[skip ci]` should mean: for example run CI on tags and pull requests, or run the gates as a local pre-push hook.
17. **Separate building from publishing** (Ice0828 `build-android.yml:92-101`). The Gradle job stays read-only, and only a small publish job holds `contents: write`.
18. **Publish only from a verified run.**
    - Promote only from a run that passed, at one commit, from the expected workflow. Fork A's `publish-preview.yml:39-41` has the idea; its other workflows ignore it.
    - Then create a draft, upload, check GitHub's asset digest, and publish it (fork A's `publish-verified-android.py:47-61`). Never replace an asset.
19. **Check the signer across releases in `verify-release.py`.** Same package, a pinned certificate SHA-256, and a strictly higher version code (fork A's `android-vps-release.py:43-47`). This fixes bug 5 and the PC-versus-Mac signing surprise before anything is delivered.
20. **`verify-release.py --abis/--flavors`** (Ice0828), so a narrower delivery can be verified at all. Add a failure when APKs outside the selection are present.
21. **Offline acceptance test.** Run inference in an emulator in airplane mode, with fixtures pinned to the original publishers' revisions. Run it on dispatch or weekly, and use it as a release gate.
22. **Rebuild the natives from pinned source in CI and compare.** Today `verify-release.py` trusts each binary's self-reported `sourceSetSha256`. Nothing shows that the 309 MB of committed `.so` files came from that source.
23. **Small items:**
    - Retries in the desktop dependency downloader (fork A hit a transient 404 on the ONNX Runtime zip).
    - Read the vendored ggml revision from the compiled tree in `stage-expansion-runtimes.py` (Ice0828 fff9ec5).
    - The `strncpy` termination fix in `text_model_test.cpp`.
    - A watcher for our pinned upstreams (llama.cpp, transcribe.cpp, ONNX Runtime).
    - Gradle dependency verification.
    - Make `doctor.py` check Android prerequisites, including autopoint.

---

## 3. Do not copy

- **Network in foss.** Fork A's foss manifest requests INTERNET, ACCESS_NETWORK_STATE, REQUEST_INSTALL_PACKAGES and a download service. It flipped our build guard to *require* them (`app/build.gradle.kts:117-122` on its branch) and stopped running `verify-release.py`, which would have caught it.
- **"Free" Google and Microsoft translation** (Ice0828).
  - **What it is:** `translate.googleapis.com/translate_a/single?client=gtx` and `edge.microsoft.com/translate/translatetext`. These are the endpoints Google's Chrome extension and the Edge browser use.
  - **Why not:** they are undocumented, can break or be blocked at any time, likely go against the providers' terms, and send users' text to Google or Microsoft without any account. They also contradict our bring-your-own-key model.
  - **The real lesson:** people want translation that works with zero setup. On-device translation and a better first run are our answer.
  - Its one useful detail: the free Google endpoint returns text that is not HTML-escaped, so it must not be passed through `HtmlCompat.fromHtml`.
- **Running third-party executables.** Fork A has a desktop plugin host that runs a provider `.exe` with the user's full rights and network access, and discards its stderr. Desktop also trusts Tesseract and eSpeak `.exe` files from the fork author's GitHub releases automatically. On Android it installs an eSpeak APK. Its Android plugin discovery probably fails anyway: there is no `<queries>` entry at targetSdk 36 *(inference)*.
- **Shipping binaries we didn't build.**
  - Fork A pulls native DLLs out of earlier MSIs/APKs and repackages them.
  - Its AppVeyor build downloads an unchecked SDK zip and runs no tests.
  - It ships unpinned MSYS2 binaries.
  - It put installers on gofile.io.
  - It published releases from **failed** runs, and from mixed commits under one tag.
- **Dropping a SHA-256 pin because a package is signed.** Fork A replaced the pinned ONNX Runtime zip with a NuGet package that it signature-checks without pinning its content.
- **Publishing without checks.** Ice0828's `publish-existing.yml` republishes any run's artifact with `--clobber`, including APKs that failed verification. Ice0828 also deleted our secret scan, desktop workflow and ABI smoke test.
- **One copy-pasted workflow per release** with hardcoded run IDs; builds that change when an untracked folder exists; model weights bundled into the APK (about 630 MB).
- **A single resident slot shared by CT2, GGUF and "understanding" models**, combined with multi-hop routes.
- **Swallowed errors.** Fork A has several `runCatching { … }.getOrDefault(emptyList()/false)` spots (plugin registry, UDPipe and understanding availability, voice languages). Load errors only go to `System.err`. AGENTS.md says to surface real errors.
- **Fork A's Android UI.**
  - **Navigation:** phones get two tabs (Translation, Settings), and live captions, conversation and screen translation are buried in a "⋮ Other modes" menu.
  - **Lost settings:** Simple Home and the Simple/Advanced setup toggle become unreachable on phones.
  - **Strings:** 463 hardcoded English/Chinese strings through a `t(cn, en)` helper, so Arabic users get English, and the Chinese is Traditional while ours is Simplified.
  - **Code shape:** god composables (one screen is about 700 lines with about 60 pieces of state).
  - **Churn:** a move of about 300 files with no rule enforcing the new layers.
  - **Accessibility:** switch rows that TalkBack reads without a label.
- **Ice0828's binaries.** Rebuild instead.

---

## 4. Decisions only the owner can make

1. **Typed translation as the phone's landing page?** Fork A makes it the home. A "Quick translate" entry on Home would fit Hearth's caption-first identity better.
2. **Two-way typed editor, or keep that in Talk?** The fork's editor lets either panel be the source. Typing in the result panel probably overwrites the original with a back-translation *(inference)*.
3. **Plugins / third-party providers.** Out of scope today. If wanted, it needs its own design with OS sandboxing and signed publishers.
4. **Dictionary, grammar and LLM "explain" features.** Out of scope today.
   - The fork vendors UDPipe cleanly: MPL-2.0, files pinned, exports limited, attribution included. That is the pattern to follow if this is ever approved.
   - Its UD 2.5 models are **CC BY-NC-SA 4.0**, meaning non-commercial use only.
   - Its lexicon data comes from Wiktionary (CC BY-SA) and others.
5. **Glossary and style options for typed or document translation.** Only some engines support them.
6. **Official build identity.**
   - A real release key, or at least a signer pinned in `verify-release.py`.
   - Whether to ask fork authors to change their application ID.

## 5. Open questions

- Which file made our own gitleaks gate report a finding? Gitleaks is not installed on this PC. Candidates *(inference)*:
  - test tokens like `private-hearth-token-123456789` in `integrations/browser-extension/test/*.cjs`, added after the last green run;
  - the single `.gitleaksignore` entry no longer matching after history was rewritten.

  Our ignore entry is keyed to a commit, so a scan of the working tree is not covered by it.
- Would our macOS and Windows desktop CI pass today? Neither fork ran it.
- Does Moss need its handle destroyed after every stop (`MossSpeechEngine.kt:24`), or only after an aborted native call? A stop currently costs a full reload plus hash check on the next article.
- Is Cohere 2 Nano fast enough on a phone? Is its auto-detect reliable? Neither has been measured.

## Appendix: commits referenced

- **Ice0828 `personal`:**
  - 292846e: Cohere V2, keyless providers, fork CI
  - fff9ec5: natives rebuilt
  - 346f538: one APK per single-ABI delivery
  - ca0f624: separate publish permission
  - 49d2e57: Cohere UI paths
  - f6015dc: ArticleReader cancel
  - 7cb85b2: cloud auto-detect
- **Fork A:**
  - 8ab4c0b, 53063a6: foss network permissions
  - 55936f6, ced7e44: gofile mirror added, then removed
  - 61fe559, 4270f1f: mixed-commit release
  - f358a58: Latin tokenizer
  - 722e80e to 7bfe1e7: language workspace (Dec 12)
- **Upstream CI:** last runs 2026-10-22 on `codex/hearth-desktop-kmp`.
