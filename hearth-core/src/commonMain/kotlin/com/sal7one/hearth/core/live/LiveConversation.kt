package com.sal7one.hearth.core.live

import com.sal7one.hearth.core.CaptionSegment
import com.sal7one.hearth.core.HearthPipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Only pass a reason suitable for displaying to the wearer, without credentials or response bodies. */
class LiveTranslationFailure(message: String) : Exception(message)

/**
 * One English listening session. Deliver recognition callbacks and [stop] on the same serial
 * dispatcher as [scope]. [translate] must suspend without blocking that dispatcher. A null result
 * means the local dictionary has no match. Only an utterance's final text reaches the translator.
 */
class LiveConversation(
    private val scope: CoroutineScope,
    target: String,
    private val clockMs: () -> Long,
    private val translate: suspend (String) -> String?,
) {
    private val mutable = MutableStateFlow(LivePresentation("live-${clockMs()}"))
    val state: StateFlow<LivePresentation> = mutable.asStateFlow()

    private var nextTurn = 1L
    private val waiting = ArrayDeque<String>()
    private var worker: Job? = null
    private val active get() = scope.isActive && !mutable.value.stopped

    init {
        emit(LiveUpdate.Ready("en-$target", "en", target, partials = true, textTranslation = true))
    }

    fun partial(text: String) = recognize(text, final = false)

    /** Call once per accepted utterance. Repeating the same words is a new turn. */
    fun finish(text: String) = recognize(text, final = true)

    fun discardPartial() {
        val key = nextTurn.toString()
        val current = mutable.value
        if (key in current.turns) mutable.value = current.without(key)
    }

    /** The next start gets a new instance. No transcript or in-flight result survives this stop. */
    fun stop() {
        val current = mutable.value
        if (current.stopped) return
        mutable.value = LivePresentation(current.session, watermark = current.watermark, closedReason = "stopped")
        waiting.clear()
        worker?.cancel()
        worker = null
    }

    private fun recognize(text: String, final: Boolean) {
        if (!active) return
        val words = text.trim()
        if (words.isEmpty() || words.length > HearthPipeline.MAX_TEXT) {
            discardPartial()
            if (words.isNotEmpty()) emit(LiveUpdate.Error("stt", "too_long", "Speech segment too long.", true))
            return
        }
        val id = nextTurn.toString()
        val current = mutable.value
        val previous = current.turns[id]?.caption
        if (!final && previous?.segment?.original == words) return
        // Four original/translation pairs fit below Hearth's session text limit even at MAX_TEXT.
        // Preserve the timing and revision of each surviving turn across arbitrarily long sessions.
        if (previous == null && current.turns.size >= 4) {
            mutable.value = current.without(current.turns.keys.first())
        }
        if (final) nextTurn++
        val segment = CaptionSegment(id, words, final = final)
        emit(LiveUpdate.Caption(segment, (previous?.revision ?: 0L) + 1, settled = false))
        if (final && active) enqueue(id)
    }

    private fun LivePresentation.without(id: String): LivePresentation {
        val remaining = turns - id
        return copy(
            turns = remaining,
            textLength = remaining.values.sumOf {
                val line = it.caption.segment
                line.original.length + (line.translation?.length ?: 0)
            },
            lastError = lastError?.takeUnless { it.turn == id },
        )
    }

    private fun emit(update: LiveUpdate) {
        val current = mutable.value
        mutable.value = current.reduce(LiveEvent(current.session, current.watermark + 1, update), clockMs()).state
    }

    private fun enqueue(id: String) {
        // Never block the microphone. Keep one active request and at most two waiting finals.
        if (worker?.isActive == true) {
            if (waiting.size == 2) {
                fail(waiting.removeFirst(), "backlog", "Translation fell behind. Skipped an earlier line.")
            }
            waiting.addLast(id)
            return
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            translateTurn(id)
            while (active && waiting.isNotEmpty()) translateTurn(waiting.removeFirst())
        }
        worker = job
        job.start()
    }

    private suspend fun translateTurn(id: String) {
        val turn = mutable.value.turns[id] ?: return
        val started = turn.finalAtMs ?: return
        // Queue time counts toward the live deadline too.
        fun remainingMs() = 4_000L - (clockMs() - started).coerceAtLeast(0L)
        val result = try {
            withTimeout(remainingMs()) { translate(turn.caption.segment.original)?.trim() }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            when (error) {
                is TimeoutCancellationException -> fail(id, "timeout", "Translation timed out.")
                is LiveTranslationFailure -> fail(id, "provider", error.message ?: "Translation failed.")
                else -> fail(id, "failed", "Translation failed. Check the translation service.")
            }
            return
        }
        currentCoroutineContext().ensureActive()
        when {
            remainingMs() <= 0 -> fail(id, "timeout", "Translation timed out.")
            result == null -> fail(id, "no_match", "No local translation for this phrase.")
            result.isEmpty() || result.length > HearthPipeline.MAX_TEXT ->
                fail(id, "invalid", "The translation service returned an invalid line.")
            else -> settle(id, result)
        }
    }

    private fun fail(id: String, code: String, reason: String) {
        if (settle(id, null)) emit(LiveUpdate.Error("translation", code, reason, true, id))
    }

    private fun settle(id: String, translation: String?): Boolean {
        if (!active) return false
        val current = mutable.value
        val line = current.turns[id]?.caption ?: return false
        if (translation != null && current.lastError != null) mutable.value = current.copy(lastError = null)
        emit(LiveUpdate.Caption(line.segment.copy(translation = translation), line.revision + 1, settled = true))
        return true
    }
}
