# Live sessions for Quest 3

[Windows handover](../../HANDOVER-WINDOWS-2026-12-21.md) · [Code review](network-audit.md) · [Meta brief](meta.md)

**Design proposal.** No live bridge endpoint ships in 0.30.6. Keep service v1
and its recording, text, WAV, cancel and forget behavior compatible. Make live
audio a separate capability. Do not send a series of tiny file jobs.

## First implementation

| Boundary | What to add | Keep out |
| --- | --- | --- |
| `hearth-core` commonMain | Route capabilities, immutable session configuration, frame sequence, typed events and a pure reducer over the [example trace](session.jsonl). Carry the new optional `CaptionSegment.speaker` field through each revision. | Android contexts, XR poses, provider credentials, sockets |
| Windows worker and `desktop-service` | Authenticated loopback live operation, explicit admission, bounded PCM input, STT events, interruptible text work and an independent output queue. | Arbitrary model paths, caller-supplied URLs and account spending |
| Paired LAN bridge | One authorized duplex stream per admitted session, device scope, route authorization, bounds, idle expiry and cancellation on loss. | Port forwarding, transparent proxying, host credentials on the headset |
| Quest network module | Connect, negotiate, stream, apply events, manage audio focus, cancel and expose a state flow. Use the network-enabled distribution only. | Rendering, scene meshes, identity inference |
| Quest experience | Subscribe to state, supply user actions and own placement, vocabulary and custom menus. | Engine selection by filename or model download during capture |

