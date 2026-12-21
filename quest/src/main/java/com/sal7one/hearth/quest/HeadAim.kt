package com.sal7one.hearth.quest

import androidx.compose.ui.geometry.Offset
import com.meta.spatial.core.Vector3

/** Normalized Compose coordinates. The spatial panel's origin is its centre and +Y points up. */
internal fun aimOnDesk(eye: Vector3, direction: Vector3, desk: PanelSize): Offset? {
    if (eye.z >= -.05f || direction.z <= .05f) return null
    val distance = -eye.z / direction.z
    val x = .5f + (eye.x + direction.x * distance) / (PanelKind.Desk.width * desk.factor)
    val y = .5f - (eye.y + direction.y * distance) / (PanelKind.Desk.height * desk.factor)
    return if (x in 0f..1f && y in 0f..1f) Offset(x, y) else null
}

/** First see the user aim elsewhere on the desk. A stale or missing pose cannot complete a hold. */
internal class HeadHold {
    private var armed = false
    private var started: Long? = null
    private var previous: Long? = null

    fun sample(now: Long, inside: Boolean?): Float {
        if (inside == null || previous?.let { now - it !in 0..200L } == true) {
            armed = false
            started = null
        }
        previous = now
        if (inside == false) {
            armed = true
            started = null
        }
        if (inside != true || !armed) return 0f
        val start = started ?: now.also { started = it }
        val progress = (now - start) / 2000f
        if (progress < 1f) return progress
        armed = false
        started = null
        return 1f
    }
}
