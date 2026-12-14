package com.sal7one.transiber.reading

import com.sal7one.common_jni.ocr.OcrLine
import com.sal7one.transiber.ocr.PixelCrop
import com.sal7one.transiber.ocr.TranslatedOcrBox
import org.junit.Assert.*
import org.junit.Test

class ReadingLiveTextTest {
    private val area = PixelCrop(20, 100, 200, 180)
    private val upper = OcrLine(10, 10, 100, 18, "First subtitle", 1f)
    private val lower = OcrLine(10, 40, 100, 18, "Second subtitle", 1f)
    private fun scene(background: Int, upperShift: Int = 0): (Int, Int) -> Int = { x, y ->
        val rx = x - area.left
        val ry = y - area.top
        val inUpper = ry in upper.y until upper.y + upper.height && (rx + upperShift) % 13 in 0..3
        val inLower = ry in lower.y until lower.y + lower.height && rx % 13 in 0..3
        if (inUpper || inLower) 0xffffff else background
    }
    private fun capture(read: (Int, Int) -> Int) = ReadingLiveText.Capture(area, 240, 300,
        IntArray(area.width * area.height) { index -> read(area.left + index % area.width, area.top + index / area.width) }, 0)

    @Test fun videoBackgroundKeepsSteadyLettersAndLateResultsCannotResurrectAChangedLine() {
        val live = ReadingLiveText()
        val start = scene(0x565656)
        val image = capture(start)
        val old = listOf(TranslatedOcrBox(upper, "السطر الأول"), TranslatedOcrBox(lower, "السطر الثاني"))
        live.publish(image, old, start)
        assertEquals("السطر الأول\nالسطر الثاني", live.text)

        val movingBackground = scene(0x909090)
        assertFalse(live.prune(movingBackground))
        val newTopLine = scene(0x909090, upperShift = 6)
        assertTrue(live.prune(newTopLine))
        assertEquals("السطر الثاني", live.text)
        live.publish(image, old, newTopLine)
        assertEquals("السطر الثاني", live.text)
        live.publish(capture(newTopLine), listOf(TranslatedOcrBox(upper.copy(text = "New subtitle"), "سطر جديد")), newTopLine)
        assertEquals("سطر جديد\nالسطر الثاني", live.text)
    }

    @Test fun capturePolicySkipsIdenticalOrRecentlyReadMotionAndRechecksSubtleChanges() {
        val live = ReadingLiveText()
        val start = scene(0x565656)
        val initial = requireNotNull(ReadingLiveText.signature(area, start))
        val moving = requireNotNull(ReadingLiveText.signature(area, scene(0x909090)))
        assertTrue(live.needsRead(initial, 0, false))
        live.accepted(initial, 0)
        live.publish(capture(start), listOf(TranslatedOcrBox(upper, "Translated")), start)
        assertFalse(live.needsRead(moving, 180, false))
        assertTrue(live.needsRead(moving, 700, false))
        assertFalse(live.needsRead(initial, 2_499, false))
        assertTrue(live.needsRead(initial, 2_500, false))
        assertTrue(live.needsRead(moving, 180, true))
        assertNull(ReadingLiveText.signature(area) { _, _ -> 0xff000000.toInt() })
    }

    @Test fun aSecondLineDuringVideoMotionDoesNotWaitForThePeriodicRescan() {
        val live = ReadingLiveText()
        val first = scene(0x565656)
        val start: (Int, Int) -> Int = { x, y -> if (y >= area.top + lower.y) 0x565656 else first(x, y) }
        live.accepted(requireNotNull(ReadingLiveText.signature(area, start)), 0)
        live.publish(capture(start), listOf(TranslatedOcrBox(upper, "First")), start)
        val second = scene(0x909090)
        assertFalse(live.prune(second))
        assertTrue(live.needsRead(requireNotNull(ReadingLiveText.signature(area, second)), 90, false))
        val cursor: (Int, Int) -> Int = { x, y ->
            if (x in 60..66 && y in 156..166) 0xffffff else start(x, y)
        }
        assertFalse(live.needsRead(requireNotNull(ReadingLiveText.signature(area, cursor)), 90, false))
    }

    @Test fun captionPlacementStaysOutsideTheSourceInBothOrientations() {
        val landscape = PixelCrop(160, 760, 1440, 860)
        val top = requireNotNull(liveSubtitlePlacement(landscape, 1600, 900, 16, 90))
        assertTrue(top.bottom < landscape.top)
        val portrait = PixelCrop(80, 80, 710, 180)
        val bottom = requireNotNull(liveSubtitlePlacement(portrait, 720, 1600, 16, 90))
        assertTrue(bottom.top > portrait.bottom)
        assertNull(liveSubtitlePlacement(PixelCrop(0, 0, 720, 1600), 720, 1600, 16, 90))
    }
}