Reuse [PipelineInput.AudioStream](../../../hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/PipelineContract.kt#L46-L75)
and the [integration stream](../../../desktop-integration/src/main/kotlin/com/sal7one/hearth/integration/DesktopIntegrationServer.kt#L505-L534)
as implementation references. Keep the headset independent of the phone's
native libraries. The first bridge implementation can use binary WebSocket
frames over paired TLS and a separate versioned loopback operation. Give the
worker a live input channel. A socket at the bridge alone cannot turn a file
worker into a live recognizer.

```mermaid
sequenceDiagram
    participant Q as Quest client
    participant B as Paired bridge
    participant W as Windows worker via host
    participant T as Text translator
    participant V as Optional voice
    Q->>B: Request permitted routes
    B->>W: Resolve ready setup and limits
    W-->>B: Available route capabilities
    B-->>Q: Permitted capabilities
    Q->>B: Open selected route
    B->>W: Admit one session and prepare models
    W-->>B: Ready or explicit refusal
    B-->>Q: Ready with audio credit
    loop While recording
        Q->>B: PCM with session and sequence
        B->>W: Ordered accepted frames
        W-->>B: Accepted through sequence
        B-->>Q: Credit and watermark
        opt Recognizer supports interim text
            W-->>B: Replaceable partial
            B-->>Q: Update one line
        end
        W-->>B: Final with stable turn ID
        B-->>Q: Render source immediately
        W->>T: Translate finalized words
        T-->>W: Translation for same turn
        W-->>B: Revised line
        B-->>Q: Replace translation in place
        opt Read aloud selected
            W-)V: Enqueue settled turn once
            V--)W: Bounded audio chunks
            W--)B: Forward current audio
            B--)Q: Play if still current
        end
    end
    Q->>B: Finish through last sequence
    B->>W: Close input and drain accepted work
    W-->>B: Terminal watermark
    B-->>Q: Complete or explicit incomplete tail
```

All network replies travel through the paired connection. The host owns
the worker. A cloud route, if selected separately, has its own consent,
account and limits. The bridge's local route never borrows it.

## Route and transport rules

1. **Discover.** Describe a route with a stable ID, revision, operation,
   language pairs, allowed voices, audio formats and limits. Return
   independent flags for audio input streaming, interim text, timed words,
   diarization, direct audio translation, text translation, chunked audio
   output, printed OCR and object suggestions. Omitted means unavailable.
   Distinguish installed, reachable, admitted and ready. Revalidate on open.
2. **Admit.** Freeze the chosen route revision and account scope. Return
   `busy`, `route_changed`, `language_unsupported` or `warming` before
   recording. Reserve the existing single worker for live speech. In that
   mode reject conflicting v1 jobs explicitly. Offer label and voice
   concurrency only with independent, bounded capacity. A busy label
   request leaves the microphone session untouched.
3. **Stream.** Use mono signed little-endian PCM16 at 16 kHz initially.
   A 50 ms chunk has 800 samples and 1,600 bytes. Raw audio costs 32,000
   bytes per second before framing. Start with four outstanding chunks
   across the transport, including queued socket writes. Each carries
   session, increasing sequence and first sample index. Reject malformed,
   oversize and wrong-session frames before allocation. Acknowledge only
   after bounded worker admission. Duplicate input gets the previous
   acknowledgement without another recognition pass.
4. **Limit delay.** Return credit as work drains. If capture outruns
   credit, display a gap, reset the affected utterance and resume at a
   declared sample boundary or end the session. Never hide dropped speech.
   Reject failed socket writes. Expire blocked writes, silent peers and
   slow readers. Negotiate maximum duration and signal renewal before the
   cap. Prefer a new session at a quiet boundary over clipping a word.
5. **Stop deliberately.** `finish(lastSeq)` stops capture, closes input
   and awaits the accepted tail to a deadline. Distinguish success from
   `tail_incomplete`. `abort`, revoked access, headset removal or session
   expiry immediately stop capture, invalidate output, flush playback and
   cancel remote work. Join native owners before releasing their lease.
   Close stale sessions on the server even when a client disappears.
6. **Recover.** A short event replay may resume by watermark under the
   same authorized session. If history expired, request a current snapshot
   with a watermark and discard older deltas. Never retransmit captured
   audio or spend money after reconnection by default. After abort or
   route change, require a fresh session and ignore all old events.

## What the Meta agent can build against

[session.jsonl](session.jsonl) is synthetic. Each line is a timed input to
the presentation layer. `atMs` is replay time, not performance evidence.
`event` is the server event sequence within `session`. The duplicate at
1,320 ms and late event at 4,950 ms are deliberate. The latter simulates
a callback already in flight at cancellation. The renderer should show
two caption lines in total and one vocabulary suggestion.

- `ready` carries capability flags for this example. Show the speaking
  indicator only when capture actually starts. Support final-only models
  with no placeholder text masquerading as recognition.
- `caption` replaces the complete visible state of one `turn` when its
  `revision` increases. Once `final` is true, keep its original words
  immutable. A later translation updates that same line. `settled` makes
  a turn eligible for optional read-aloud exactly once. Exclude display
  labels from the text sent to translators and voices. Reject stale events
  and post-terminal callbacks. Preserve accepted finals on a later error.
- `speaker` is nullable and session-local. When absent, show no speaker
  badge. A future numbered-speaker route can provide 1 through 8. Use
  separate timing and age for partial, final and translated text.
- `label` is a suggestion keyed to a separate `request` and selection
  revision. Only the matching, still-selected item can receive it.
  Confirmation and anchor creation happen on the headset. No anchor or
  room ID travels over the link.
- `voice` marks optional playout for a settled turn. The trace simulates
  status only. Real response audio needs a negotiated codec, sample rate,
  channels, chunk sequence, byte limit and end marker. Skip expired voice
  work explicitly. Never replay it while restoring a snapshot.
- `error` carries an operation, stable code, sanitized reason and whether
  the session can continue. A voice error cannot erase captions. `closed`
  is terminal. Do not retain recordings or text by default.

## What to measure

Use one PC setup and the same short synthetic English and Arabic examples
for cold start and warm sessions. Report the sample count, median and p95
for each direction, engine, language and route. Separate final-only runs.
Use the headset's monotonic clock for end-to-end measurements, anchored
to capture sample indices. Measure each host's spans locally. Never
subtract unrelated Quest and Windows clock readings.

| Exercise | Evidence for the first Windows report |
| --- | --- |
| Speech | Request to ready, speech start to first useful partial if supported, last voiced sample to rendered final, real-time factor and missing tails |
| Translation | Rendered source final to visible translation, time waiting vs time in model, backlogged turns, revisions, omissions, names, numbers and negations checked by a speaker |
| Voice | Settled translation to first audible sample, separate queue and synthesis times, underruns, stopped audio and duplicate reads |
| Congestion | Artificially slow voice, simultaneous label, lost acknowledgement, network loss, backgrounding and worker failure. Account for every accepted final or signal an explicit gap. |
| Privacy | Switch route mid-queue, deny mic or camera, revoke pairing, exercise FOSS. No stale sends, redirects, provider fallback, or requests from FOSS. |
| Headset | Compare passthrough alone, captions, captions plus voice and one-shot labels at fixed brightness and refresh rate over equal 20-minute runs. Record frame misses, CPU/GPU time, thermal state, battery change, bytes and route. |

Proposed first LAN targets for warm sessions are a first useful partial
within 500 ms for partial-capable engines, final within 1 s of speech end
and translation within another 400 ms at p95. Treat these as goals. Report
the actual result and slowest stage, including silence detection. No Quest
speed, battery or quality gains have been measured.
