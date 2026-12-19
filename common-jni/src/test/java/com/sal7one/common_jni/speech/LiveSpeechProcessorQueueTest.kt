package com.sal7one.common_jni.speech

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LiveSpeechProcessorQueueTest {
    /** Holds the first offline decode so later frames accumulate in the capture queue. */
    private class BlockingDriver : SpeechDriver {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pushes = AtomicInteger()
        var accepted = 0L

        override fun probeRuntime(backend: String, acceleration: String) = "{}"
        override fun create(config: String) = 1L
        override fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String? {
            if (pushes.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "test release timed out" }
            }
            accepted += byteCount / 2
            return JSONObject().put("acceptedSamples", accepted).put("events", JSONArray()).toString()
        }
        override fun finish(handle: Long) =
            JSONObject().put("acceptedSamples", accepted).put("events", JSONArray()).toString()
        override fun reset(handle: Long) { accepted = 0 }
        override fun destroy(handle: Long) = Unit
        override fun executionInfo(handle: Long) = "CPU"
    }

    @Test fun processorAcceptsTheRaisedCeilingAndRejectsValuesOutsideIt() = runBlocking {
        val maxSession = SpeechSession(BlockingDriver(), 1, SpeechProfile.MOONSHINE_TINY_EN)
        val processor = LiveSpeechProcessor(maxSession, maxQueuedSamples = 480_000)
        processor.close()

        for (bad in listOf(319, 480_001)) {
            val session = SpeechSession(BlockingDriver(), 1, SpeechProfile.MOONSHINE_TINY_EN)
            try {
                assertThrows(IllegalArgumentException::class.java) {
                    LiveSpeechProcessor(session, maxQueuedSamples = bad)
                }
            } finally {
                session.close()
            }
        }
    }

    @Test fun defaultFourSecondWindowFitsInTheRaisedCaptureBudget() = runBlocking {
        val driver = BlockingDriver()
        val session = SpeechSession(driver, 1, SpeechProfile.MOONSHINE_TINY_EN)
        val processor = LiveSpeechProcessor(session, maxQueuedSamples = 256_000)
        try {
            assertTrue(processor.tryAccept(ShortArray(16_000)))
            assertTrue(driver.entered.await(5, TimeUnit.SECONDS))
            // The worker holds the first 1 s frame; three more complete the default 4 s window.
            repeat(3) { frame ->
                assertTrue("frame ${frame + 2} of a default 4 s window was rejected",
                    processor.tryAccept(ShortArray(16_000)))
            }
            driver.release.countDown()
            withTimeout(5_000) {
                while (processor.snapshot().processedSamples < 64_000) delay(10)
            }
            val snapshot = processor.snapshot()
            assertEquals(SpeechProcessorState.Running, snapshot.state)
            assertEquals(64_000, snapshot.submittedSamples)
            assertEquals(64_000, snapshot.processedSamples)
            assertEquals(0, snapshot.pendingSamples)
        } finally {
            driver.release.countDown()
            processor.close()
        }
    }
}
