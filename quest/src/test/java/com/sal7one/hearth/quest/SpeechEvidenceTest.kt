package com.sal7one.hearth.quest

import org.junit.Assert.*
import org.junit.Test

class SpeechEvidenceTest {
    private val seats = listOf(SeatRay(0, Point2(-.3f, .1f)), SeatRay(1, Point2(.3f, .1f)))
    @Test fun requiresAnActiveUtteranceAndClearVisibleMotion() {
        fun run(begin: Boolean, moving: Set<Int>, end: Long): Int? {
            val evidence = SpeechEvidence()
            if (begin) evidence.begin()
            repeat(5) { i -> evidence.observe(200L * i, seats.map {
                Mouth(it.eyes, if (it.index in moving && i % 2 == 0) .31f else .12f)
            }, seats) }
            return evidence.finish(end)
        }
        assertEquals(1, run(true, setOf(1), 900))
        assertNull(run(false, setOf(1), 900))
        assertNull(run(true, setOf(0, 1), 900))
        assertNull(run(true, setOf(1), 1600))
        assertNull(run(true, emptySet(), 900))
    }

    @Test fun compareMouthRegionToItsSurroundings() {
        val pixels = IntArray(640 * 480) { 200 }
        assertEquals(0f, mouthContrast(pixels, 300f, 200f, 40f)!!, .001f)
        for (x in 290..310) for (y in 235..241) pixels[y * 640 + x] = 20
        assertTrue(mouthContrast(pixels, 300f, 200f, 40f)!! > .1f)
        assertNull(mouthContrast(pixels, 10f, 100f, 40f))
    }
}
