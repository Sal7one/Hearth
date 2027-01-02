package com.sal7one.common_jni.speech

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

sealed interface SpeechProcessorState {
    data object Running : SpeechProcessorState
    data object Finished : SpeechProcessorState
    data object Closed : SpeechProcessorState
    data class Failed(val error: Throwable) : SpeechProcessorState
}

/**
 * Capture-independent bounded worker. tryAccept copies accepted audio exactly once;
 * false means the stream failed and the capture owner must stop submitting audio.
 * Never silently drops audio or accumulates minutes of lag. Drain final events regularly.
 *
 * Utterance backends that decode off the capture lane (TranscribePsy and the
 * transcribe.cpp utterance families) keep running when the capture queue is full:
 * the oldest pending frames are discarded and reported, and the decode worker
 * advances the session clock past them so the newest audio keeps being transcribed.
 * A fully asynchronous backend also reports its own decode backlog, drops and
 * real-time factor, which are merged into [snapshot].
 */
class LiveSpeechProcessor(
    private val session: SpeechSession,
    /** Queue holds at most this many samples, independent of recorder read size. */
    private val maxQueuedSamples: Int = 16000,
) {
    // At 16 kHz the ceiling covers a 15 s utterance window plus 1 s of headroom.
    init { require(maxQueuedSamples in 320..256_000) }
    private val asynchronousDecode = session.profile.backend in ASYNCHRONOUS_BACKENDS
    private data class Frame(val samples: ShortArray, val offset: Long, val generation: Long, val reset: CompletableDeferred<Unit>? = null)
    private val lock = Any()
    private val queue = Channel<Frame>(Channel.UNLIMITED) // samples bounded under lock, including in-flight work
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutableState = MutableStateFlow<SpeechProcessorState>(SpeechProcessorState.Running)
    val state: StateFlow<SpeechProcessorState> = mutableState
    private val changes = MutableStateFlow(0L)
    private var queued = 0
    private var submitted = 0L
    // Nemotron processes 720 ms advances plus lookahead. Batch its 50 ms recorder
    // reads into 200 ms feeds to amortize native frontend work. All accepted
    // samples count against the same cap, including a partly filled block.
    private val speakerBlockSize = if (session.profile == SpeechProfile.COHERE_NEMOTRON_SPEAKERS &&
        maxQueuedSamples >= 3200) 3200 else 0
    private var speakerBlock: ShortArray? = null
    private var buffered = 0
    private var finishing = false
    private var generation = 0L
    private var resetting = false
    private var partial: SpeechTranscript? = null
    private var parakeetDraftsEnabled = true
    private var draftGeneration = 0L
    private val finals = ArrayDeque<SpeechTranscript>()
    private var inferenceNanos = 0L
    private var processedSamples = 0L
    private data class RtfWindowEntry(val samples: Long, val nanos: Long)
    private val rtfWindow = ArrayDeque<RtfWindowEntry>()
    private var rtfWindowSamples = 0L
    private var rtfWindowNanos = 0L
    /** Samples dropped from the capture queue; the decode side reports its own total. */
    private var droppedSamples = 0L
    /** Last decode-side statistics, when the backend decodes on its own worker. */
    private var nativeBacklog: SpeechBacklog? = null
    private var lastDecodeError: String? = null
    // Enter try/finally before construction returns. Otherwise Stop/failure can
    // cancel a not-yet-started coroutine and leak its already-loaded native session.
    private val worker = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            // Absolute audio position the session has ingested (accepted + skipped).
            // Frame offsets are absolute, so a gap only means the capture queue
            // discarded that stretch while this lane was busy.
            var ingested = 0L
            for (frame in queue) {
                if (frame.reset != null) {
                    try {
                        session.reset()
                        ingested = 0
                        synchronized(lock) { resetting = false; signal() }
                        frame.reset.complete(Unit)
                    } catch (e: Throwable) { frame.reset.completeExceptionally(e); throw e }
                    continue
                }
                val draftToken = synchronized(lock) {
                    if (frame.generation != generation) return@synchronized null
                    // Never delay queued audio to speculate. A live read can sit behind one
                    // capture interval, but shutdown and catch-up always prioritize finals.
                    if (parakeetDraftsEnabled && !finishing &&
                        queued - frame.samples.size <= minOf(1_600, maxQueuedSamples / 8)) draftGeneration else -1L
                } ?: continue
                if (frame.offset != ingested) {
                    check(frame.offset > ingested) { "Speech capture timeline moved backwards" }
                    session.skip(frame.offset - ingested)
                    ingested = frame.offset
                }
                val update = session.accept(frame.samples, frame.offset, allowDraft = draftToken >= 0)
                ingested += frame.samples.size
                synchronized(lock) {
                    if (frame.generation == generation) {
                        queued -= frame.samples.size
                        publish(update, draftToken == draftGeneration)
                    }
                }
            }
            synchronized(lock) { check(finishing) { "Speech queue closed without finish" } }
            val final = session.finish()
            synchronized(lock) {
                if (mutableState.value == SpeechProcessorState.Running) { publish(final); mutableState.value = SpeechProcessorState.Finished; signal() }
            }
        } catch (e: CancellationException) {
            synchronized(lock) {
                if (mutableState.value == SpeechProcessorState.Running) { mutableState.value = SpeechProcessorState.Closed; signal() }
            }
        } catch (e: Throwable) { fail(e) }
        finally { session.close(); queue.cancel(); synchronized(lock) { queued = 0 }; scope.cancel() }
    }

    fun tryAccept(samples: ShortArray): Boolean = tryAccept(samples, samples.size)

    fun tryAccept(samples: ShortArray, sampleCount: Int): Boolean = synchronized(lock) {
        if (mutableState.value != SpeechProcessorState.Running || finishing || resetting) return false
        if (sampleCount !in 1..16000 || sampleCount > samples.size) {
            fail(IllegalArgumentException("Speech capture frame must contain 1..16000 samples")); return false
        }
        if (sampleCount > maxQueuedSamples - queued) {
            // A synchronous backend can only fall behind; that remains a visible
            // failure. Asynchronous utterance backends degrade: the newest audio wins.
            if (!asynchronousDecode) {
                fail(IllegalStateException(
                    "Speech inference cannot keep up. $queued samples are pending, and the next $sampleCount samples " +
                        "would exceed the $maxQueuedSamples-sample limit."
                ))
                return false
            }
            dropOldestLocked(sampleCount)
        }
        queued += sampleCount
        if (speakerBlockSize == 0) {
            check(queue.trySend(Frame(samples.copyOf(sampleCount), submitted, generation)).isSuccess)
            submitted += sampleCount
        } else {
            var start = 0
            while (start < sampleCount) {
                val block = speakerBlock ?: ShortArray(speakerBlockSize).also { speakerBlock = it }
                val count = minOf(sampleCount - start, speakerBlockSize - buffered)
                samples.copyInto(block, buffered, start, start + count)
                buffered += count
                submitted += count
                start += count
                if (buffered == speakerBlockSize) submitSpeakerBlock()
            }
        }
        true
    }

    private fun submitSpeakerBlock() {
        val block = speakerBlock ?: return
        val audio = if (buffered == block.size) block else block.copyOf(buffered)
        check(queue.trySend(Frame(audio, submitted - buffered, generation)).isSuccess)
        speakerBlock = null
        buffered = 0
    }

    /**
     * The capture queue never holds a reset marker here: tryAccept is refused
     * while resetting, and reset sends its marker under the same lock.
     */
    private fun dropOldestLocked(incoming: Int) {
        var overflow = queued + incoming - maxQueuedSamples
        while (overflow > 0) {
            val dropped = queue.tryReceive().getOrNull() ?: break
            check(dropped.reset == null) { "Speech capture queue held a reset marker" }
            val size = dropped.samples.size
            queued -= size
            overflow -= size
            droppedSamples += size
        }
        // Speaker-block batching can have part of a frame waiting outside the
        // queue; discard the oldest samples of that block too so the cap holds.
        val pending = speakerBlock
        if (overflow > 0 && pending != null && buffered > 0) {
            val drop = minOf(buffered, overflow)
            pending.copyInto(pending, 0, drop, buffered)
            buffered -= drop
            queued -= drop
            droppedSamples += drop.toLong()
        }
        signal()
    }

    /** Discard the old timeline without unloading weights; reset is ordered after in-flight inference. */
    suspend fun reset() {
        val done = CompletableDeferred<Unit>()
        synchronized(lock) {
            check(mutableState.value == SpeechProcessorState.Running && !finishing && !resetting) { "Speech session cannot reset in its current state" }
            resetting = true
            ++generation
            while (queue.tryReceive().isSuccess) { }
            speakerBlock = null
            buffered = 0
            queued = 0; submitted = 0; processedSamples = 0; inferenceNanos = 0
            rtfWindow.clear(); rtfWindowSamples = 0L; rtfWindowNanos = 0L
            nativeBacklog = null
            partial = null; finals.clear()
            signal()
            check(queue.trySend(Frame(shortArrayOf(), 0, generation, done)).isSuccess)
        }
        val completion = worker.invokeOnCompletion { cause ->
            done.completeExceptionally(cause ?: IllegalStateException("Speech worker ended during reset"))
        }
        try { done.await() } finally { completion.dispose() }
    }

    /** Change the live overlay's preview choice without losing the current utterance. */
    fun setParakeetDraftsEnabled(enabled: Boolean) = synchronized(lock) {
        if (session.profile.backend != SpeechBackend.PARAKEET || enabled == parakeetDraftsEnabled)
            return@synchronized
        parakeetDraftsEnabled = enabled
        ++draftGeneration // invalidate an inference that was already under way
        if (!enabled && partial != null) {
            partial = null
            signal()
        }
    }

    /** Finish queued audio and flush the tail. Does not accept more input. */
    fun finish() = synchronized(lock) {
        if (mutableState.value == SpeechProcessorState.Running && !finishing) {
            submitSpeakerBlock()
            finishing = true
            queue.close()
        }
    }

    /** Removes only delivered finals. Current partial is a replaceable snapshot. */
    fun snapshot(): SpeechProcessorSnapshot = synchronized(lock) {
        val rolling = if (rtfWindowSamples == 0L) null else rtfWindowNanos / 1e9 / (rtfWindowSamples / 16000.0)
        val backlog = nativeBacklog
        val pending = (queued.toLong() + (backlog?.pendingSamples ?: 0)).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        SpeechProcessorSnapshot(
            finals = finals.toList(), partial = partial, submittedSamples = submitted, processedSamples = processedSamples,
            pendingSamples = pending, inferenceNanos = inferenceNanos, state = mutableState.value, revision = changes.value,
            rollingRealTimeFactor = rolling,
            droppedSamples = droppedSamples + (backlog?.droppedSamples ?: 0),
            decodeFailures = backlog?.decodeFailures ?: 0,
            lastDecodeError = lastDecodeError ?: backlog?.lastError,
            decodedSamples = backlog?.decodedSamples ?: 0,
            decodeInferenceNanos = backlog?.inferenceNanos ?: 0,
            asyncBacklog = backlog != null,
        ).also { finals.clear() }
    }

    /** Conflated notification, lossless final queue: no polling delay between inference and its consumer. */
    suspend fun awaitChange(afterRevision: Long) {
        changes.first { it != afterRevision }
    }

    /** Abort, discard queued audio, suppress late native results, and wait for safe cleanup. */
    suspend fun close() {
        synchronized(lock) {
            mutableState.value = SpeechProcessorState.Closed; partial = null; finals.clear()
            signal()
            queue.cancel(); worker.cancel()
        }
        withContext(NonCancellable) { worker.join() }
    }

    private fun publish(update: SpeechUpdate, currentDraft: Boolean = true) {
        if (mutableState.value != SpeechProcessorState.Running) return
        val deltaSamples = (update.acceptedSamples - processedSamples).coerceAtLeast(0L)
        processedSamples = update.acceptedSamples
        val backlog = update.backlog
        if (backlog != null) {
            // Async backends report cumulative decode cost and drops; accept() only
            // measured the enqueue, so never add its wall time to the RTF.
            nativeBacklog = backlog
            backlog.lastError?.let { lastDecodeError = it }
        } else {
            inferenceNanos += update.inferenceNanos
            if (deltaSamples > 0L) {
                rtfWindow.addLast(RtfWindowEntry(deltaSamples, update.inferenceNanos))
                rtfWindowSamples += deltaSamples
                rtfWindowNanos += update.inferenceNanos
                while (rtfWindow.size > 1 && rtfWindowSamples - rtfWindow.first().samples >= RTF_WINDOW_SAMPLES) {
                    val dropped = rtfWindow.removeFirst()
                    rtfWindowSamples -= dropped.samples
                    rtfWindowNanos -= dropped.nanos
                }
            }
        }
        update.transcripts.forEach { text ->
            if (text.isFinal) {
                partial = null
                // A blank Parakeet endpoint retracts a speculative hypothesis.
                if (session.profile.backend == SpeechBackend.PARAKEET && text.text.isBlank()) return@forEach
                if (finals.size >= 128) throw IllegalStateException("Speech final-event queue full: consumer must drain snapshots")
                finals.addLast(text)
            } else if (session.profile.backend != SpeechBackend.PARAKEET || (currentDraft && parakeetDraftsEnabled)) {
                partial = text
            }
        }
        if (update.transcripts.isNotEmpty() || backlog != null) signal()
    }
    /** Called under lock so the notification and snapshot refer to one consistent timeline. */
    private fun signal() { changes.value += 1 }
    private fun fail(error: Throwable) = synchronized(lock) {
        if (mutableState.value == SpeechProcessorState.Running) {
            mutableState.value = SpeechProcessorState.Failed(error); partial = null
            signal()
            queue.cancel(); scope.cancel()
        }
    }
    private companion object {
        // 3 seconds of 16 kHz audio: reacts promptly to sustained CPU load and recovery.
        const val RTF_WINDOW_SAMPLES = 48_000L
        /**
         * Backends whose utterance decode runs on a dedicated worker (the
         * TranscribePsy plugin and the transcribe.cpp utterance families).
         * Voxtral keeps its synchronous streaming lane.
         */
        val ASYNCHRONOUS_BACKENDS = setOf(
            SpeechBackend.TRANSCRIBEPSY, SpeechBackend.COHERE, SpeechBackend.COHERE_V2, SpeechBackend.FUNASR_MLT,
        )
    }
}

