package com.sal7one.common_jni.speech

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Backpressure behavior of the backends that decode utterances off the capture
 * lane. The processor must never fail the session for being behind: capture keeps
 * accepting, the oldest pending audio is dropped and reported, and the newest
 * audio is still transcribed in capture order.
 */
class SpeechBacklogTest {
    private abstract class BaseDriver : SpeechDriver {
        var accepted = 0L
        val destroyed = AtomicInteger()
        override fun probeRuntime(backend: String, acceleration: String) = error("Not used")
        override fun create(config: String) = error("Not used")
        override fun reset(handle: Long) { accepted = 0 }
        override fun destroy(handle: Long) { destroyed.incrementAndGet() }
        override fun executionInfo(handle: Long) = "CPU"
        protected fun events(texts: List<String>): JSONArray {
            val events = JSONArray()
            texts.forEach { text ->
                events.put(JSONObject().put("utteranceId", ++utterance).put("revision", 1)
                    .put("text", text).put("language", "en").put("final", true).put("audioEndSamples", accepted))
            }
            return events
        }
        protected fun document(events: JSONArray, backlog: JSONObject? = null): String {
            val j = JSONObject().put("events", events).put("acceptedSamples", accepted)
            if (backlog != null) j.put("backlogPendingSamples", backlog.optLong("pending"))
                .put("backlogDroppedSamples", backlog.optLong("dropped"))
                .put("backlogDecodedSamples", backlog.optLong("decoded"))
                .put("backlogInferenceNanos", backlog.optLong("inferenceNanos"))
                .put("decodeFailures", backlog.optLong("failures"))
                .put("lastDecodeError", backlog.optString("error"))
            return j.toString()
        }
        private var utterance = 0L
    }

    /** First push blocks, as a synchronous offline decode used to. */
    private class BlockingDriver : BaseDriver() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        override fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS)) { "Test driver was never released" }
            accepted = sampleOffset + byteCount / 2
            return document(events(emptyList()))
        }
        override fun finish(handle: Long) = document(events(emptyList()))
    }

    private class OrderedDriver : BaseDriver() {
        override fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String {
            accepted = sampleOffset + byteCount / 2
            return document(events(listOf("final-$accepted")),
                JSONObject().put("decoded", accepted).put("inferenceNanos", accepted * 1000))
        }
        override fun finish(handle: Long) = document(events(emptyList()))
    }

    private class FailingDecodeDriver : BaseDriver() {
        var pushes = 0
        var failures = 0L
        override fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String {
            accepted = sampleOffset + byteCount / 2
            val failed = ++pushes == 1
            if (failed) failures++
            // Native stats are cumulative for the session, including the last error.
            return document(
                events(if (failed) emptyList() else listOf("after-failure")),
                JSONObject().put("failures", failures)
                    .put("error", if (failures > 0) "fixture decoder failure" else "")
                    .put("decoded", accepted),
            )
        }
        override fun finish(handle: Long) = document(events(emptyList()))
    }

    private fun processor(driver: SpeechDriver, cap: Int = 16_000) =
        LiveSpeechProcessor(SpeechSession(driver, 1, SpeechProfile.COHERE_TRANSCRIBE_2_NANO), maxQueuedSamples = cap)

    @Test fun slowDecodeNeverBlocksCaptureAndDropsOldestAudio() = runBlocking {
        val driver = BlockingDriver()
        val processor = processor(driver)
        try {
            assertTrue(processor.tryAccept(ShortArray(1_600)))
            assertTrue(driver.entered.await(5, TimeUnit.SECONDS))
            val started = System.nanoTime()
            repeat(80) { assertTrue("frame $it rejected", processor.tryAccept(ShortArray(1_600))) }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue("capture blocked for ${elapsedMs}ms on a slow decode", elapsedMs < 2_000)
            assertEquals(SpeechProcessorState.Running, processor.state.value)
            val snapshot = processor.snapshot()
            assertTrue("dropped audio was not reported", snapshot.droppedSamples > 0)
            assertTrue("backlog exceeded its cap: ${snapshot.pendingSamples}", snapshot.pendingSamples <= 16_000)
        } finally {
            driver.release.countDown()
            processor.close()
        }
        assertEquals(1, driver.destroyed.get())
    }

    @Test fun everyUtteranceIsDeliveredOnceInCaptureOrder() = runBlocking {
        val driver = OrderedDriver()
        // 20 x 100 ms frames fit: this test is about ordering, not dropping.
        val processor = processor(driver, cap = 64_000)
        val received = mutableListOf<String>()
        try {
            repeat(20) { assertTrue(processor.tryAccept(ShortArray(1_600))) }
            processor.finish()
            withTimeout(10_000) {
                while (processor.state.value == SpeechProcessorState.Running) {
                    received += processor.snapshot().finals.map { it.text }
                    delay(5)
                }
            }
            received += processor.snapshot().finals.map { it.text }
            assertEquals(SpeechProcessorState.Finished, processor.state.value)
            assertEquals(20, received.size)
            assertEquals(received.sortedBy { it.substringAfterLast('-').toLong() }, received)
            assertEquals(received.toSet().size, received.size)
            assertNotNull(processor.snapshot().realTimeFactor)
        } finally { processor.close() }
        assertEquals(1, driver.destroyed.get())
    }

    @Test fun finalsStayOrderedWhenTheQueueDropsAudio() = runBlocking {
        val driver = OrderedDriver()
        val processor = processor(driver) // 1 s cap: 32 x 100 ms frames must drop the oldest
        try {
            repeat(32) { assertTrue(processor.tryAccept(ShortArray(1_600))) }
            processor.finish()
            withTimeout(10_000) { while (processor.state.value == SpeechProcessorState.Running) delay(5) }
            assertEquals(SpeechProcessorState.Finished, processor.state.value)
            val snapshot = processor.snapshot()
            assertTrue("expected dropped audio", snapshot.droppedSamples > 0)
            val ends = snapshot.finals.map { it.audioEndSamples }
            assertEquals(ends.sorted(), ends)
            assertEquals(ends.toSet().size, ends.size)
        } finally { processor.close() }
        assertEquals(1, driver.destroyed.get())
    }

    @Test fun decodeFailureIsReportedAndTheStreamContinues() = runBlocking {
        val driver = FailingDecodeDriver()
        val processor = processor(driver)
        try {
            repeat(3) { assertTrue(processor.tryAccept(ShortArray(1_600))) }
            processor.finish()
            withTimeout(10_000) { while (processor.state.value == SpeechProcessorState.Running) delay(5) }
            assertEquals(SpeechProcessorState.Finished, processor.state.value)
            val snapshot = processor.snapshot()
            assertEquals(1L, snapshot.decodeFailures)
            assertEquals("fixture decoder failure", snapshot.lastDecodeError)
            assertEquals(listOf("after-failure", "after-failure"), snapshot.finals.map { it.text })
        } finally { processor.close() }
        assertEquals(1, driver.destroyed.get())
    }
}
