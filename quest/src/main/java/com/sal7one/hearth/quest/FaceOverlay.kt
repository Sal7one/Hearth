package com.sal7one.hearth.quest

import android.content.Context
import android.os.SystemClock
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Panel
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import com.meta.spatial.toolkit.getAbsoluteTransform
import kotlin.math.abs

/** A noninteractive second copy of the subtitle. Primary controls never follow a person. */
internal class FaceOverlay(
    context: Context,
    panelId: Int,
    private val controls: Entity,
    private var sizes: PanelSizes,
    private val observe: (Long, Pose, List<Mouth>) -> Unit,
    private val onState: (FaceState) -> Unit,
) : AutoCloseable {
    private val panel = Entity.create(
        Panel(panelId, MeshCollision.NoCollision), Transform(), sizes.face.component(), Visible(false),
    )
    private val camera = QuestFaceCamera(context, ::sight, ::unavailable)
    private val tracker = FaceTracker()
    private val samples = ArrayDeque<Pair<Long, Pose>>(48)
    private var lastFrame = SystemClock.elapsedRealtime()
    private var state = FaceState.OFF
    private var visible = false

    fun start() {
        update(FaceState.SEARCHING)
        camera.start()
    }

    fun resize(next: PanelSizes) {
        if (sizes.desk == next.desk && sizes.face == next.face) return
        if (sizes.face != next.face) panel.setComponent(next.face.component())
        sizes = next
        if (state != FaceState.UNAVAILABLE) {
            tracker.reset()
            update(FaceState.SEARCHING)
        }
    }

    fun tick(viewer: Pose?, hasText: Boolean) {
        if (state == FaceState.UNAVAILABLE) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastFrame > 4_000) return unavailable()
        if (viewer == null) {
            samples.clear()
            tracker.reset()
            update(FaceState.SEARCHING)
            return
        }
        if (samples.size == 48) samples.removeFirst()
        samples.addLast(now to viewer.copy())
        if (state == FaceState.FOLLOWING && tracker.stale(now)) {
            tracker.reset()
            update(FaceState.SEARCHING)
        }
        if (hasText && state == FaceState.FOLLOWING && !visible) {
            panel.setComponent(Visible(true))
            visible = true
        } else if (!hasText) hide()
    }

    private fun sight(frame: Sight) {
        val now = SystemClock.elapsedRealtime()
        lastFrame = now
        val matched = samples.minByOrNull { abs(it.first - frame.timeMs) }
        if (matched == null || now - frame.timeMs !in 0..300 || abs(matched.first - frame.timeMs) > 35) {
            tracker.reset()
            return update(FaceState.SEARCHING)
        }
        // Without a camera clock comparable to elapsedRealtime, only use an acquisition-time
        // approximation while the head was steady throughout the preceding capture interval.
        val head = matched.second
        val unsteady = !frame.realtime && (samples.first().first > frame.timeMs - 100 ||
            samples.any { it.first >= frame.timeMs - 100 && !head.isApproximatelyEqual(it.second, .03f, 2.5f) })
        if (unsteady || !head.isApproximatelyEqual(samples.last().second, .10f, 8f)) {
            tracker.reset()
            return update(FaceState.SEARCHING)
        }
        val depth = 1.65f
        observe(frame.timeMs, head, frame.mouths.mapNotNull { mouth ->
            val d = frame.camera.q * Vector3(mouth.ray.x, mouth.ray.y, 1f)
            if (d.z <= .35f) return@mapNotNull null
            val point = frame.camera.t + d * ((depth - frame.camera.t.z) / d.z)
            Mouth(Point2(point.x / depth, point.y / depth), mouth.openness)
        })
        val point = frame.ray?.let {
            val direction = frame.camera.q * Vector3(it.x, it.y, 1f)
            if (direction.z <= .35f) return@let null
            val p = frame.camera.t + direction * ((depth - frame.camera.t.z) / direction.z)
            Point2(p.x, p.y)
        }
        val eyes = tracker.observe(frame.timeMs, point, frame.confidence, frame.multiple)
            ?: return update(tracker.state)
        val menu = head.inverse() * getAbsoluteTransform(controls).t
        val scale = if (menu.z > .20f) depth / menu.z else 0f
        val projected = if (scale > 0f) Point2(menu.x * scale, menu.y * scale) else null
        val target = tracker.caption(eyes, projected, scale, sizes)
        if (target == null) {
            tracker.reset()
            return update(FaceState.SEARCHING)
        }
        val position = head * Vector3(target.x, target.y, depth)
        panel.setComponent(Transform(Pose(position, Quaternion.lookRotation(position - head.t))))
        update(FaceState.FOLLOWING)
    }

    private fun update(next: FaceState) {
        if (next != FaceState.FOLLOWING) hide()
        if (next == state) return
        state = next
        onState(next)
    }

    fun hide() {
        if (visible) panel.setComponent(Visible(false))
        visible = false
    }

    private fun unavailable() {
        camera.close()
        samples.clear()
        tracker.reset()
        update(FaceState.UNAVAILABLE)
    }

    override fun close() {
        camera.close()
        samples.clear()
        panel.destroy()
    }
}
