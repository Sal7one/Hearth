package com.sal7one.transiber.reading

import org.junit.Assert.*
import org.junit.Test

class ReadingTimingTest {
    @Test fun completedReadWaitsForItsVisibleDrawAndKeepsSeparateMilestones() {
        val timing = ReadingTiming()
        timing.begin(ReadingTiming.Mode.TAP, 10)
        timing.captured(30)
        timing.worker(31, 40)
        timing.expectDraw()
        timing.finish(ReadingTiming.Outcome.COMPLETE)
        // A caption from the other drawing window cannot satisfy the page sample.
        timing.drawn(live = true, now = 110)
        assertTrue(timing.samples().isEmpty())
        timing.drawn(live = false, now = 120)
        timing.drawn(live = false, now = 200)
        assertEquals(ReadingTiming.Sample(ReadingTiming.Mode.TAP, ReadingTiming.Outcome.COMPLETE,
            20, 31, 40, 110), timing.samples().single())
    }

    @Test fun interruptionAndHiddenOutputDoNotCountAsSuccessfulDraws() {
        val timing = ReadingTiming()
        timing.begin(ReadingTiming.Mode.LIVE, 10)
        timing.expectDraw()
        timing.discard(liveOnly = true)
        timing.drawn(live = true, now = 30)
        timing.begin(ReadingTiming.Mode.PAGE, 90)
        timing.captured(100)
        timing.worker(33, 40)
        timing.finish(ReadingTiming.Outcome.COMPLETE)
        assertEquals(listOf(ReadingTiming.Outcome.SUPERSEDED, ReadingTiming.Outcome.NO_DRAW), timing.samples().map { it.outcome })
        assertTrue(timing.samples().all { it.firstDrawMs == null })
    }

    @Test fun nextLiveCaptureDoesNotStealThePreviousCaptionDraw() {
        val timing = ReadingTiming()
        timing.begin(ReadingTiming.Mode.LIVE, 10)
        timing.expectDraw()
        timing.finish(ReadingTiming.Outcome.COMPLETE)
        timing.begin(ReadingTiming.Mode.LIVE, 50)
        timing.captured(53)
        timing.drawn(live = true, now = 65)
        timing.expectDraw()
        timing.drawn(live = true, now = 90)
        timing.finish(ReadingTiming.Outcome.COMPLETE)
        assertEquals(listOf(55L, 40L), timing.samples().map { it.firstDrawMs })
        assertEquals(listOf(null, 3L), timing.samples().map { it.captureMs })
    }

    @Test fun percentilesUseTheActualTailAndRecentWindowIsBounded() {
        val timing = ReadingTiming()
        repeat(75) { index ->
            timing.begin(ReadingTiming.Mode.LIVE, 1)
            timing.captured(2)
            timing.expectDraw()
            timing.drawn(live = true, now = index.toLong() + 2)
            timing.finish(ReadingTiming.Outcome.COMPLETE)
        }
        assertEquals(60, timing.samples().size)
        assertEquals(ReadingTiming.Distribution(60, 45, 72), ReadingTiming.distribution(timing.samples().mapNotNull { it.firstDrawMs }))
        timing.reset()
        assertTrue(timing.samples().isEmpty())
        assertNull(ReadingTiming.distribution(emptyList()))
    }
}
