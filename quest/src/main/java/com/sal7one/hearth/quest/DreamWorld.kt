package com.sal7one.hearth.quest

import android.net.Uri
import android.os.SystemClock
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.SystemBase
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.HitInfo
import com.meta.spatial.runtime.InputListener
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.toolkit.Animated
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Panel
import com.meta.spatial.toolkit.PlaybackState
import com.meta.spatial.toolkit.PlaybackType
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import java.util.concurrent.CompletionException
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The floating island. It grows out of the wearer's own floor, closes the sky over the room, and
 * opens again whenever the room matters: live captions, scanning, people, or a pinned word.
 *
 * Light is baked into the meshes. Every shader reads the same two uniforms, set once a frame here:
 * matParams = (reveal, energy, origin x, origin z) and emissiveFactor = the dream's axes.
 */
internal class DreamWorld(
    private val activity: AppSystemActivity,
    private val lanternPanelId: Int,
    private val wish: () -> DreamWish,
    private val onLantern: (String) -> Unit,
    private val onLabelHidden: () -> Unit,
    private val onFailure: (String) -> Unit,
) : SystemBase(), AutoCloseable {
    private class Piece(val name: String, val entity: Entity) {
        var body: SceneObject? = null
        var materials: List<SceneMaterial> = emptyList()
        var shown = false
        var state: Vector4? = null
        var axes: Vector4? = null
        fun marker(name: String): Vector3? {
            val mesh = body?.mesh ?: return null
            val index = mesh.nodeNameToId[name] ?: return null
            return mesh.calculateNodeGlobalMatrix(index).position().takeIf { it.length().isFinite() }
        }
        fun show(visible: Boolean) {
            if (shown == visible) return
            shown = visible
            entity.setComponent(Visible(visible))
        }
    }

    private class Lantern(val word: String, val piece: Piece, val spot: Spot, var launched: Long?)

    private val scenery = mutableListOf<Piece>()
    private var pip: Piece? = null
    private var whale: Piece? = null
    private val lanterns = linkedMapOf<String, Lantern>()
    private val label = Entity.create(Panel(panelRegistrationId = lanternPanelId), Transform(), Visible(false))
    private var labelUntil = 0L
    private val tide = DreamTide()
    private var guest = 0f
    private var energy = 0f
    private var frame: DreamFrame? = null
    private var place = false
    private var last = 0L
    private var sparks: Int? = null
    private var mood: PipMood? = null
    private var pipYaw: Quaternion? = null
    private var passthrough = true
    private var whaleCall = 0L
    private var sound: DreamSound? = null
    private var waited = 0f
    private var cheered = 0L
    private var measured = false
    private var muted = false
    var broken = false
        private set
    private var closed = false

    init {
        activity.systemManager.registerSystem(this)
    }

    private fun piece(name: String, hit: MeshCollision = MeshCollision.NoCollision) = Piece(name, Entity.create(
        Mesh(Uri.parse("$FOLDER/$name.glb"), hittable = hit), Transform(), Visible(false)))

    private fun load() {
        if (scenery.isNotEmpty()) return
        for (name in listOf("effects", "far", "island")) scenery += piece(name)
        whale = piece("whale")
        pip = pip ?: piece("pip")
        audio { sound = sound ?: DreamSound(activity, activity.scene) }
    }

    /** Sound is a nicety. If the headset refuses it, say so once and keep the world. */
    private fun audio(play: () -> Unit) {
        if (muted) return
        try {
            play()
        } catch (error: Exception) {
            muted = true
            runCatching { sound?.close() }
            sound = null
            onFailure("The dream is silent. ${error.message.orEmpty()}".trim())
        }
    }

    /** True once the mesh has arrived and its materials are ours to drive. */
    private fun ready(piece: Piece): Boolean {
        if (piece.body != null) return true
        val coming = systemManager.findSystem<SceneObjectSystem>().getSceneObject(piece.entity) ?: return false
        if (!coming.isDone) return false
        val body = try {
            coming.join()
        } catch (error: CompletionException) {
            throw IllegalStateException("${piece.name}: ${error.cause?.message ?: error.message}", error)
        }
        piece.materials = body.mesh?.materials?.toList() ?: return false
        // Wind, swimming and billboards move vertices outside the bounds the importer measured.
        body.shouldFrustumCull(false)
        piece.body = body
        return true
    }

    private fun drive(piece: Piece, reveal: Float) {
        val frame = frame ?: return
        val state = Vector4(reveal, energy, frame.origin.x, frame.origin.z)
        if (piece.state == state && piece.axes == frame.axes) return
        piece.state = state
        piece.axes = frame.axes
        for (material in piece.materials) {
            material.setAttribute("matParams", state)
            material.setAttribute("emissiveFactor", frame.axes)
        }
    }

    private fun viewer(): Pose? = runCatching {
        activity.scene.getViewerPose().takeIf { it != Pose() && it.t.length().isFinite() && it.q.norm() in .9f..1.1f }
    }.getOrNull()

    /** Bring the deck under the wearer again. */
    fun recenter() { place = true }

    private fun settle(head: Pose, guide: Piece) {
        if (frame != null && !place) return
        val gaze = head.forward().level() ?: return
        val ahead = guide.marker("ahead")?.level() ?: Vector3(0f, 0f, 1f)
        val right = guide.marker("right")?.level() ?: Vector3(1f, 0f, 0f)
        frame = DreamFrame(head.t, gaze, ahead, right).also { next ->
            scenery.forEach { it.entity.setComponent(Transform(next.pose)) }
            lanterns.values.forEach { it.piece.entity.setComponent(Transform(Pose(next.world(it.spot), next.turn))) }
        }
        place = false
        measured = guide.name != "pip"
        pipYaw = null
    }

    override fun execute() {
        if (closed || broken) return
        val now = SystemClock.elapsedRealtime()
        val seconds = if (last == 0L) 0f else ((now - last) / 1000f).coerceIn(0f, .1f)
        last = now
        try {
            step(wish(), now, seconds)
        } catch (error: RuntimeException) {
            // A missing mesh or shader must never leave someone inside half a world.
            broken = true
            retreat()
            onFailure("The dream could not open. ${error.message.orEmpty()}".trim())
        }
    }

    private fun step(want: DreamWish, now: Long, seconds: Float) {
        if (want.open) load()
        if (want.pipVisits && pip == null) pip = piece("pip")
        val head = viewer()
        val guide = scenery.firstOrNull() ?: pip ?: return
        val arrived = scenery.isNotEmpty() && scenery.map(::ready).all { it } && whale?.let(::ready) == true
        val pipArrived = pip?.let(::ready) == true
        waited = if (!want.open || (arrived && pipArrived)) 0f else waited + seconds
        check(waited < PATIENCE) { "Its scenery did not load." }
        // Pip may have been seated before the island could say which way it faces.
        if (arrived && !measured) place = true
        if (head != null && (arrived || (scenery.isEmpty() && pipArrived))) {
            // A closed dream reopens around wherever the wearer has moved to.
            if (tide.reveal == 0f && guest == 0f && (want.open || want.pipVisits)) place = true
            settle(head, if (arrived) guide else pip ?: guide)
        }
        val frame = frame ?: return

        val before = tide.reveal
        val reveal = tide.step(want.open && arrived && pipArrived, seconds)
        if (before == 0f && reveal > 0f && want.music && !want.silent) audio { sound?.once("bloom", head?.t ?: frame.origin, .8f) }
        guest = (guest + (if (want.pipVisits) seconds / 1.2f else -seconds / .8f)).coerceIn(0f, 1f)
        energy = (energy - seconds / 2.6f).coerceAtLeast(0f)
        see(through = !want.open || reveal < 1f)

        scenery.forEach { it.show(reveal > 0f); if (it.shown) drive(it, reveal) }
        whale?.let { swim(it, frame, reveal, now) }
        pip?.takeIf { pipArrived }?.let { sit(it, frame, maxOf(reveal, guest), head, want.mood, now, seconds) }
        words(want, frame, reveal, now)
        hang(now, reveal, head)
        listen(want, frame, reveal, now, seconds)
    }

    private fun see(through: Boolean) {
        if (passthrough == through) return
        passthrough = through
        activity.scene.enablePassthrough(through)
    }

    private fun swim(whale: Piece, frame: DreamFrame, reveal: Float, now: Long) {
        whale.show(reveal > .5f)
        if (!whale.shown) return
        drive(whale, reveal)
        val t = (now % 3_600_000L) / 1000f
        val along = t * .026f - 1.05f // four minutes a lap
        val at = frame.world(Spot(sin(along) * 25f, cos(along) * 25f, 7.5f + sin(t * .05f) * 1.2f))
        val heading = frame.right * cos(along) - frame.ahead * sin(along)
        val nose = whale.marker("nose")?.level() ?: return
        whale.entity.setComponents(Transform(Pose(at, turnBetween(nose, heading))), Scale(Vector3(1.35f, 1.35f, 1.35f)))
    }

    private fun sit(pip: Piece, frame: DreamFrame, reveal: Float, head: Pose?, wanted: PipMood, now: Long, seconds: Float) {
        pip.show(reveal > 0f)
        if (!pip.shown) {
            mood = null
            return
        }
        drive(pip, reveal)
        // On his cushion in the dream, on the real floor when he is only visiting.
        val seat = frame.world(Spot(1.35f, 1.75f, .155f * tide.reveal))
        val nose = pip.marker("nose")?.level() ?: Vector3(0f, 0f, 1f)
        val toward = ((head?.t ?: frame.origin) - seat).level() ?: return
        val goal = turnBetween(nose, toward)
        val turned = pipYaw?.slerp(goal, (seconds * 1.4f).coerceAtMost(1f)) ?: goal
        pipYaw = turned
        pip.entity.setComponent(Transform(Pose(seat, turned)))
        if (wanted != PipMood.Happy) cheered = 0L else if (cheered == 0L) cheered = now
        val next = if (cheered != 0L && now - cheered > CHEER) PipMood.Idle else wanted
        if (next != mood) {
            mood = next
            val track = checkNotNull(pip.body?.mesh?.animationNameToTrack?.get(next.name)) { "Pip cannot ${next.name}." }
            pip.entity.setComponent(Animated(System.currentTimeMillis(), playbackState = PlaybackState.PLAYING,
                playbackType = if (next == PipMood.Happy) PlaybackType.CLAMP else PlaybackType.LOOP, track = track))
        }
    }

    private fun words(want: DreamWish, frame: DreamFrame, reveal: Float, now: Long) {
        val fresh = sparks?.let { want.sparks > it } == true
        sparks = want.sparks
        if (fresh) {
            energy = 1f
            if (want.music && !want.silent && reveal > 0f) audio { sound?.once("learned", frame.world(HEARTH), .9f) }
        }
        if (reveal == 0f) {
            lanterns.values.forEach { it.piece.show(false) }
            return
        }
        val wanted = want.lanterns.takeLast(Sky.MAX)
        (lanterns.keys - wanted.toSet()).forEach { lanterns.remove(it)?.piece?.entity?.destroy() }
        for (word in wanted) if (word !in lanterns) {
            val used = lanterns.values.mapTo(hashSetOf()) { it.spot }
            val spot = generateSequence(0) { it + 1 }.map(::lanternSpot).first { it !in used }
            val rising = fresh && word == wanted.last()
            val lantern = Lantern(word, piece("lantern", MeshCollision.LineTest), spot, if (rising) now else null)
            lantern.piece.entity.setComponent(Transform(Pose(frame.world(if (rising) HEARTH else spot), frame.turn)))
            lanterns[word] = lantern
        }
        for (lantern in lanterns.values) {
            val waiting = lantern.piece.body == null
            if (!ready(lantern.piece)) continue
            if (waiting) lantern.piece.body?.addInputListener(object : InputListener {
                override fun onClick(receiver: SceneObject, hitInfo: HitInfo, sourceOfInput: Entity) = open(lantern)
            })
            lantern.piece.show(true)
            drive(lantern.piece, reveal)
            val start = lantern.launched ?: continue
            val k = ((now - start) / 9000f).coerceIn(0f, 1f)
            val ease = k * k * (3f - 2f * k)
            val end = lantern.spot
            val at = Spot(HEARTH.x + (end.x - HEARTH.x) * ease * ease, HEARTH.y + (end.y - HEARTH.y) * ease * ease, HEARTH.z + (end.z - HEARTH.z) * ease)
            lantern.piece.entity.setComponent(Transform(Pose(frame.world(at), frame.turn)))
            if (k == 1f) lantern.launched = null
        }
    }

    private fun open(lantern: Lantern) {
        val head = viewer() ?: return
        val frame = frame ?: return
        val ray = frame.world(lantern.spot) - head.t
        val far = ray.length()
        if (far < .3f || tide.reveal < 1f) return
        val away = ray * (1f / far)
        val at = head.t + away * min(far - .2f, 1.9f) - Vector3(0f, .24f, 0f)
        label.setComponents(Transform(Pose(at, Quaternion.lookRotation(away))), Visible(true))
        labelUntil = SystemClock.elapsedRealtime() + 7000
        if (wish().let { it.music && !it.silent }) audio { sound?.once("lantern", frame.world(lantern.spot), .7f) }
        onLantern(lantern.word)
    }

    private fun hang(now: Long, reveal: Float, head: Pose?) {
        if (labelUntil == 0L || (now < labelUntil && reveal == 1f && head != null)) return
        labelUntil = 0L
        label.setComponent(Visible(false))
        onLabelHidden()
    }

    private fun listen(want: DreamWish, frame: DreamFrame, reveal: Float, now: Long, seconds: Float) {
        val level = when {
            !want.music || want.silent || !want.open -> 0f
            want.hushed -> .22f * reveal
            else -> reveal
        }
        // Leaving fades with the light. An open microphone cuts to silence at once.
        val fading = if (!want.open && want.music && !want.silent) reveal * .6f else level
        audio { sound?.mix(if (fading < .02f) 0f else fading, seconds, frame.world(HEARTH)) }
        if (level < .9f) return
        if (whaleCall == 0L) whaleCall = now + 24_000
        if (now >= whaleCall) {
            whaleCall = now + 85_000
            whale?.let { audio { sound?.once("whale", it.entity, 1f) } }
        }
    }

    /** The app is leaving the foreground. The next frame picks up where this left off. */
    fun rest() = audio { sound?.mix(0f, 0f, Vector3(0f, 0f, 0f)) }

    private fun retreat() {
        see(through = true)
        rest()
        (scenery + listOfNotNull(pip, whale) + lanterns.values.map { it.piece }).forEach { it.show(false) }
        label.setComponent(Visible(false))
    }

    override fun close() {
        if (closed) return
        closed = true
        see(through = true)
        activity.systemManager.unregisterSystem<DreamWorld>()
        runCatching { sound?.close() }
        (scenery + listOfNotNull(pip, whale) + lanterns.values.map { it.piece }).forEach { it.entity.destroy() }
        label.destroy()
    }

    companion object {
        private const val FOLDER = "apk:///dream"
        const val PATIENCE = 45f // seconds of frames, so a paused app never gives up
        const val CHEER = 1_900L // the length of the Happy clip
        val HEARTH = Spot(-1.55f, 2.25f, .5f)
    }
}
