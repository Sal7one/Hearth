# Windows handover · Hearth on Quest 3

21 December 2026 · [Android 0.30.6, build 126](https://github.com/Sal7one/Hearth/releases/tag/v0.30.6) · [source reviewed](https://github.com/Sal7one/Hearth/tree/199ba5e182c7fd32a63a021a40c4458548ab0f06)

**First demo.** A person asks “Where is the cup?” The wearer sees the sentence
and its Arabic translation while looking at the room. They point at the shelf,
pin “cup / كوب”, then tap to hear it. A slow voice or label request must
never hold up the next subtitle.

Start with the microphone, a fixed caption panel in Hearth's own mixed
reality session, and manual labels. This works as a design even with camera
access denied. Add single-crop reading and object suggestions separately.
The Windows PC should do the expensive recognition, translation and voice
work. Keep tracking, anchor storage and rendering on Quest.

| Who | Read first | First deliverable |
| --- | --- | --- |
| Windows networking and engines | [Six-part code review](handoff/quest-3/network-audit.md) | Prove one approved local route, then deliver a live final and its translation without a voice dependency. |
| Shared Kotlin and bridge | [Live session design](handoff/quest-3/live-protocol.md) | Agree on revisions, cancellation, bounded audio and the [synthetic event trace](handoff/quest-3/session.jsonl). |
| Meta agent | [Quest 3 interaction brief](handoff/quest-3/meta.md) | Render the trace offline, build the menus and pin a corrected word to a real surface. |

## What the Mac started

The [handover commit](https://github.com/Sal7one/Hearth/commit/2c3498487c37e6b9dd00a49d9a5b35ddf91f737c) includes the [first network changes](handoff/quest-3/network-audit.md#what-changed-on-the-mac).
It separates speech credentials by server, reuses HTTP connections, bounds
live translation waits, keeps accepted captions on streaming errors and
passes anonymous speaker numbers to desktop integration clients. The
Windows agent should build on `main`, which includes this work. **Re-enter any older shared
speech key once for the intended destination.** The old unassigned key
stays on the device until explicitly removed.

## What to pull

The Mac fetched all Hearth branches and tags. At the review baseline every
branch tip was in `main` at `199ba5e`, including the PC fork study and
default-on local sentence context for English and Arabic. The two Android
QA editions built on the Mac. That release has no Quest client. The existing
Windows [1.0.8 installer](https://github.com/Sal7one/Hearth/releases/tag/desktop-v1.0.8)
predates this source. Record the executable actually running before comparing
behavior. Keep the [13 December handover](HANDOVER-PC-2026-12-13.md) as history.

From the intended Hearth clone on Windows, first check the remote, current
work and available space. Keep existing worktrees, native outputs and local
settings intact. This PowerShell example checks that `main` includes the
handover and starts a fresh branch from the latest `origin/main` in a sibling directory.

```powershell
git status --short --branch
git worktree list
git fetch --all --tags
if ($LASTEXITCODE -ne 0) { throw "Fetch failed" }
$handover = "2c3498487c37e6b9dd00a49d9a5b35ddf91f737c"
git log -1 --oneline $handover
git merge-base --is-ancestor $handover origin/main
if ($LASTEXITCODE -ne 0) { throw "Check the Hearth remote and handover ancestry" }
git worktree add --no-track -b codex/quest-live-pc ..\Hearth-Quest origin/main
if ($LASTEXITCODE -ne 0) { throw "Keep the existing branch and directory. Choose unused names." }
Set-Location ..\Hearth-Quest
git log --oneline "${handover}..HEAD"
Get-Content AGENTS.md
python scripts/desktop/doctor.py
```

Review the changes since the original handover before starting work.
The doctor without `--run` inventories the PC. A fresh worktree has no
generated native libraries. For a Windows x64 source build use the
[desktop build guide](desktop.md#build-and-run) and the doctor's paths.
Compile with JDK 17, package with JDK 21.

```powershell
python scripts/desktop/prepare-dependencies.py
python scripts/desktop/build-native.py --stage all --llama-root build/desktop-dependencies/llama.cpp --ort-root build/desktop-dependencies/onnxruntime-win-x64-1.20.1
python scripts/desktop/stage-windows-crt.py
.\scripts\desktop\build-media.ps1
.\gradlew.bat -PhearthDesktopOnly=true :desktopApp:createDistributable
```

Stop on the first failed step. Run the app image from this checkout for
the integration, separate from any installed host. Use exact-path commits.
Keep the PC bridge changes on a separate branch in its own repository.
No phone installs, release uploads, credential changes or LAN policy
changes are part of this handover.

## Where the audio goes

This is the **proposed** live path. The dashed branch represents an
independently selected connection. A failed PC route must never silently
start a paid provider or a heavy model on the headset.

```mermaid
flowchart TB
    Q["Quest 3 · mic, panels and anchors"]
    G["LocalHut · paired TLS and route permission"]
    H["Hearth on Windows · loopback only"]
    W["Worker · owner-selected local models"]
    C["Explicit cloud connection · per-stage consent"]
    Q -->|"live audio or one label request"| G
    G -->|"new scoped live session"| H
    H --> W
    W -->|"captions, translations, optional audio"| H
    H --> G
    G -->|"ordered events"| Q
    Q -.->|"optional provider route"| C
    C -.-> Q
```

**Two existing PC APIs have different jobs.** The [headless service](service-api.md)
offers owner-approved local routes, one job at a time. The
[desktop integration](../desktop-integration/README.md) already accepts
live PCM and streams events on loopback, using the desktop app's current
setup. Reuse its flow control and event handling inside a route-restricted
session. Keep both listeners local. Never forward either port, give Quest
the host's credentials or proxy arbitrary desktop settings.

## Windows work order

1. **Establish what is actually running.** Inspect the bridge's current
   policy, the host process and build, client approval and `GET /v1/capabilities`
   via the existing local client. The last PC report had speech disabled.
   The Mac has no current observation of that PC. If a route is absent,
   report the missing stage, language or approval. A health check alone
   proves no model.
2. **Prove the existing batch path.** With an approved setup use synthetic
   speech and the four existing recipes in the private bridge guide.
   Check both directions independently. Check the transcript, translated
   text and playable audio, then forget the job. Record only route type,
   byte counts, timings and error codes. Keep private details out of Hearth.
3. **Deliver subtitles before synthesis.** Start with a real Windows speech
   engine listed as ready. Preserve its final-only behavior if it cannot
   emit partials. Add one selected text translator, then optional voice on
   an independent queue. Begin with English to Arabic and the reverse if
   the matching models are present. Compare [existing caption measurements](benchmarks/2026-12-14-caption-translation.md)
   only under the same conditions.
4. **Add learning without interrupting speech.** First send a word. Then
   try one approved crop of printed text. Add object recognition only
   when a separate vision route exists. Give live speech priority and
   return busy for optional work when necessary.
5. **Measure the whole session.** Use the [acceptance checklist](handoff/quest-3/live-protocol.md#what-to-measure)
   before claiming a speed or battery improvement. Prove the Windows
   diarization backend separately before enabling numbered speakers.

## What the Mac checked

Six source reviews covered speech, translation, voice, the PC service,
Quest integration and other remote adapters. The public OpenRouter catalogs
returned the configured Android speech and voice defaults. On the handover
branch the Mac compiled the Android Play and FOSS QA Kotlin sources,
their unit-test sources, the common JNI test sources, the shared desktop core
and integration test sources, and the desktop service Kotlin code. The
four Mermaid diagrams parsed and the example trace passed a consistency
check.

No test suites, provider inference, live PC service, Windows build or Quest
hardware run were part of this sweep. No new APK was released. The next
missing observation is the PC's current list of ready routes and its first
timed utterance.
