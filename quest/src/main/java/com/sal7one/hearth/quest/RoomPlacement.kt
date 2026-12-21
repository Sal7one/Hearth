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
import java.io.DataInputStream
import java.io.DataOutputStream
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
    private val onStatus: (String) -> Unit,
) : SystemBase(), AutoCloseable {
    private val file = AtomicFile(File(activity.noBackupFilesDir, "room-label.bin"))
    private var saved = readPlacement()
    val savedCardId: String? get() = saved?.cardId

    private val captions = panel(captionPanelId)
    private val label = panel(labelPanelId)
    private var card: String? = null
    private var pendingDistance: Float? = 1.5f
    private var anchor: Placement? = null
    private var request = 0L
    private var closed = false
    private var nextCheck = 0L
    private var located: Boolean? = null

    init {
        activity.systemManager.registerSystem(this)
    }

    private fun panel(id: Int) = Entity.create(
        Panel(panelRegistrationId = id), Transform(), Grabbable(), Visible(false),
    )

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

    fun pinCaptions(pinned: Boolean) {
        if (!closed) captions.setComponent(Grabbable(enabled = !pinned))
    }

    fun placeLabel(cardId: String) {
        if (closed) return
        val head = viewer() ?: return onStatus("Wait for tracking before placing the word.")
        request++
        anchor = null
        card = cardId
        val pose = head.removePitchAndRoll() * Pose(Vector3(0f, 0.14f, 1.15f))
        label.setComponents(Transform(pose), Grabbable(), Visible(true))
        onStatus("Drag the word over a wall or shelf, then pin it.")
    }

    fun pinLabel() {
        if (closed) return
        val id = card ?: return onStatus("Place a word first.")
        if (anchor != null) return
        val eye = viewer()?.t ?: return onStatus("Wait for tracking and try again.")
        val pose = getAbsoluteTransform(label)
        val delta = pose.t - eye
        if (delta.length() !in 0.2f..8f) return onStatus("Move the word into view and try again.")
        val ray = delta.normalize()
        // Freeze the selected position while room discovery is outstanding.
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
                    Placement(id, it.anchor.uuid, hit.sceneAnchorUuid, surface.inverse() * target)
                }.getOrNull()
            }
            if (placement == null || !save(placement)) {
                // A temporary world-space pose is never reinterpreted as a persistent placement.
                forgetPlacement()
                val reason = when {
                    !sceneAllowed() -> "Room access is off."
                    placement == null -> "No mapped surface found."
                    else -> "Could not save this position."
                }
                onStatus("$reason Pinned for this session only.")
            } else {
                follow(placement)
            }
        }
    }

    fun restoreLabel(cardId: String) {
        if (closed) return
        val placement = saved?.takeIf { it.cardId == cardId } ?: return
        label.setComponents(Visible(false), Grabbable(enabled = false))
        card = cardId
        anchor = null
        withRoom { follow(placement) }
    }

    private fun follow(placement: Placement) {
        anchor = placement
        located = null
        nextCheck = 0L
    }

    fun removeLabel() {
        if (closed) return
        request++
        card = null
        anchor = null
        label.setComponents(Visible(false), Grabbable(enabled = false))
        forgetPlacement()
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
        pendingDistance?.let { distance ->
            val head = viewer()
            if (head != null) {
                val aim = head.removePitchAndRoll() * Pose(q = Quaternion.fromEuler(13f, 0f, 0f))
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
        request++
        activity.systemManager.unregisterSystem<RoomPlacement>()
        captions.destroy()
        label.destroy()
    }

    private data class Placement(val cardId: String, val room: UUID, val surface: UUID, val offset: Pose)

    private fun readPlacement(): Placement? = runCatching {
        DataInputStream(file.openRead()).use { input ->
            require(input.readInt() == 1)
            val id = input.readUTF()
            val room = UUID.fromString(input.readUTF())
            val surface = UUID.fromString(input.readUTF())
            val offset = Vector3(input.readFloat(), input.readFloat(), input.readFloat())
            val rotation = Quaternion(input.readFloat(), input.readFloat(), input.readFloat(), input.readFloat())
            require(id.length in 1..64 && offset.length().isFinite() && rotation.norm() in 0.9f..1.1f)
            Placement(id, room, surface, Pose(offset, rotation))
        }
    }.getOrNull()

    private fun save(pin: Placement): Boolean {
        val stream = try { file.startWrite() } catch (_: IOException) { return false }
        return try {
            DataOutputStream(stream).apply {
                writeInt(1)
                writeUTF(pin.cardId)
                writeUTF(pin.room.toString())
                writeUTF(pin.surface.toString())
                with(pin.offset.t) { writeFloat(x); writeFloat(y); writeFloat(z) }
                with(pin.offset.q) { writeFloat(w); writeFloat(x); writeFloat(y); writeFloat(z) }
                flush()
            }
            file.finishWrite(stream)
            saved = pin
            true
        } catch (_: IOException) {
            file.failWrite(stream)
            false
        }
    }

    private fun forgetPlacement() {
        file.delete()
        saved = null
    }
}
