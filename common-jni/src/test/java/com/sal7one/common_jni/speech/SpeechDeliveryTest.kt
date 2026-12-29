package com.sal7one.common_jni.speech

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/** Result availability is event-driven; timed metric refreshes never consume finals. */
class SpeechDeliveryTest {
    private class Driver(var text: String? = "final") : SpeechDriver {
        @Volatile var accepted = 0L
        var id = 0L
        val destroyed = AtomicInteger()
        var isFinal = true
        var beforePush: () -> Unit = {}
        val suppressedOffsets = mutableListOf<Long>()
        override fun probeRuntime(backend: String, acceleration: String) = error("Not used")
        override fun create(config: String) = error("Not used")
        private fun update(value: String?): String {
            val events = JSONArray()
            if (value != null) events.put(JSONObject().put("utteranceId", ++id).put("revision", 1)
                .put("text", value).put("language", "en").put("final", isFinal).put("audioEndSamples", accepted))
            return JSONObject().put("events", events).put("acceptedSamples", accepted).toString()
        }
        override fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String {
            beforePush()
            accepted += byteCount / 2
            return update(text)
        }
        override fun pushWithoutDraft(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String {
            suppressedOffsets += sampleOffset
            return push(handle, buffer, byteOffset, byteCount, sampleOffset)
        }
        override fun finish(handle: Long) = update(null)
        override fun reset(handle: Long) { accepted = 0 }
        override fun destroy(handle: Long) { destroyed.incrementAndGet() }
    }
    private fun processor(driver: Driver) = LiveSpeechProcessor(
        SpeechSession(driver, 1, SpeechProfile.PHONON_2))

    @Test fun parakeetPreviewsRequireEnoughRoomForAFinal() {
        assertFalse(SpeechProfile.PARAKEET_110M.supportsParakeetDrafts(1200))
        assertTrue(SpeechProfile.PARAKEET_110M.supportsParakeetDrafts(2000))
        assertFalse(SpeechProfile.PARAKEET_UNIFIED_EN.supportsParakeetDrafts(2000))
        assertTrue(SpeechProfile.PARAKEET_UNIFIED_EN.supportsParakeetDrafts(4000))
        assertFalse(SpeechProfile.TSTT_PARAKEET_110M.supportsParakeetDrafts(12000))
    }

    @Test fun aRetractedParakeetDraftLeavesNoHistoryOrStaleText() = runBlocking {
        val driver = Driver("maybe").apply { isFinal = false }
        val processor = LiveSpeechProcessor(SpeechSession(driver, 1, SpeechProfile.PARAKEET_110M))
        try {
            val before = processor.snapshot()
            assertTrue(processor.tryAccept(ShortArray(320)))
            withTimeout(5000) { processor.awaitChange(before.revision) }
            val proposed = processor.snapshot()
            assertEquals("maybe", proposed.partial?.text)
            assertTrue(proposed.finals.isEmpty())
            driver.text = ""
            driver.isFinal = true
            assertTrue(processor.tryAccept(ShortArray(320)))
            withTimeout(5000) { processor.awaitChange(proposed.revision) }
            val cleared = processor.snapshot()
            assertNull(cleared.partial)
            assertTrue(cleared.finals.isEmpty())
        } finally { processor.close() }
    }

    @Test fun parakeetDraftToggleKeepsAudioAndDropsStaleInFlightText() = runBlocking {
        val driver = Driver("first").apply { isFinal = false }
        val processor = LiveSpeechProcessor(SpeechSession(driver, 1, SpeechProfile.PARAKEET_110M))
        val resume = java.util.concurrent.CountDownLatch(1)
        suspend fun feed(): SpeechProcessorSnapshot {
            val previous = processor.snapshot()
            assertTrue(processor.tryAccept(ShortArray(320)))
            withTimeout(5000) { processor.awaitChange(previous.revision) }
            return processor.snapshot()
        }
        try {
            assertEquals("first", feed().partial?.text)
            processor.setParakeetDraftsEnabled(false)
            assertNull(processor.snapshot().partial)
            assertNull(feed().partial)
            assertEquals(listOf(320L), driver.suppressedOffsets)
            processor.setParakeetDraftsEnabled(true)
            val entered = CompletableDeferred<Unit>()
            driver.beforePush = {
                entered.complete(Unit)
                check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
            }
            val stale = async { feed() }
            withTimeout(5000) { entered.await() }
            processor.setParakeetDraftsEnabled(false)
            processor.setParakeetDraftsEnabled(true)
            resume.countDown()
            assertNull(stale.await().partial)
            driver.text = "second"
            assertEquals("second", feed().partial?.text)
            processor.setParakeetDraftsEnabled(false)
            driver.isFinal = true
            driver.text = "second confirmed"
            val confirmed = feed()
            assertEquals("second confirmed", confirmed.finals.single().text)
            assertEquals(1600L, confirmed.processedSamples)
            assertNull(confirmed.partial)
        } finally { resume.countDown(); processor.close() }
    }

