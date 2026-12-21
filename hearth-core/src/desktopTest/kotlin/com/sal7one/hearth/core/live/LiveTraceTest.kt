package com.sal7one.hearth.core.live

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTraceTest {
    private val trace = File("../docs/handoff/quest-3/session.jsonl")

    @Test fun englishArabicHandoverTrace() {
        var state = LivePresentation("demo")
        val spoken = mutableListOf<String>()
        val labels = mutableListOf<String>()
        for (line in trace.readLines()) {
            val (atMs, event) = parseLiveTraceLine(line)
            if (atMs == 2200L) state = state.select(LiveSelection("word-1", 1))
            val result = state.reduce(event, atMs, readAloud = true)
            assertNull(result.replayAfter)
            result.readAloud?.let { spoken += it.segment.id }
            if (result.state.label != state.label) result.state.label?.let { labels += it.translation }
            if (atMs == 1320L || atMs == 4950L) assertEquals(state, result.state)
            state = result.state
            when (atMs) {
                1070L -> assertNull(state.turns.getValue("t1").caption.segment.translation)
                3090L -> {
                    assertEquals("t1", state.playing?.turn)
                    assertEquals("على الرف.", state.turns.getValue("t2").caption.segment.translation)
                }
                3650L -> {
                    assertNull(state.playing)
                    assertNull(state.closedReason)
                    assertEquals("busy", state.lastError?.code)
                }
            }
        }
        assertEquals(listOf("t1", "t2"), spoken)
        assertEquals(listOf("كوب"), labels)
        assertEquals(12L, state.watermark)
        assertEquals("aborted", state.closedReason)
        assertEquals(listOf("Where is the cup?", "On the shelf."), state.turns.values.map { it.caption.segment.original })
        val first = state.turns.getValue("t1")
        assertEquals("أين الكوب؟", first.caption.segment.translation)
        assertEquals(460L, first.partialAtMs)
        assertEquals(1070L, first.finalAtMs)
        assertEquals(1310L, first.translatedAtMs)
    }

    @Test fun replayFreezesBetweenEventsAndKeepsOnlyTheSelectedSuggestion() = runTest {
        var loads = 0
        val replay = LiveReplay(this, { loads++; trace.readLines() }, StandardTestDispatcher(testScheduler)) { currentTime }
        val state = replay.state
        replay.start()
        advanceTimeBy(1200)
        replay.pause()
        val paused = state.value
        assertTrue(paused.paused)
        assertFalse(paused.running)
        assertEquals(3L, paused.presentation.watermark)
        advanceTimeBy(10_000)
        assertEquals(paused, state.value)
        replay.resume()
        advanceTimeBy(110)
        assertEquals(3L, state.value.presentation.watermark)
        runCurrent()
        assertEquals(4L, state.value.presentation.watermark)
        advanceUntilIdle()
        assertEquals(1, loads)
        assertEquals(14_950L, currentTime)
        assertTrue(state.value.finished)
        assertFalse(state.value.running)
        assertEquals("كوب", state.value.suggestion?.translation)
        assertEquals(12L, state.value.presentation.watermark)
        assertEquals(2, state.value.presentation.turns.size)
        assertNull(state.value.error)

        replay.start()
        assertTrue(state.value.presentation.turns.isEmpty())
        assertNull(state.value.suggestion)
        advanceTimeBy(2500)
        assertNotNull(state.value.suggestion)
        replay.stop()
        replay.resume()
        advanceUntilIdle()
        assertEquals(ReplayState(), state.value)
    }

    @Test fun invalidTraceStopsWithoutLeavingTextOrAnActiveTimer() = runTest {
        val replay = LiveReplay(this, { trace.readLines().take(4) }, StandardTestDispatcher(testScheduler)) { currentTime }
        replay.start()
        advanceUntilIdle()
        assertNotNull(replay.state.value.error)
        assertFalse(replay.state.value.running)
        assertTrue(replay.state.value.presentation.turns.isEmpty())
        replay.stop()
        assertEquals(ReplayState(), replay.state.value)
    }
}
