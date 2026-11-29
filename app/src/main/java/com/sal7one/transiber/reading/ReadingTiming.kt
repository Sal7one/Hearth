package com.sal7one.transiber.reading

/** Timings are owned by the overlay's main dispatcher. Samples contain no captured content. */
internal class ReadingTiming {
    enum class Mode { TAP, PAGE, LIVE }
    enum class Outcome { COMPLETE, NO_DRAW, NO_TEXT, FAILED, SUPERSEDED }

    data class Sample(
        val mode: Mode,
        val outcome: Outcome,
        val captureMs: Long?,
        val ocrMs: Long?,
        val translationMs: Long?,
        val firstDrawMs: Long?,
    )

    data class Distribution(val count: Int, val p50: Long, val p95: Long)

    private class Attempt(val mode: Mode, val startedAt: Long) {
        var captureMs: Long? = null
        var ocrMs: Long? = null
        var translationMs: Long? = null
        var firstDrawMs: Long? = null
        var expectingDraw = false
    }

    private data class PendingDraw(val attempt: Attempt, val outcome: Outcome)

    private val recent = ArrayDeque<Sample>()
    private var active: Attempt? = null
    private var pendingDraw: PendingDraw? = null

    fun begin(mode: Mode, startedAt: Long) {
        active?.let { record(it, Outcome.SUPERSEDED) }
        active = Attempt(mode, startedAt)
    }

    fun captured(now: Long) {
        active?.let { it.captureMs = (now - it.startedAt).coerceAtLeast(0) }
    }

    fun worker(ocrMs: Long?, translationMs: Long?) {
        active?.let {
            if (ocrMs != null) it.ocrMs = ocrMs
            if (translationMs != null) it.translationMs = translationMs
        }
    }

    fun expectDraw() {
        val attempt = active ?: return
        if (attempt.expectingDraw) return
        clearPendingDraw(attempt.mode == Mode.LIVE)
        attempt.expectingDraw = true
    }

    fun drawn(live: Boolean, now: Long) {
        val pending = pendingDraw?.takeIf { (it.attempt.mode == Mode.LIVE) == live }
        val attempt = pending?.attempt ?: active?.takeIf { (it.mode == Mode.LIVE) == live } ?: return
        if (!attempt.expectingDraw || attempt.firstDrawMs != null) return
        attempt.firstDrawMs = (now - attempt.startedAt).coerceAtLeast(0)
        if (pending != null) {
            pendingDraw = null
            record(attempt, pending.outcome)
        }
    }

    fun finish(outcome: Outcome) {
        val attempt = active ?: return
        active = null
        if (attempt.expectingDraw && attempt.firstDrawMs == null) {
            pendingDraw?.let { clearPendingDraw(it.attempt.mode == Mode.LIVE) }
            pendingDraw = PendingDraw(attempt, outcome)
            return
        }
        record(attempt, if (outcome == Outcome.COMPLETE && attempt.firstDrawMs == null) Outcome.NO_DRAW else outcome)
    }

    fun invalidateDraw(live: Boolean) {
        clearPendingDraw(live)
        active?.takeIf { (it.mode == Mode.LIVE) == live }?.expectingDraw = false
    }

    private fun clearPendingDraw(live: Boolean) {
        val pending = pendingDraw?.takeIf { (it.attempt.mode == Mode.LIVE) == live } ?: return
        pendingDraw = null
        record(pending.attempt, if (pending.outcome == Outcome.COMPLETE) Outcome.NO_DRAW else pending.outcome)
    }

    fun discard(liveOnly: Boolean = false) {
        clearPendingDraw(live = true)
        if (!liveOnly) clearPendingDraw(live = false)
        active?.takeUnless { liveOnly && it.mode != Mode.LIVE }?.let {
            active = null
            record(it, Outcome.SUPERSEDED)
        }
    }

    private fun record(attempt: Attempt, outcome: Outcome) {
        recent.addLast(Sample(attempt.mode, outcome, attempt.captureMs, attempt.ocrMs, attempt.translationMs, attempt.firstDrawMs))
        if (recent.size > 60) recent.removeFirst()
    }

    fun samples(): List<Sample> = recent.toList()

    fun reset() { active = null; pendingDraw = null; recent.clear() }

    companion object {
        fun distribution(values: List<Long>): Distribution? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val count = sorted.size
            val middle = sorted[(count - 1) / 2] + (sorted[count / 2] - sorted[(count - 1) / 2]) / 2
            return Distribution(count, middle, sorted[(count * 95 + 99) / 100 - 1])
        }
    }
}