    @Test fun backlogSuppressesSpeculationOnlyAndDeliversAllAudio() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = java.util.concurrent.CountDownLatch(1)
        val driver = Driver().apply {
            beforePush = {
                entered.complete(Unit)
                check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
            }
        }
        val processor = LiveSpeechProcessor(SpeechSession(driver, 1, SpeechProfile.PARAKEET_110M), 48_000)
        try {
            assertTrue(processor.tryAccept(ShortArray(320)))
            withTimeout(5000) { entered.await() }
            assertTrue(processor.tryAccept(ShortArray(320)))
            assertTrue(processor.tryAccept(ShortArray(3200)))
            resume.countDown()
            withTimeout(5000) {
                while (processor.state.value == SpeechProcessorState.Running && driver.accepted < 3840) delay(1)
            }
            processor.finish()
            withTimeout(5000) { while (processor.state.value == SpeechProcessorState.Running) yield() }
            val results = processor.snapshot()
            assertEquals(3840L, results.processedSamples)
            assertEquals(listOf(320L), driver.suppressedOffsets)
            assertEquals(listOf(320L, 640L, 3840L), results.finals.map { it.audioEndSamples })
        } finally { resume.countDown(); processor.close() }
    }

    @Test fun firstCompletedResultWakesAnAlreadyWaitingConsumerWithoutAnotherAudioFrame() = runBlocking {
        val driver = Driver()
        val processor = processor(driver)
        try {
            val initial = processor.snapshot()
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { processor.awaitChange(initial.revision) }
            assertFalse(waiting.isCompleted)
            assertTrue(processor.tryAccept(shortArrayOf(1)))
            withTimeout(5000) { waiting.await() }
            val ready = processor.snapshot()
            assertTrue(ready.revision > initial.revision)
            assertEquals(listOf("final"), ready.finals.map { it.text })
            assertTrue(processor.snapshot().finals.isEmpty())
        } finally { processor.close() }
        assertEquals(1, driver.destroyed.get())
    }

