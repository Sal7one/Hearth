package com.sal7one.hearth.quest

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

internal enum class FaceState { OFF, SEARCHING, FOLLOWING, AMBIGUOUS, UNAVAILABLE }

internal data class Point2(val x: Float, val y: Float)

/** Pinhole calibration in pre-correction sensor pixels. The selected streams are all 4:3. */
internal class FaceProjection(width: Int, height: Int, intrinsics: FloatArray) {
    private val fx = intrinsics[0]
    private val fy = intrinsics[1]
    private val cx = intrinsics[2]
    private val cy = intrinsics[3]
    private val skew = intrinsics[4]
    private val scale = min(width / 640f, height / 480f)
    private val left = (width - 640 * scale) / 2f
    private val top = (height - 480 * scale) / 2f

    init {
        require(scale > 0f && fx > 0f && fy > 0f && intrinsics.all { it.isFinite() })
        require(cx in 0f..width.toFloat() && cy in 0f..height.toFloat())
    }

    /** Convert detector coordinates to an unnormalised camera ray (x, y, +1). */
    fun ray(x: Float, y: Float): Point2 {
        val down = (top + y * scale - cy) / fy
        return Point2((left + x * scale - cx - skew * down) / fx, -down)
    }
}

/** No appearance data or speaker assignment. A second detection immediately cancels placement. */
internal class FaceTracker {
    var state = FaceState.SEARCHING
        private set
    private var previous: Point2? = null
    private var lastSeen = 0L
    private var side = 1

    fun reset(next: FaceState = FaceState.SEARCHING) {
        previous = null
        state = next
    }

    fun stale(nowMs: Long) = nowMs - lastSeen > 380

    /** Input and output are metres on a fixed reading plane, never estimated face depth. */
    fun observe(nowMs: Long, eyes: Point2?, confidence: Float, multiple: Boolean): Point2? {
        if (multiple) {
            reset(FaceState.AMBIGUOUS)
            return null
        }
        if (stale(nowMs) || state == FaceState.AMBIGUOUS) reset()
        val threshold = if (state == FaceState.FOLLOWING) 0.4f else 0.55f
        if (eyes == null || confidence !in threshold..1f ||
            eyes.x !in -1.05f..1.05f || eyes.y !in -0.45f..0.72f) {
            return null
        }
        val old = previous
        lastSeen = nowMs
        if (old == null || hypot(eyes.x - old.x, eyes.y - old.y) > 0.23f) {
            previous = eyes
            side = if (eyes.x < 0) -1 else 1
            state = FaceState.SEARCHING
            return null
        }
        state = FaceState.FOLLOWING
        // Dampen small movements. Never smooth upwards across the latest eye line.
        val filtered = Point2((old.x + eyes.x) / 2, min((old.y + eyes.y) / 2, eyes.y + .04f))
        previous = filtered
        return filtered
    }

    /** Keep the entire 56 × 17 cm panel below the eyes and clear of the control panel. */
    fun caption(eyes: Point2, controls: Point2?, controlsScale: Float): Point2? {
        val y = eyes.y - .30f
        val x = eyes.x + side * .34f
        val halfWidth = .512f * controlsScale + .32f
        val halfHeight = .296f * controlsScale + .125f
        fun available(candidate: Float) = abs(candidate) <= 1.15f && (controls == null ||
            abs(y - controls.y) >= halfHeight || abs(candidate - controls.x) >= halfWidth)
        val opposite = eyes.x - side * .34f
        val result = when {
            available(x) -> x
            available(opposite) -> opposite
            controls == null -> return null
            else -> controls.x + side * halfWidth
        }
        if (abs(result) > 1.15f || abs(result - eyes.x) > .98f) return null
        return Point2(result, y)
    }
}
