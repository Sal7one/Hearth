package com.sal7one.hearth.quest

import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Vector3
import com.meta.spatial.mruk.MRUKAnchor
import com.meta.spatial.mruk.MRUKFeature
import com.meta.spatial.mruk.MRUKLabel
import com.meta.spatial.mruk.MRUKLoadDeviceResult
import com.meta.spatial.mruk.MRUKPlane
import com.meta.spatial.mruk.MRUKRoom
import com.meta.spatial.mruk.MRUKVolume
import com.meta.spatial.mruk.getBoundaryAsList
import com.meta.spatial.mruk.getLabelsAsList
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.getAbsoluteTransform
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

internal data class RoomScanState(
    val message: String = "Load your saved space or open Quest Space Setup to map it now.",
    val busy: Boolean = false,
    val plan: RoomPlan? = null,
)

/** A 2D view of the current room, held in memory. Coordinates are metres on the XZ plane. */
internal data class MapPoint(val x: Float, val z: Float)
internal data class RoomSurface(val label: MRUKLabel, val points: List<MapPoint>)
internal data class RoomPlan(
    val surfaces: List<RoomSurface>,
    val viewer: MapPoint,
    val heading: MapPoint?,
)

internal val wallLabels = setOf(MRUKLabel.WALL_FACE, MRUKLabel.INVISIBLE_WALL_FACE, MRUKLabel.INNER_WALL_FACE)
internal val furnitureLabels = mapOf(
    MRUKLabel.TABLE to "Table", MRUKLabel.COUCH to "Sofa", MRUKLabel.STORAGE to "Storage",
    MRUKLabel.BED to "Bed", MRUKLabel.SCREEN to "Screen", MRUKLabel.LAMP to "Lamp", MRUKLabel.PLANT to "Plant",
)

private fun Vector3.ground() = MapPoint(x, z)

/** Top-down silhouette of a transformed 3D box. Keep floor polygons separate so alcoves survive. */
internal fun footprint(pose: Pose, min: Vector3, max: Vector3): List<MapPoint> {
    val corners = List(8) { i ->
        val p = Vector3(if (i and 1 == 0) min.x else max.x, if (i and 2 == 0) min.y else max.y,
            if (i and 4 == 0) min.z else max.z)
        (pose * p).ground()
    }.distinct().sortedWith(compareBy({ it.x }, { it.z }))
    fun half(points: List<MapPoint>): List<MapPoint> {
        val edge = mutableListOf<MapPoint>()
        for (p in points) {
            while (edge.size > 1) {
                val a = edge[edge.lastIndex - 1]
                val b = edge.last()
                if ((b.x - a.x) * (p.z - a.z) - (b.z - a.z) * (p.x - a.x) > .00001f) break
                edge.removeAt(edge.lastIndex)
            }
            edge += p
        }
        return edge.dropLast(1)
    }
    return half(corners) + half(corners.asReversed())
}

private fun surface(entity: Entity): RoomSurface? {
    if (entity.willBeDeleted() || !entity.hasComponent<Transform>()) return null
    val labels = entity.tryGetComponent<MRUKAnchor>()?.getLabelsAsList() ?: return null
    val label = labels.firstOrNull { it == MRUKLabel.FLOOR || it in wallLabels || it in furnitureLabels } ?: return null
    val pose = getAbsoluteTransform(entity)
    val volume = entity.tryGetComponent<MRUKVolume>()
    val plane = entity.tryGetComponent<MRUKPlane>()
    val points = when {
        volume != null -> footprint(pose, volume.min, volume.max)
        plane == null -> return null
        label in wallLabels -> listOf(
            (pose * Vector3(plane.min.x, 0f, 0f)).ground(),
            (pose * Vector3(plane.max.x, 0f, 0f)).ground(),
        )
        plane.boundariesCount >= 3 -> plane.getBoundaryAsList().map { (pose * Vector3(it.x, it.y, 0f)).ground() }
        label == MRUKLabel.FLOOR -> return null
        else -> footprint(pose, Vector3(plane.min.x, plane.min.y, 0f), Vector3(plane.max.x, plane.max.y, 0f))
    }
    if (points.size < 2 || points.any { !it.x.isFinite() || !it.z.isFinite() }) return null
    return RoomSurface(label, points)
}