    @Test fun cancelledNotificationWaitCannotRemoveFinalText() = runBlocking {
        val processor = processor(Driver())
        try {
            val initial = processor.snapshot()
            val notified = CompletableDeferred<Unit>()
            val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
                processor.awaitChange(initial.revision)
                notified.complete(Unit)
                awaitCancellation() // Metric-refresh timeout / consumer replacement.
            }
            processor.tryAccept(shortArrayOf(1))
            withTimeout(5000) { notified.await() }
            waiter.cancelAndJoin()
            assertEquals(listOf("final"), processor.snapshot().finals.map { it.text })
        } finally { processor.close() }
    }

    @Test fun conflatedWakeupsRetainEveryDistinctFinalIncludingRepeatedText() = runBlocking {
        val processor = processor(Driver())
        try {
            val initial = processor.snapshot()
            processor.tryAccept(shortArrayOf(1))
            processor.tryAccept(shortArrayOf(2))
            processor.finish()
            withTimeout(5000) { while (processor.state.value == SpeechProcessorState.Running) yield() }
            processor.awaitChange(initial.revision)
            val ready = processor.snapshot()
            assertEquals(listOf("final", "final"), ready.finals.map { it.text })
            assertEquals(2, ready.finals.map { it.utteranceId }.toSet().size)
            assertEquals(SpeechProcessorState.Finished, ready.state)
            assertTrue(processor.snapshot().finals.isEmpty())
        } finally { processor.close() }
    }

    @Test fun emptyAudioUpdatesDoNotWakeTextConsumerButCompletionDoes() = runBlocking {
        val processor = processor(Driver(null))
        try {
            val initial = processor.snapshot()
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { processor.awaitChange(initial.revision) }
            processor.tryAccept(shortArrayOf(0))
            withTimeout(5000) { while (processor.snapshot().processedSamples == 0L) yield() }
            assertFalse(waiting.isCompleted)
            processor.finish()
            withTimeout(5000) { waiting.await() }
            assertEquals(SpeechProcessorState.Finished, processor.snapshot().state)
        } finally { processor.close() }
    }

    @Test fun failureAndCloseWakeConsumersWithoutWaitingForPollingTimeout() = runBlocking {
        val failed = processor(Driver())
        try {
            val before = failed.snapshot()
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { failed.awaitChange(before.revision) }
            assertFalse(failed.tryAccept(shortArrayOf()))
            withTimeout(5000) { waiting.await() }
            assertTrue(failed.snapshot().state is SpeechProcessorState.Failed)
        } finally { failed.close() }
        val closed = processor(Driver())
        val before = closed.snapshot()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { closed.awaitChange(before.revision) }
        closed.close()
        withTimeout(5000) { waiting.await() }
        assertEquals(SpeechProcessorState.Closed, closed.snapshot().state)
    }

    @Test fun completedFinalSurvivesALaterFailureBeforeTheConsumerDrainsIt() = runBlocking {
        val processor = processor(Driver())
        try {
            val before = processor.snapshot()
            assertTrue(processor.tryAccept(shortArrayOf(1)))
            withTimeout(5000) { processor.awaitChange(before.revision) }
            assertFalse(processor.tryAccept(shortArrayOf()))
            val failed = processor.snapshot()
            assertTrue(failed.state is SpeechProcessorState.Failed)
            assertEquals(listOf("final"), failed.finals.map { it.text })
            assertNull(failed.partial)
            assertTrue(processor.snapshot().finals.isEmpty())
        } finally { processor.close() }
    }

    @Test fun realTimeFactorReflectsRecentLoadWindowInsteadOfCumulativeAverage() = runBlocking {
        val driver = Driver(null)
        val processor = LiveSpeechProcessor(SpeechSession(driver, 1, SpeechProfile.PHONON_2), maxQueuedSamples = 48_000)
        try {
            // Warm up with 20 seconds of fast audio so cumulative RTF is near 0.
            repeat(20) { index ->
                assertTrue(processor.tryAccept(ShortArray(16_000)))
                val targetSamples = (index + 1L) * 16_000L
                withTimeout(5000) {
                    while (processor.snapshot().processedSamples < targetSamples) delay(2)
                }
            }
            val warmRtf = checkNotNull(processor.snapshot().realTimeFactor)
            assertTrue("Expected fast warm RTF, got $warmRtf", warmRtf < 0.2)

            // Sustain CPU load over the recent 3 seconds of audio (800 ms compute per 1 s audio => ~0.80x).
            driver.beforePush = { java.util.concurrent.locks.LockSupport.parkNanos(800_000_000L) }
            repeat(3) {
                assertTrue(processor.tryAccept(ShortArray(16_000)))
                val targetSamples = (21L + it) * 16_000L
                withTimeout(5000) {
                    while (processor.snapshot().processedSamples < targetSamples) delay(20)
                }
            }
            val loadedRtf = checkNotNull(processor.snapshot().realTimeFactor)
            assertTrue("Expected rolling RTF >= 0.7 under sustained load, got $loadedRtf", loadedRtf >= 0.7)

            // Recover with 3 seconds of fast audio.
            driver.beforePush = {}
            repeat(3) { index ->
                assertTrue(processor.tryAccept(ShortArray(16_000)))
                val targetSamples = (24L + index) * 16_000L
                withTimeout(5000) {
                    while (processor.snapshot().processedSamples < targetSamples) delay(2)
                }
            }
            val recoveredRtf = checkNotNull(processor.snapshot().realTimeFactor)
            assertTrue("Expected rolling RTF to recover below 0.2, got $recoveredRtf", recoveredRtf < 0.2)
        } finally { processor.close() }
    }
}
