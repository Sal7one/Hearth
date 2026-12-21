package com.sal7one.hearth.quest

import kotlin.math.abs
import kotlin.math.hypot

/** No face templates. A single scalar describes dark pixels in the expected mouth region. */
internal data class Mouth(val ray: Point2, val openness: Float)
internal data class SeatRay(val index: Int, val eyes: Point2)

internal fun mouthContrast(luma: IntArray, x: Float, y: Float, separation: Float): Float? {
    if (separation !in 17f..150f || x !in separation..639f - separation ||
        y < 0f || y + separation * 1.4f > 479f) return null
    fun level(u: Float, v: Float) = luma[(y + separation * v).toInt() * 640 + (x + separation * u).toInt()] and 255
    var sum = 0
    for (j in 5..10) for (i in 5..7) sum += level(i / 10f, j / 10f) + level(-i / 10f, j / 10f)
    val cheek = sum / 36f
    if (cheek < 32f) return null
    var shadow = 0f
    for (j in 14..24) for (i in -6..6) {
        shadow += (1 - level(i / 20f, j / 20f) / cheek).coerceIn(0f, 1f)
    }
    return shadow / 143f
}

/** One vote window per recognizer speech interval. Reject ties, seat crossings and stale observations. */
internal class SpeechEvidence {
    private val last = mutableMapOf<Int, Pair<Long, Mouth>>()
    private val votes = mutableMapOf<Int, Int>()
    private var active = false
    private var uncertain = false

    fun begin() {
        last.clear()
        votes.clear()
        uncertain = false
        active = true
    }

    fun observe(time: Long, mouths: List<Mouth>, seats: List<SeatRay>) {
        if (!active) return
        val seen = mutableSetOf<Int>()
        for (mouth in mouths) {
            val distances = seats.map { it.index to hypot(it.eyes.x - mouth.ray.x, it.eyes.y - mouth.ray.y) }
                .sortedBy { it.second }
            val near = distances.firstOrNull() ?: continue
            if (near.second > .16f) continue
            if ((distances.getOrNull(1)?.second ?: 1f) - near.second < .065f || !seen.add(near.first)) {
                uncertain = true
                continue
            }
            val before = last.put(near.first, time to mouth) ?: continue
            val previous = before.second
            if (time - before.first !in 70..330 ||
                hypot(mouth.ray.x - previous.ray.x, mouth.ray.y - previous.ray.y) > .045f) continue
            if (abs(previous.openness - mouth.openness) >= .055f) {
                votes[near.first] = (votes[near.first] ?: 0) + 1
            }
        }
        last.keys.retainAll(seen)
    }

    fun finish(now: Long): Int? {
        if (!active) return null
        active = false
        val winners = votes.filterValues { it >= 2 }
        val best = winners.keys.singleOrNull()
        val valid = !uncertain && best != null && now - (last[best]?.first ?: -1000) in 0..490
        last.clear()
        votes.clear()
        return best.takeIf { valid }
    }
}