internal fun loadMessage(result: MRUKLoadDeviceResult?): String = when (result) {
    MRUKLoadDeviceResult.ERROR_NO_ROOMS_FOUND -> "No room is saved yet. Choose Scan room to open Quest Space Setup."
    MRUKLoadDeviceResult.ERROR_INSUFFICIENT_RESOURCES -> "The headset is low on resources. Try loading again shortly."
    MRUKLoadDeviceResult.ERROR_STORAGE_AT_CAPACITY -> "Quest storage is full. Free some space and retry."
    MRUKLoadDeviceResult.ERROR_INSUFFICIENT_VIEW -> "Look around your room, then load it again."
    MRUKLoadDeviceResult.ERROR_PERMISSION_INSUFFICIENT -> "Room access is off. Allow room access to see your layout."
    MRUKLoadDeviceResult.ERROR_RATE_LIMITED -> "Quest needs a short break. Try loading again shortly."
    MRUKLoadDeviceResult.ERROR_TOO_DARK -> "The room is too dark. Turn on a light, then retry."
    MRUKLoadDeviceResult.ERROR_TOO_BRIGHT -> "The room is too bright. Reduce direct sunlight, then retry."
    else -> "Could not load room data. Try again or open Quest Space Setup."
}

/** MRUK owns the room model. This view never exports, saves or clears any of its anchors. */
internal class RoomScanner(private val activity: AppSystemActivity, private val mruk: MRUKFeature) : AutoCloseable {
    var state by mutableStateOf(RoomScanState())
        private set
    private var closed = false
    private var loaded = false
    private var roomId: UUID? = null
    private var refreshAt = 0L

    private fun allowed() =
        activity.checkSelfPermission("com.oculus.permission.USE_SCENE") == PackageManager.PERMISSION_GRANTED

    private fun denied() {
        loaded = false
        state = RoomScanState(loadMessage(MRUKLoadDeviceResult.ERROR_PERMISSION_INSUFFICIENT))
    }

    fun scan(capture: Boolean) {
        if (closed || state.busy) return
        loaded = false
        roomId = null
        if (!allowed()) return denied()
        if (!capture) return load()
        state = RoomScanState("Finish Space Setup on your headset, then return here.", busy = true)
        try {
            mruk.requestSceneCapture().whenCompleteAsync({ _, error ->
                if (closed) return@whenCompleteAsync
                // Completion includes cancellation. Read what the headset actually has saved.
                if (error == null) load() else setupUnavailable()
            }, activity.mainExecutor)
        } catch (_: RuntimeException) { setupUnavailable() }
    }

    private fun setupUnavailable() {
        state = RoomScanState("Space Setup could not finish. Try Load room to check your existing map.")
    }

    private fun load() {
        if (!allowed()) return denied()
        state = RoomScanState("Looking for a saved room…", busy = true)
        try {
            mruk.loadSceneFromDevice(requestSceneCaptureIfNoDataFound = false)
                .orTimeout(12, TimeUnit.SECONDS).whenCompleteAsync({ result, error ->
                    if (closed) return@whenCompleteAsync
                    loaded = error == null && result == MRUKLoadDeviceResult.SUCCESS
                    if (loaded) update() else state = RoomScanState(loadMessage(result))
                }, activity.mainExecutor)
        } catch (_: RuntimeException) { state = RoomScanState(loadMessage(null)) }
    }

    /** Called at 5 Hz while the map is visible. Geometry changes far less often than the wearer. */
    fun update() {
        if (closed || !loaded) return
        if (!allowed()) return denied()
        val head = runCatching { activity.scene.getViewerPose() }.getOrNull()
        if (head == null || head == Pose() || !head.t.length().isFinite() || head.q.norm() !in .9f..1.1f) {
            state = RoomScanState("Tracking paused. Look around to find the mapped space.")
            return
        }
        // getCurrentRoom alone may return a cached room outside its physical boundary.
        val room = runCatching { mruk.getCurrentRoom()?.takeIf { it.isPositionInRoom(head.t) } }.getOrNull()
        if (room == null) {
            state = RoomScanState("Move into your saved room or scan this space.")
            return
        }
        val surfaces = geometry(room)
        if (surfaces.none { it.label == MRUKLabel.FLOOR || it.label in wallLabels }) {
            state = RoomScanState("No mapped floor or walls in view. Look around or scan this room.")
            return
        }
        val look = head.q * Vector3(0f, 0f, 1f)
        val length = hypot(look.x, look.z)
        val heading = if (length > .05f) MapPoint(look.x / length, look.z / length) else null
        state = RoomScanState("Your current room", plan = RoomPlan(surfaces, head.t.ground(), heading))
    }

    private fun geometry(room: MRUKRoom): List<RoomSurface> {
        val now = SystemClock.uptimeMillis()
        if (roomId == room.anchor.uuid && now < refreshAt) state.plan?.let { return it.surfaces }
        roomId = room.anchor.uuid
        refreshAt = now + 1_000
        return room.anchors.mapNotNull { entity -> runCatching { surface(entity) }.getOrNull() }
    }

    override fun close() {
        closed = true
        loaded = false
        roomId = null
        state = RoomScanState()
    }
}
