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
 */
class LiveSpeechProcessor(
    private val session: SpeechSession,
    /** Queue holds at most this many samples, independent of recorder read size. */
    private val maxQueuedSamples: Int = 16000,
) {
    /**
     * Upper bound is 30 s at the 16 kHz capture rate: comfortably above the shared
     * 16 s backlog and the largest 15 s utterance window the app offers.
     */
    init { require(maxQueuedSamples in 320..480_000) }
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
    // Enter try/finally before construction returns. Otherwise Stop/failure can
    // cancel a not-yet-started coroutine and leak its already-loaded native session.
    private val worker = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            for (frame in queue) {
                if (frame.reset != null) {
                    try {
                        session.reset()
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
                val update = session.accept(frame.samples, frame.offset, allowDraft = draftToken >= 0)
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
            fail(IllegalStateException(overloadMessage()))
            return false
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
        SpeechProcessorSnapshot(finals.toList(), partial, submitted, processedSamples, queued, inferenceNanos,
            mutableState.value, changes.value, rollingRealTimeFactor = rolling)
            .also { finals.clear() }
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
        if (update.transcripts.isNotEmpty()) signal()
    }
    /**
     * Name the cause, not just the symptom. A queue this size only overflows when one
     * offline decode costs more time than the audio it holds, so the measured real-time
     * factor is what tells the user to shorten the utterance window instead of raising
     * the queue limit.
     */
    private fun overloadMessage(): String {
        val base = "Speech inference cannot keep up: $queued samples pending; queue limit $maxQueuedSamples"
        if (processedSamples == 0L) return base
        val factor = inferenceNanos / 1e9 / (processedSamples / 16000.0)
        val rounded = (factor * 100).toLong() / 100.0
        return base + "; measured real-time factor $rounded; above 1.00 means decoding costs more time than the audio, so shorten the utterance window"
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
    }
}

data class SpeechProcessorSnapshot(
    val finals: List<SpeechTranscript>, val partial: SpeechTranscript?,
    val submittedSamples: Long, val processedSamples: Long, val pendingSamples: Int,
    val inferenceNanos: Long, val state: SpeechProcessorState,
    val revision: Long = 0L,
    val rollingRealTimeFactor: Double? = null,
) {
    /** >1 means inference costs more time than the audio duration; queue growth then becomes likely. */
    val realTimeFactor: Double? get() = rollingRealTimeFactor
        ?: if (processedSamples == 0L) null else inferenceNanos / 1e9 / (processedSamples / 16000.0)
}
