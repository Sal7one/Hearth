package com.sal7one.hearth.core.live

import com.sal7one.hearth.core.CaptionSegment
import com.sal7one.hearth.core.HearthPipeline

/** Session events start at one. Reception time belongs to the renderer's monotonic clock. */
data class LiveEvent(val session: String, val event: Long, val update: LiveUpdate)

sealed interface LiveUpdate {
    data class Ready(
        val route: String, val source: String, val target: String? = null,
        val partials: Boolean = false, val diarization: Boolean = false,
        val textTranslation: Boolean = false, val voice: Boolean = false,
    ) : LiveUpdate

    /** segment.id is the turn. Keep speaker numbers separate from the original words. */
    data class Caption(val segment: CaptionSegment, val revision: Long, val settled: Boolean) : LiveUpdate
    data class Voice(val turn: String, val revision: Long, val playing: Boolean) : LiveUpdate
    data class Label(
        val selection: LiveSelection, val kind: String, val original: String, val translation: String,
    ) : LiveUpdate
    data class Error(
        val operation: String, val code: String, val reason: String, val recoverable: Boolean,
        val turn: String? = null,
    ) : LiveUpdate
    data class Closed(val reason: String, val acceptedThrough: Int? = null) : LiveUpdate
}

data class LiveSelection(val request: String, val revision: Long)

data class LiveTurn(
    val caption: LiveUpdate.Caption,
    val partialAtMs: Long?,
    val finalAtMs: Long?,
    val translatedAtMs: Long?,
)

/** Effects are separate so restoring a state or replaying an event cannot speak again. */
data class LiveReduction(
    val state: LivePresentation,
    val readAloud: LiveUpdate.Caption? = null,
    val replayAfter: Long? = null,
)

/** Ephemeral state for one admitted session. Revisions keep the original turn order. */
data class LivePresentation(
    val session: String,
    val watermark: Long = 0,
    val ready: LiveUpdate.Ready? = null,
    val turns: Map<String, LiveTurn> = emptyMap(),
    val selection: LiveSelection? = null,
    val label: LiveUpdate.Label? = null,
    val playing: LiveUpdate.Voice? = null,
    val lastError: LiveUpdate.Error? = null,
    val closedReason: String? = null,
    val acceptedThrough: Int? = null,
    private val textLength: Int = 0,
) {
    val stopped: Boolean get() = closedReason != null || lastError?.recoverable == false

    fun select(item: LiveSelection?): LivePresentation =
        if (stopped || item == selection) this else copy(selection = item, label = null)

    /** Invalidate in-flight output immediately, including while waiting for a missing event. */
    fun abort(): LivePresentation = if (closedReason == null) stopOutput().copy(closedReason = "aborted") else this

    fun reduce(event: LiveEvent, atMs: Long, readAloud: Boolean = false): LiveReduction {
        if (closedReason != null || event.session != session || event.event <= watermark) return LiveReduction(this)
        // A fatal error stops output now. The following close carries the actual tail status.
        if (stopped && event.update !is LiveUpdate.Closed) return LiveReduction(this)
        if (event.event != watermark + 1) return LiveReduction(this, replayAfter = watermark)
        val next = copy(watermark = event.event)
        val state = when (val update = event.update) {
            is LiveUpdate.Ready -> if (ready == null) next.copy(ready = update) else next
            is LiveUpdate.Caption -> return next.caption(update, atMs, readAloud)
            is LiveUpdate.Label -> if (ready != null && update.selection == selection) next.copy(label = update) else next
            is LiveUpdate.Voice -> {
                val line = turns[update.turn]?.caption
                when {
                    ready?.voice != true || line?.settled != true || update.revision != line.revision -> next
                    update.playing -> next.copy(playing = update)
                    playing?.turn == update.turn -> next.copy(playing = null)
                    else -> next
                }
            }
            is LiveUpdate.Error -> {
                val failed = next.copy(lastError = update)
                when {
                    !update.recoverable -> failed.stopOutput()
                    update.operation == "voice" && (update.turn == null || playing?.turn == update.turn) ->
                        failed.copy(playing = null)
                    else -> failed
                }
            }
            is LiveUpdate.Closed -> next.stopOutput().copy(closedReason = update.reason, acceptedThrough = update.acceptedThrough)
        }
        return LiveReduction(state)
    }

    private fun caption(update: LiveUpdate.Caption, atMs: Long, readAloud: Boolean): LiveReduction {
        val route = ready ?: return LiveReduction(this)
        val segment = update.segment
        val previous = turns[segment.id]
        val old = previous?.caption?.segment
        if (segment.id.isBlank() || segment.id.length > 256 || update.revision <= (previous?.caption?.revision ?: 0L) ||
            (!segment.final && (!route.partials || update.settled)) ||
            (segment.speaker != null && (!route.diarization || segment.speaker !in 1..8)) ||
            (old?.final == true && (!segment.final || old.original != segment.original)) ||
            (previous?.caption?.settled == true && !update.settled)
        ) return LiveReduction(this)

        val length = textLength - (old?.original?.length ?: 0) - (old?.translation?.length ?: 0) +
            segment.original.length + (segment.translation?.length ?: 0)
        if (length > HearthPipeline.MAX_SESSION_TEXT || (previous == null && turns.size >= HearthPipeline.MAX_SEGMENTS)) {
            val error = LiveUpdate.Error("caption", "output_too_large", "Session caption limit reached", false)
            return LiveReduction(stopOutput().copy(lastError = error, closedReason = error.code))
        }

        val line = LiveTurn(
            caption = update,
            partialAtMs = if (!segment.final) atMs else previous?.partialAtMs,
            finalAtMs = if (segment.final) previous?.finalAtMs ?: atMs else null,
            translatedAtMs = when (segment.translation) {
                null -> null
                old?.translation -> previous?.translatedAtMs
                else -> atMs
            },
        )
        val next = copy(
            turns = turns + (segment.id to line),
            textLength = length,
            playing = playing?.takeUnless { it.turn == segment.id },
        )
        val speak = readAloud && route.voice && update.settled && previous?.caption?.settled != true
        return LiveReduction(next, readAloud = update.takeIf { speak })
    }

    private fun stopOutput() = copy(
        ready = null, playing = null, selection = null, label = null,
        turns = turns.filterValues { it.caption.segment.final },
    )
}
