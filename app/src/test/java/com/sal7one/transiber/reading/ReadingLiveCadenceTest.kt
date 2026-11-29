package com.sal7one.transiber.reading

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingLiveCadenceTest {
    @Test fun newFrameStartsImmediatelyAndBurstUsesOnlyTheLatestOwnedFrame() = runTest {
        val events = Channel<Unit>(Channel.CONFLATED)
        val samples = mutableListOf<Pair<Long, Int>>()
        var latest = 0
        var visible = true
        backgroundScope.launch {
            paceLiveFrames(events, { testScheduler.currentTime }, { 90 }, { visible }) {
                samples += testScheduler.currentTime to latest
            }
        }
        latest = 1
        events.trySend(Unit)
        runCurrent()
        assertEquals(listOf(0L to 1), samples)
        for (frame in 2..20) {
            advanceTimeBy(1)
            latest = frame
            events.trySend(Unit)
        }
        advanceTimeBy(71)
        runCurrent()
        assertEquals(listOf(0L to 1, 90L to 20), samples)
        visible = false
        advanceTimeBy(90)
        runCurrent()
        assertEquals(2, samples.size)
        visible = true
        latest = 21
        events.trySend(Unit)
        runCurrent()
        assertEquals(180L to 21, samples.last())
    }
}
