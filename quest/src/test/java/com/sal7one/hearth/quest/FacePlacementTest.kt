package com.sal7one.hearth.quest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FacePlacementTest {
    @Test fun raysUseFocalLengthPrincipalPointAndTheStreamCrop() {
        val k = FaceProjection(1280, 1280, floatArrayOf(800f, 800f, 640f, 640f, 0f))
        assertEquals(0f, k.ray(320f, 240f).y, .0001f)
        assertEquals(.4f, k.ray(480f, 240f).x, .0001f)
        assertEquals(.6f, k.ray(320f, 0f).y, .0001f)
        val offset = FaceProjection(1280, 960, floatArrayOf(800f, 600f, 630f, 470f, 20f))
        assertEquals(-.0125f, offset.ray(315f, 385f).x, .0001f)
        assertTrue(runCatching { FaceProjection(100, 100, FloatArray(5)) }.isFailure)
    }

    @Test fun twoStableObservationsAcquireOneTargetAndAmbiguityHidesItImmediately() {
        val filter = FaceTracker()
        val center = Point2(0f, 0f)
        assertNull(filter.observe(0, center, .3f, false))
        assertNull(filter.observe(100, center, .9f, false))
        val stable = requireNotNull(filter.observe(260, Point2(.04f, 0f), .9f, false))
        assertEquals(.02f, stable.x, .001f)
        assertEquals(FaceState.FOLLOWING, filter.state)
        assertNull(filter.observe(420, center, .8f, true))
        assertEquals(FaceState.AMBIGUOUS, filter.state)
        assertNull(filter.observe(580, center, .8f, false))
        assertNull(filter.observe(740, Point2(.4f, 0f), .8f, false))
        assertEquals(FaceState.SEARCHING, filter.state)
        assertTrue(filter.stale(1200))
        assertNull(filter.observe(1200, Point2(.4f, 0f), .8f, false))
    }

    @Test fun captionClearsEyesAndFixedControlsOrFallsBack() {
        val filter = FaceTracker()
        val eyes = Point2(0f, 0f)
        val menu = Point2(0f, -.34f)
        val text = requireNotNull(filter.caption(eyes, menu, 1.1f))
        assertTrue(text.y + .085f < eyes.y - .15f)
        assertTrue(abs(text.x - menu.x) > .512f * 1.1f + .28f)
        assertNull(filter.caption(eyes, menu, 2f))
        assertTrue(requireNotNull(filter.caption(Point2(1f, 0f), null, 0f)).x < 1f)
    }

    @Test fun allSizesLeaveRoomForTheSubtitleAndRetainEyeClearance() {
        val anchor = Point2(0f, 0f)
        val controls = Point2(0f, -.34f)
        for (desk in PanelSize.entries) for (face in PanelSize.entries) {
            val sizes = PanelSizes(desk = desk, face = face)
            val text = requireNotNull(FaceTracker().caption(anchor, controls, 1.1f, sizes))
            val innerEdge = abs(text.x) - face.factor * .28f
            assertTrue(innerEdge > .512f * desk.factor * 1.1f + .039f)
            assertEquals(anchor.y - .215f, text.y + .085f * face.factor, .001f)
        }
    }
}
