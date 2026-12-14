package com.sal7one.hearth.core.vision

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SubtitlePixelsTest {
    private val area = OcrRect(0, 0, 48, 16)

    @Test fun movingHighlightsCanPassBehindUnchangedLettersButCannotReplaceThem() {
        for (ink in listOf(0xffffff, 0)) {
            val reference = SubtitlePixels(area) { x, _ -> if (x % 4 == 0) ink else 0x666666 }
            assertTrue(reference.matches { x, _ -> if (x % 4 == 0 || x == 11) ink else 0x999999 })
            assertFalse(reference.matches { x, _ -> if (x % 4 == 1) ink else 0x999999 })
            assertFalse(reference.matches { _, _ -> ink })
        }
    }

    @Test fun thinSubtitleDisappearingFromAnOtherwiseStillFrameInvalidatesItsTranslation() {
        val reference = SubtitlePixels(area) { x, _ -> if (x % 16 == 0) 0xffffff else 0x444444 }
        assertFalse(reference.matches { _, _ -> 0x444444 })
        assertTrue(reference.matches { x, _ -> if (x % 16 == 0) 0xfefefe else 0x474747 })
    }
}
