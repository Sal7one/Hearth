package com.sal7one.hearth.quest

import com.meta.spatial.core.Matrix44
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Clip names inside pip.glb. */
internal enum class PipMood { Idle, Talk, Listen, Think, Happy }

/** Everything the 3D world needs from the desk, read once a frame. */
internal data class DreamWish(
    val open: Boolean = false,
    val pipVisits: Boolean = false,
    val mood: PipMood = PipMood.Idle,
    val music: Boolean = true,
    /** A microphone is open. Nothing may play into it. */
    val silent: Boolean = false,
    /** Someone is speaking a word aloud. Keep the world under it. */
    val hushed: Boolean = false,
    val lanterns: List<String> = emptyList(),
    val sparks: Int = 0,
)

internal data class Spot(val x: Float, val y: Float, val z: Float)

/** Where the nth learned word floats: ahead of the wearer, spread evenly, never overhead or behind. */
internal fun lanternSpot(index: Int): Spot {
    fun spread(step: Double) = ((index * step) % 1.0).toFloat()
    val turn = -.62f + spread(.381966) * 1.24f + if (index % 2 == 1) .06f else -.06f
    val far = 3.4f + spread(.7548777) * 5.2f + index * .035f
    return Spot(sin(turn) * far, cos(turn) * far, 2.15f + spread(.5698403) * 2.7f + far * .16f)
}

/** The visible edge of the dream, in metres from the wearer. Mirrors dreamFront() in core.glsl. */
internal fun dreamFront(reveal: Float) = 130f.pow(reveal) - 1f

internal fun Matrix44.position() = Vector3(m30, m31, m32)
internal fun Vector3.level(): Vector3? {
    val size = sqrt(x * x + z * z)
    return if (size.isFinite() && size > .001f) Vector3(x / size, 0f, z / size) else null
}

/** The shortest turn about the vertical that carries one level direction onto another. */
internal fun turnBetween(from: Vector3, to: Vector3): Quaternion {
    val cosine = (from.x * to.x + from.z * to.z).coerceIn(-1f, 1f)
    val half = sqrt((1f + cosine) / 2f)
    val lift = sqrt((1f - cosine) / 2f)
    val one = Quaternion(half, 0f, lift, 0f)
    // Handedness belongs to the SDK. Keep whichever sign actually lands on the target.
    val landed = one * from
    val miss = (landed.x - to.x) * (landed.x - to.x) + (landed.z - to.z) * (landed.z - to.z)
    return if (miss < .0001f) one else Quaternion(half, 0f, -lift, 0f)
}

/**
 * Places dream space (x right, y ahead, z up) in the headset's world. The two directions come from
 * markers inside the loaded model, so an importer that mirrors an axis cannot turn the island around.
 */
internal class DreamFrame(eye: Vector3, gaze: Vector3, localAhead: Vector3, localRight: Vector3) {
    val origin = Vector3(eye.x, 0f, eye.z)
    val turn = turnBetween(localAhead, gaze)
    val ahead = turn * localAhead
    val right = turn * localRight
    val pose = Pose(origin, turn)

    fun world(spot: Spot) = Vector3(
        origin.x + right.x * spot.x + ahead.x * spot.y, spot.z, origin.z + right.z * spot.x + ahead.z * spot.y)

    /** Packed for the shaders. See vertex.glsl. */
    val axes = Vector4(ahead.x, ahead.z, right.x, right.z)
}

/** Opens like a slow breath, closes promptly. The room never waits long for the dream. */
internal class DreamTide {
    var reveal = 0f
        private set
    private var settle = 0f

    fun step(open: Boolean, seconds: Float): Float {
        if (open) {
            settle = 0f
            reveal = (reveal + seconds / OPEN).coerceAtMost(1f)
        } else {
            // Passthrough needs a moment to start before the sky uncovers it.
            if (reveal == 1f && settle < SETTLE) settle += seconds
            else reveal = (reveal - seconds / CLOSE).coerceAtLeast(0f)
        }
        return reveal
    }

    companion object {
        const val OPEN = 7f
        const val CLOSE = 2.2f
        const val SETTLE = .25f
    }
}

/** Words that hang as lanterns, and a count that rises with every one learned. Always changed together. */
internal data class Sky(val lanterns: List<String> = emptyList(), val sparks: Int = 0) {
    fun learn(id: String) = Sky(if (id in lanterns) lanterns else (lanterns + id).takeLast(MAX), sparks + 1)

    companion object {
        const val MAX = 40 // 3,800 triangles each
    }
}

/** The real room wins whenever someone could need to see it. */
internal fun roomNeeded(page: Page, live: Boolean, people: Boolean, scanning: Boolean, marked: Boolean) =
    page == Page.Listen || live || people || scanning || marked

internal fun pipMood(tutor: PipMood, speaking: Boolean, cheering: Boolean) = when {
    tutor == PipMood.Listen -> tutor
    speaking -> PipMood.Talk
    tutor != PipMood.Idle -> tutor
    cheering -> PipMood.Happy
    else -> PipMood.Idle
}
