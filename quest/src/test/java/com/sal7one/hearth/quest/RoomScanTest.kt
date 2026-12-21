package com.sal7one.hearth.quest

import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3
import com.meta.spatial.mruk.MRUKLabel
import com.meta.spatial.mruk.MRUKLoadDeviceResult
import org.junit.Assert.*
import org.junit.Test

/** Host-only example, explicitly marked for screenshots. Never included in an APK. */
internal fun sampleScanForPreview(): RoomScanState {
    val floor = listOf(MapPoint(0f, 0f), MapPoint(5f, 0f), MapPoint(5f, 1f),
        MapPoint(6.3f, 1f), MapPoint(6.3f, 4f), MapPoint(0f, 4f))
    val surfaces = buildList {
        add(RoomSurface(MRUKLabel.FLOOR, floor))
        for (i in floor.indices) add(RoomSurface(MRUKLabel.WALL_FACE, listOf(floor[i], floor[(i + 1) % floor.size])))
        fun box(label: MRUKLabel, x: Float, z: Float, width: Float, depth: Float) {
            add(RoomSurface(label, listOf(MapPoint(x, z), MapPoint(x + width, z),
                MapPoint(x + width, z + depth), MapPoint(x, z + depth))))
        }
        box(MRUKLabel.COUCH, .2f, 1.2f, .88f, 2.15f)
        box(MRUKLabel.TABLE, 1.8f, 1.55f, .9f, 1.55f)
        box(MRUKLabel.STORAGE, 4.2f, 3.35f, 1.8f, .50f)
        box(MRUKLabel.PLANT, .35f, .28f, .57f, .57f)
    }
    return RoomScanState("Sample room · simulation", plan = RoomPlan(surfaces, MapPoint(3.8f, 1.20f), MapPoint(-.6f, .8f)))
}

class RoomScanTest {
    @Test fun transformedBoxesProduceTrueFootprints() {
        val min = Vector3(-1f, 0f, -.25f)
        val max = Vector3(1f, .9f, .25f)
        val world = Pose(Vector3(3f, 2f, 4f), Quaternion.fromEuler(0f, 90f, 0f))
        val points = footprint(world, min, max)
        assertEquals(4, points.size)
        assertEquals(2.75f, points.minOf { it.x }, .001f)
        assertEquals(3.25f, points.maxOf { it.x }, .001f)
        assertEquals(3f, points.minOf { it.z }, .001f)
        assertEquals(5f, points.maxOf { it.z }, .001f)
    }

    @Test fun noSyntheticMapOnLoadFailure() {
        val empty = RoomScanState()
        assertNull(empty.plan)
        assertFalse(empty.busy)
        assertTrue(loadMessage(MRUKLoadDeviceResult.ERROR_NO_ROOMS_FOUND).contains("Scan room"))
        assertTrue(loadMessage(MRUKLoadDeviceResult.ERROR_PERMISSION_INSUFFICIENT).contains("access"))
        assertTrue(loadMessage(MRUKLoadDeviceResult.ERROR_TOO_DARK).contains("light"))
    }
}
