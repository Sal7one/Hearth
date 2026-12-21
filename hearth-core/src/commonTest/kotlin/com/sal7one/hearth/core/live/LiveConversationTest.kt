package com.sal7one.hearth.core.live

import com.sal7one.hearth.core.HearthPipeline
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LiveConversationTest {
    @Test fun onlyFinalsTranslateAndEachReplyRevisesItsOwnTurn() = runTest {
        val requests = mutableListOf<String>()
        val live = LiveConversation(this, "es", { testScheduler.currentTime }) {
            requests += it
            delay(100)
            "Hola"
        }
        assertEquals("es", live.state.value.ready?.target)
        live.partial("hel")
        live.partial("hello")
        runCurrent()
        assertTrue(requests.isEmpty())
        live.finish(" hello ")
        advanceTimeBy(30)
        live.partial("the")
        advanceUntilIdle()
        val turns = live.state.value.turns.values.toList()
        assertEquals(listOf("hello"), requests)
        assertEquals(2, turns.size)
        assertEquals(4L, turns.first().caption.revision)
        assertTrue(turns.first().caption.settled)
        assertEquals("Hola", turns.first().caption.segment.translation)
        assertEquals(100L, turns.first().translatedAtMs)
        assertFalse(turns.last().caption.segment.final)
        live.discardPartial()
        assertEquals(turns.first(), live.state.value.turns.values.single())
        live.finish("hello")
        advanceUntilIdle()
        assertEquals(listOf("hello", "hello"), requests)
        assertEquals(2, live.state.value.turns.size)
    }

    @Test fun staleWorkExpiresAndTheNextTurnStillTranslates() = runTest {
        val calls = mutableListOf<String>()
        val live = LiveConversation(this, "es", { testScheduler.currentTime }) {
            calls += it
            if (it == "slow") awaitCancellation()
            "Bien"
        }
        live.finish("slow")
        live.finish("expired in queue")
        advanceUntilIdle()
        assertEquals(4_000L, testScheduler.currentTime)
        assertEquals(listOf("slow"), calls)
        assertEquals("timeout", live.state.value.lastError?.code)
        assertTrue(live.state.value.turns.values.all { it.caption.settled })
        live.finish("ok")
        advanceUntilIdle()
        assertEquals("Bien", live.state.value.turns.values.last().caption.segment.translation)
        assertNull(live.state.value.lastError)
    }

    @Test fun backlogKeepsNewerFinalsWithoutReorderingOrLosingSource() = runTest {
        val ready = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val live = LiveConversation(this, "es", { testScheduler.currentTime }) {
            calls += it
            ready.await()
            "es-$it"
        }
        live.finish("A")
        runCurrent()
        listOf("B", "C", "D").forEach(live::finish)
        assertEquals("backlog", live.state.value.lastError?.code)
        assertEquals(listOf("A"), calls)
        ready.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("A", "C", "D"), calls)
        val lines = live.state.value.turns.values.map { it.caption }
        assertTrue(lines.all { it.settled })
        assertEquals(listOf("A", "B", "C", "D"), lines.map { it.segment.original })
        assertEquals(listOf("es-A", null, "es-C", "es-D"), lines.map { it.segment.translation })
    }

    @Test fun failuresKeepOriginalsAndOnlySafeProviderReasonsAreShown() = runTest {
        val live = LiveConversation(this, "es", { testScheduler.currentTime }) {
            when (it) {
                "unknown" -> null
                "provider" -> throw LiveTranslationFailure("Service returned HTTP 429.")
                else -> error("raw provider body")
            }
        }
        live.finish("unknown")
        runCurrent()
        assertEquals("no_match", live.state.value.lastError?.code)
        live.finish("provider")
        runCurrent()
        assertEquals("Service returned HTTP 429.", live.state.value.lastError?.reason)
        live.finish("unexpected")
        runCurrent()
        assertFalse(live.state.value.lastError!!.reason.contains("raw provider body"))
        assertFalse(live.state.value.stopped)
        assertEquals(3, live.state.value.turns.size)
        assertTrue(live.state.value.turns.values.all { it.caption.settled && it.caption.segment.translation == null })
    }

    @Test fun stopDropsQueuedRequestsAndIgnoresLateCallbacks() = runTest {
        val requests = mutableListOf<String>()
        val live = LiveConversation(this, "es", { testScheduler.currentTime }) {
            requests += it
            withContext(NonCancellable) { delay(300) }
            "late"
        }
        live.finish("one")
        live.finish("two")
        runCurrent()
        live.stop()
        live.partial("ignored")
        live.finish("ignored")
        advanceUntilIdle()
        assertEquals(listOf("one"), requests)
        assertTrue(live.state.value.stopped)
        assertTrue(live.state.value.turns.isEmpty())
        assertNull(live.state.value.lastError)
    }

    @Test fun rollingWindowSurvivesBothSessionLimits() = runTest {
        val live = LiveConversation(this, "es", { testScheduler.currentTime }) { "sí" }
        val count = HearthPipeline.MAX_SEGMENTS + 5
        val phrase = "word ".repeat(HearthPipeline.MAX_SESSION_TEXT / count / 5 + 1)
        repeat(count) {
            live.finish(phrase + it)
            runCurrent()
        }
        assertFalse(live.state.value.stopped)
        assertEquals(4, live.state.value.turns.size)
        val latest = live.state.value.turns.values.last().caption.segment
        assertEquals(phrase + (count - 1), latest.original)
        assertEquals("sí", latest.translation)
    }
}
