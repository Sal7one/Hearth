package com.sal7one.hearth.core.vision

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RelativeReadingAreaTest {
    @Test fun cropRetainsItsPositionWhenTheFrameScales() {
        val original = OcrRect(23, 377, 562, 81)
        val area = assertNotNull(RelativeReadingArea.fromPixels(original, 640, 480))
        assertEquals(original, area.pixels(640, 480))
        assertEquals(OcrRect(46, 754, 1124, 162), area.pixels(1280, 960))
        assertNull(area.pixels(32, 32))
    }

    @Test fun rejectsInvalidEdgesAndPixelBounds() {
        assertNull(RelativeReadingArea.fromFractions(0f, Float.NaN, 1f, 1f))
        assertNull(RelativeReadingArea.fromFractions(.6f, 0f, .4f, 1f))
        assertNull(RelativeReadingArea.fromPixels(OcrRect(23, 0, 640, 40), 640, 480))
        val edge = assertNotNull(RelativeReadingArea.fromPixels(OcrRect(632, 472, 8, 8), 640, 480))
        assertEquals(OcrRect(632, 472, 8, 8), edge.pixels(640, 480))
    }
}
