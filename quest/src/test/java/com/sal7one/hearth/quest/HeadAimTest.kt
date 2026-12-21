package com.sal7one.hearth.quest

import androidx.compose.ui.geometry.Offset
import com.meta.spatial.core.Vector3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeadAimTest {
    @Test fun centreAndOffAxisHitsUseTheScaledDeskAndComposeOrigin() {
        val forward = Vector3(0f, 0f, 1f)
        val eye = Vector3(0f, 0f, -1.5f)
        for (size in PanelSize.entries) {
            assertEquals(Offset(.5f, .5f), aimOnDesk(eye, forward, size))
            val corner = Vector3(.256f * size.factor, .148f * size.factor, 1.5f)
            val point = requireNotNull(aimOnDesk(eye, corner, size))
            assertEquals(.75f, point.x, .0001f)
            assertEquals(.25f, point.y, .0001f)
        }
        assertNull(aimOnDesk(forward, forward, PanelSize.Regular))
        assertNull(aimOnDesk(eye, eye, PanelSize.Regular))
        assertNull(aimOnDesk(eye, Vector3(1f, 0f, 1f), PanelSize.Regular))
        assertNull(aimOnDesk(eye, Vector3(Float.NaN, 0f, 1f), PanelSize.Regular))
    }

    @Test fun mustEnterTargetDeliberatelyAndReleaseBeforeAnotherAction() {
        val hold = HeadHold()
        fun frame(time: Int, inside: Boolean?) = hold.sample(time.toLong(), inside)
        for (t in 0..3000 step 100) assertEquals(0f, frame(t, true))
        frame(3100, false)
        for (t in 3200..5100 step 100) assertEquals((t - 3200) / 2000f, frame(t, true))
        assertEquals(1f, frame(5200, true))
        for (t in 5300..8000 step 100) assertEquals(0f, frame(t, true))
    }

    @Test fun lookingAwayTrackingLossOrAStallCancelsTheHold() {
        val hold = HeadHold()
        hold.sample(0, false)
        for (t in 100L..1900L step 100L) hold.sample(t, true)
        assertEquals(0f, hold.sample(2000, false))
        assertEquals(0f, hold.sample(2100, true))
        assertEquals(.05f, hold.sample(2200, true))
        assertEquals(0f, hold.sample(2300, null))
        assertEquals(0f, hold.sample(2400, true))
        hold.sample(2500, false)
        hold.sample(2600, true)
        assertEquals(0f, hold.sample(4700, true))
        assertEquals(0f, hold.sample(4800, true))
    }
}
