package com.sal7one.transiber.ocr

import com.sal7one.common_jni.ocr.OcrLine
import com.sal7one.hearth.core.vision.OcrText
import org.junit.Assert.*
import org.junit.Test

class LiveSubtitleOcrTest {
    private val first = OcrLine(10, 20, 160, 36, "Wait", 0.95f)
    private val second = first.copy(y = 80, text = "Please")
    private fun frame(vararg bands: IntRange) = IntArray(1280 * 160) { index ->
        val x = index % 1280
        if (bands.any { index / 1280 in it } && x in 100..950 && x % 15 < 6) 0xffffff else 0x606060
    }

    @Test fun onlyLargeDistinctTextBandsQualifyForTheSmallerDetector() {
        fun chosen(vararg bands: IntRange): List<Int> {
            val calls = mutableListOf<Int>()
            LiveSubtitleOcr.read(frame(*bands), 1280, 160, { true }) {
                calls += it
                listOf(first, second)
            }
            return calls
        }
        assertEquals(listOf(640), chosen(20..55, 80..115))
        assertEquals(listOf(640), chosen(20..55))
        assertEquals(listOf(960), chosen(10..27))
        assertEquals(listOf(960), chosen(10..45, 90..108))
        assertEquals(listOf(960), chosen(0..159))
        assertEquals(listOf(960), chosen())
    }

    @Test fun missingRowsOrLowConfidenceRetryAtFullSizeUnlessTheCaptureIsObsolete() {
        val pixels = frame(20..55, 80..115)
        for (quick in listOf(emptyList(), listOf(first), listOf(first, second.copy(confidence = .60f)))) {
            val calls = mutableListOf<Int>()
            val result = LiveSubtitleOcr.read(pixels, 1280, 160, { true }) {
                calls += it
                if (it == 640) quick else listOf(first, second)
            }
            assertEquals(listOf(640, 960), calls)
            assertEquals(listOf(first, second), result)
        }
        assertTrue(LiveSubtitleOcr.read(pixels, 1280, 160, { false }) {
            assertEquals(640, it)
            listOf(first)
        }.isEmpty())
    }

    @Test fun reassemblesVisualWordsBeforeArabicOrderingAndTheEightLineLimit() {
        val fragments = (0 until 9).map { index ->
            val x = index % 5 * 90
            OcrLine(x, if (index < 5) 14 + index % 3 else 70, 78, 40, "w$index", .96f)
        }
        val rows = LiveSubtitleOcr.rows(fragments.reversed())
        assertEquals(listOf("w0 w1 w2 w3 w4", "w5 w6 w7 w8"), rows.map { it.text })
        assertEquals(438, rows.first().width)
        assertEquals(42, rows.first().height)
        val arabic = LiveSubtitleOcr.rows(listOf(first.copy(x = 180, text = "رظتنا"), first.copy(text = "ةراشإلا")))
        assertEquals("انتظر الإشارة", OcrText.logical(arabic.single().text, true))
    }

    @Test fun arabicClockRetryRequiresACompleteIndependentReadAndCurrentPixels() {
        val line = OcrLine(8, 4, 260, 60, "ةعاسلا", .99f)
        val pixels = IntArray(300 * 80) { index ->
            val x = index % 300 - line.x
            val y = index / 300 - line.y
            val ink = when (x) {
                in 10..29, in 44..62, in 68..87, in 109..210 -> y in 12..45
                in 34..39 -> y in 20..25 || y in 33..38
                else -> false
            }
            if (ink) 0xffffff else 0x555555
        }
        fun recover(value: String, confidence: Float) =
            ArabicSubtitleTime.recover(line, pixels, 300, { true }) { _, width, height ->
                assertEquals(98, width)
                assertEquals(60, height)
                listOf(line.copy(text = value, confidence = confidence))
            }
        assertEquals("الساعة 9:30", OcrText.logical(recover("9:30", .99f).text, true))
        for (bad in listOf("9:3", "93:0", "9:65", "3:30 pm", "19:30")) assertEquals(line, recover(bad, .99f))
        assertEquals(line, recover("9:30", .70f))
        assertEquals(line, ArabicSubtitleTime.recover(line, pixels, 300, { false }) { _, _, _ -> error("stale") })
        val present = line.copy(text = "9:30 ةعاسلا")
        assertEquals(present, ArabicSubtitleTime.recover(present, pixels, 300, { true }) { _, _, _ -> error("duplicate") })
        assertEquals(line, ArabicSubtitleTime.recover(line, IntArray(300 * 80), 300, { true }) { _, _, _ -> error("blank") })
    }

    @Test fun doesNotMergeDistantSignsOverlappingBoxesOrSeparateRows() {
        for (other in listOf(first.copy(x = 300), first.copy(x = 80), second)) {
            assertEquals(listOf(first, other), LiveSubtitleOcr.rows(listOf(first, other)))
        }
    }
}