data class SpeechProcessorSnapshot(
    val finals: List<SpeechTranscript>, val partial: SpeechTranscript?,
    val submittedSamples: Long, val processedSamples: Long, val pendingSamples: Int,
    val inferenceNanos: Long, val state: SpeechProcessorState,
    val revision: Long = 0L,
    val rollingRealTimeFactor: Double? = null,
    /** Capture-queue drops plus the layout's own backlog drops. */
    val droppedSamples: Long = 0L,
    /** Decodes that failed but did not stop the stream (async backends). */
    val decodeFailures: Long = 0L,
    val lastDecodeError: String? = null,
    /** Audio attempted by the async decode worker; zero for synchronous backends. */
    val decodedSamples: Long = 0L,
    val decodeInferenceNanos: Long = 0L,
    /** True when the backend decodes off-thread and reported its own backlog. */
    val asyncBacklog: Boolean = false,
) {
    /** >1 means inference costs more time than the audio duration; queue growth then becomes likely. */
    val realTimeFactor: Double? get() = when {
        asyncBacklog -> if (decodedSamples > 0 && decodeInferenceNanos > 0)
            decodeInferenceNanos / 1e9 / (decodedSamples / 16000.0) else null
        else -> rollingRealTimeFactor
            ?: if (processedSamples == 0L) null else inferenceNanos / 1e9 / (processedSamples / 16000.0)
    }
}
