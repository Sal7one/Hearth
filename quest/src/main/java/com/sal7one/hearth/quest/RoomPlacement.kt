package com.sal7one.hearth.quest

import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.AtomicFile
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.SystemBase
import com.meta.spatial.core.Vector3
import com.meta.spatial.mruk.MRUKAnchor
import com.meta.spatial.mruk.MRUKFeature
import com.meta.spatial.mruk.MRUKLoadDeviceResult
import com.meta.spatial.mruk.MRUKRoom
import com.meta.spatial.mruk.SurfaceType
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Grabbable
import com.meta.spatial.toolkit.Panel
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import com.meta.spatial.toolkit.getAbsoluteTransform
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * One movable caption panel and one optional vocabulary panel. The wearer aims by dragging
 * the word over a surface. Only a confirmed hit on the headset's own scene can survive restart.
 * We never create, export or erase the user's room model.
 */
internal class RoomPlacement(
    private val activity: AppSystemActivity,
    private val mruk: MRUKFeature,
    captionPanelId: Int,
    labelPanelId: Int,
    private val facePanelId: Int,
    private var sizes: PanelSizes,
    private val onStatus: (String) -> Unit,
) : SystemBase(), AutoCloseable {
    private val file = AtomicFile(File(activity.noBackupFilesDir, "room-label.bin"))
    private var saved = runCatching { file.openRead().use(RoomPins::read) }.getOrDefault(emptyMap())
    val savedCardIds: Set<String> get() = saved.keys.toSet()
    var onPinsChanged: (Set<String>) -> Unit = {}

    private val captions = panel(captionPanelId, sizes.desk)
    private val label = panel(labelPanelId, sizes.word)
    private var card: String? = null
    private var canPin = false
    private var pendingDistance: Float? = 1.5f
    private var beforeLive: Pose? = null
    private var anchor: Placement? = null
    private var request = 0L
    private var closed = false
    private var nextCheck = 0L
    private var located: Boolean? = null
    var onFaceState: (FaceState) -> Unit = {}
    private var face: FaceOverlay? = null
    private var showSubtitle = false
    private val seats = mutableMapOf<Int, Entity>()
    private val evidence = SpeechEvidence()
    var onEstimate: (Int) -> Unit = {}

    fun seat(index: Int): Boolean {
        val head = viewer() ?: return false
        if (closed || index !in 0..2) return false
        val id = listOf(R.id.seat_one, R.id.seat_two, R.id.seat_three)[index]
        val tag = seats.getOrPut(index) { panel(id, sizes.face) }
        val aim = head.removePitchAndRoll() * Pose(Vector3((index - 1) * .72f, .22f, 1.65f))
        tag.setComponents(Transform(aim), Visible(true))
        return true
    }

    fun showSeats(visible: Boolean) {
        seats.values.forEach { it.setComponent(Visible(visible)) }
    }

    fun clearSeats() {
        evidence.finish(Long.MAX_VALUE)
        seats.values.forEach { it.destroy() }
        seats.clear()
    }

    fun speechWindow(speaking: Boolean) {
        if (speaking) evidence.begin() else evidence.finish(SystemClock.elapsedRealtime())?.let(onEstimate)
    }

    private fun observe(time: Long, head: Pose, mouths: List<Mouth>) {
        if (seats.isEmpty()) return
        val inverse = head.inverse()
        evidence.observe(time, mouths, seats.mapNotNull { (index, tag) ->
            val point = inverse * getAbsoluteTransform(tag).t
            if (point.z < .4f) return@mapNotNull null
            SeatRay(index, Point2(point.x / point.z, point.y / point.z + .15f))
        })
    }

    init {
        activity.systemManager.registerSystem(this)
    }

    private fun panel(id: Int, size: PanelSize) = Entity.create(
        Panel(panelRegistrationId = id), Transform(), size.component(), Grabbable(), Visible(false),
    )

    fun resize(next: PanelSizes) {
        if (closed) return
        if (sizes.desk != next.desk) captions.setComponent(next.desk.component())
        if (sizes.word != next.word) label.setComponent(next.word.component())
        face?.resize(next)
        seats.values.forEach { it.setComponent(next.face.component()) }
        sizes = next
    }

    private fun viewer(): Pose? = runCatching {
        activity.scene.getViewerPose().takeIf {
            it != Pose() && it.t.length().isFinite() && it.q.norm() in 0.9f..1.1f
        }
    }.getOrNull()

    /** Wait for the first tracked head pose. Once placed, captions never follow head movement. */
    fun recenter(distanceMeters: Float = 1.5f) {
        if (closed) return
        pendingDistance = distanceMeters.takeIf { it.isFinite() }?.coerceIn(0.8f, 3f) ?: 1.5f
    }

    /** Park the desk below the conversation, then restore the user's exact placement. */
    fun liveLayout(enabled: Boolean, distance: Float) {
        if (closed) return
        if (enabled && beforeLive == null) {
            beforeLive = getAbsoluteTransform(captions)
            recenter(distance)
        } else if (!enabled) {
            val previous = beforeLive ?: return
            beforeLive = null
            pendingDistance = null
            captions.setComponents(Transform(previous), Visible(true))
        }
    }

    fun pinCaptions(pinned: Boolean) {
        if (!closed) captions.setComponent(Grabbable(enabled = !pinned))
    }

    /** Intersect the headset's forward ray with the actual movable desk, in desk space. */
    fun headAim(): androidx.compose.ui.geometry.Offset? {
        if (closed || pendingDistance != null) return null
        val head = viewer() ?: return null
        val local = getAbsoluteTransform(captions).inverse() * head
        return aimOnDesk(local.t, local.q * Vector3(0f, 0f, 1f), sizes.desk)
    }

    fun setFacePlacement(enabled: Boolean) {
        if (closed) return
        if (!enabled) {
            val active = face ?: return
            face = null
            active.close()
            onFaceState(FaceState.OFF)
        } else if (face == null) {
            if (activity.checkSelfPermission(HEADSET_CAMERA) == PackageManager.PERMISSION_GRANTED) {
                face = FaceOverlay(activity, facePanelId, captions, sizes, ::observe) { state -> onFaceState(state) }
                face?.start()
            } else onFaceState(FaceState.UNAVAILABLE)
        }
    }

    fun showFaceSubtitle(visible: Boolean) {
        showSubtitle = visible
        if (!visible) face?.hide()
    }

    fun placeLabel(cardId: String) {
        if (closed) return
        hideLabel()
        val head = viewer() ?: return onStatus("Wait for tracking before placing the word.")
        card = cardId
        canPin = true
        val pose = head.removePitchAndRoll() * Pose(Vector3(0f, 0.14f, 1.15f))
        label.setComponents(Transform(pose), Grabbable(), Visible(true))
        onStatus("Drag the word over a wall or shelf, then pin it.")
    }

    fun pinLabel() {
        if (closed) return
        val id = card ?: return onStatus("Place a word first.")
        if (!canPin) return
        val eye = viewer()?.t ?: return onStatus("Wait for tracking and try again.")
        val pose = getAbsoluteTransform(label)
        val delta = pose.t - eye
        if (delta.length() !in 0.2f..8f) return onStatus("Move the word into view and try again.")
        val ray = delta.normalize()
        // Freeze the selected position while room discovery is outstanding.
        canPin = false
        label.setComponent(Grabbable(enabled = false))
        withRoom { room ->
            val placement = room?.let {
                runCatching {
                    val hit = mruk.raycastRoom(it.anchor.uuid, eye, ray, 6f, SurfaceType.PLANE_VOLUME)
                        ?: return@runCatching null
                    if (hit.hitDistance !in 0.45f..6f) return@runCatching null
                    val surface = surfacePose(it, hit.sceneAnchorUuid) ?: return@runCatching null
                    // Offset slightly toward the viewer so the text sits just off the surface.
                    val target = Pose(hit.hitPosition - ray * 0.035f, pose.q)
                    val relative = surface.inverse() * target
                    if (!relative.t.length().isFinite() || relative.q.norm() !in .9f..1.1f) return@runCatching null
                    Placement(id, it.anchor.uuid, hit.sceneAnchorUuid, relative)
                }.getOrNull()
            }
            if (placement == null || !persist(saved - id + (id to placement))) {
                // A failed move may never wipe a previously saved position.
                val reason = when {
                    !sceneAllowed() -> "Room access is off."
                    placement == null -> "No mapped surface found."
                    else -> "Could not save this position."
                }
                val previous = if (id in saved) " Previous pin kept." else ""
                onStatus("$reason Pinned for this session only.$previous")
            } else {
                follow(placement)
            }
        }
    }

    fun restoreLabel(cardId: String) {
        if (closed) return
        val placement = saved[cardId] ?: return hideLabel()
        hideLabel()
        card = cardId
        withRoom { follow(placement) }
    }

    private fun follow(placement: Placement) {
        anchor = placement
        located = null
        nextCheck = 0L
    }

    fun hideLabel() {
        if (closed) return
        request++
        card = null
        canPin = false
        anchor = null
        label.setComponents(Visible(false), Grabbable(enabled = false))
    }

    fun forgetLabels(ids: Set<String>) {
        if (closed) return
        if (card in ids) hideLabel()
        if (ids.any(saved::containsKey) && !persist(saved - ids)) onStatus("Could not remove saved positions.")
    }

    private fun sceneAllowed() =
        activity.checkSelfPermission("com.oculus.permission.USE_SCENE") == PackageManager.PERMISSION_GRANTED

    // MRUK may return the first cached room even when the wearer is outside every known room.
    private fun currentRoom(): MRUKRoom? {
        if (!sceneAllowed()) return null
        val eye = viewer()?.t ?: return null
        return mruk.getCurrentRoom()?.takeIf { it.isPositionInRoom(eye) }
    }

    private fun withRoom(action: (MRUKRoom?) -> Unit) {
        val ticket = ++request
        if (!sceneAllowed()) return action(null)
        onStatus("Finding the room surface…")
        val load = runCatching { mruk.loadSceneFromDevice(requestSceneCaptureIfNoDataFound = false) }
            .getOrNull() ?: return action(null)
        load.orTimeout(8, TimeUnit.SECONDS).whenComplete { result, error ->
            activity.runOnUiThread {
                if (!closed && ticket == request) {
                    val room = if (error == null && result == MRUKLoadDeviceResult.SUCCESS) {
                        runCatching { currentRoom() }.getOrNull()
                    } else null
                    action(room)
                }
            }
        }
    }

    private fun surfacePose(room: MRUKRoom, uuid: UUID): Pose? {
        val entity = room.anchors.firstOrNull {
            !it.willBeDeleted() && it.tryGetComponent<MRUKAnchor>()?.uuid == uuid
        } ?: return null
        if (!entity.hasComponent<Transform>()) return null
        return getAbsoluteTransform(entity)
    }

    override fun execute() {
        if (closed) return
        face?.tick(viewer(), showSubtitle)
        pendingDistance?.let { distance ->
            val head = viewer()
            if (head != null) {
                val aim = head.removePitchAndRoll() * Pose(q = Quaternion.fromEuler(if (beforeLive == null) 13f else 30f, 0f, 0f))
                captions.setComponents(Transform(aim * Pose(Vector3(0f, 0f, distance))), Visible(true))
                pendingDistance = null
            }
        }
        val pin = anchor ?: return
        // MRUK world locking runs at headset cadence. Only recheck room membership and alignment here.
        val now = SystemClock.uptimeMillis()
        if (now < nextCheck) return
        nextCheck = now + 250
        val world = runCatching {
            val room = currentRoom()?.takeIf { it.anchor.uuid == pin.room } ?: return@runCatching null
            surfacePose(room, pin.surface)?.times(pin.offset)
        }.getOrNull()
        if (world != null && (located != true || !getAbsoluteTransform(label).isApproximatelyEqual(world, 0.002f, 0.3f))) {
            label.setComponent(Transform(world))
        }
        if (located != (world != null)) {
            located = world != null
            label.setComponent(Visible(world != null))
            onStatus(if (world == null) "Surface lost. Move the word to pin it again." else "Word pinned to the room.")
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        clearSeats()
        face?.close()
        face = null
        request++
        activity.systemManager.unregisterSystem<RoomPlacement>()
        captions.destroy()
        label.destroy()
    }

    private fun persist(next: Map<String, Placement>): Boolean {
        if (next.size > RoomPins.LIMIT || next.keys.any { it.isBlank() || it.length > 128 }) return false
        val stream = try { file.startWrite() } catch (_: IOException) { return false }
        try {
            RoomPins.write(stream, next.values)
            file.finishWrite(stream)
        } catch (_: IOException) {
            file.failWrite(stream)
            return false
        }
        saved = next
        onPinsChanged(savedCardIds)
        return true
    }
}
