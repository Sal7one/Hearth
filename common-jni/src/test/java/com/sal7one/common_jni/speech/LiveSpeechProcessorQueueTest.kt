package com.sal7one.common_jni.speech

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LiveSpeechProcessorQueueTest {
    /** Holds a decode so later frames accumulate in the capture queue. */
    private class BlockingDriver(private val blockOnPush: Int = 1) : SpeechDriver {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pushes = AtomicInteger()
        val destroyed = CountDownLatch(1)
        private var accepted = 0L

        override fun probeRuntime(backend: String, acceleration: String) = "{}"
        override fun create(config: String) = 1L
        override fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String? {
            if (pushes.incrementAndGet() == blockOnPush) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "test release timed out" }
            }
            accepted += byteCount / 2
            val final = JSONObject().put("text", "frame ${buffer.getShort(byteOffset)}")
                .put("utteranceId", sampleOffset).put("revision", 1).put("language", "en")
                .put("final", true).put("audioEndSamples", accepted)
            return JSONObject().put("acceptedSamples", accepted).put("events", JSONArray().put(final)).toString()
        }
        override fun finish(handle: Long) =
            JSONObject().put("acceptedSamples", accepted).put("events", JSONArray()).toString()
        override fun reset(handle: Long) { accepted = 0 }
        override fun destroy(handle: Long) = destroyed.countDown()
        override fun executionInfo(handle: Long) = "CPU"
    }

    @Test fun processorAcceptsBothBoundsAndRejectsValuesOutsideThem() = runBlocking {
        for (bound in listOf(320, 256_000)) {
            val session = SpeechSession(BlockingDriver(), 1, SpeechProfile.MOONSHINE_TINY_EN)
            LiveSpeechProcessor(session, maxQueuedSamples = bound).close()
        }

        for (bad in listOf(319, 256_001)) {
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

    @Test fun defaultFourSecondBurstFitsWhileTheFirstDecodeIsBlocked() = runBlocking {
        val driver = BlockingDriver()
        val session = SpeechSession(driver, 1, SpeechProfile.MOONSHINE_TINY_EN)
        val processor = LiveSpeechProcessor(session, maxQueuedSamples = 80_000)
        try {
            val read = ShortArray(800)
            assertTrue(processor.tryAccept(read))
            assertTrue(driver.entered.await(5, TimeUnit.SECONDS))
            repeat(80) { frame ->
                assertTrue("read ${frame + 1} during the blocked decode was rejected", processor.tryAccept(read))
            }
            assertEquals(64_800, processor.snapshot().pendingSamples)
            driver.release.countDown()
            processor.finish()
            assertEquals(SpeechProcessorState.Finished, withTimeout(5_000) {
                processor.state.first { it != SpeechProcessorState.Running }
            })
            val snapshot = processor.snapshot()
            assertEquals(64_800L, snapshot.submittedSamples)
            assertEquals(64_800L, snapshot.processedSamples)
            assertEquals(0, snapshot.pendingSamples)
            assertEquals((800L..64_800L step 800).toList(), snapshot.finals.map { it.audioEndSamples })
            assertTrue(processor.snapshot().finals.isEmpty())
        } finally {
            driver.release.countDown()
            processor.close()
        }
    }

    @Test fun overflowReportsPendingLimitAndRejectedReadWithOrWithoutPriorDecodes() = runBlocking {
        for (completedReads in 0..1) {
            val driver = BlockingDriver(blockOnPush = completedReads + 1)
            val session = SpeechSession(driver, 1, SpeechProfile.TINYASR_EN_FA)
            val processor = LiveSpeechProcessor(session, maxQueuedSamples = 48_000)
            try {
                val read = ShortArray(800)
                repeat(completedReads + 1) { assertTrue(processor.tryAccept(read)) }
                assertTrue(driver.entered.await(5, TimeUnit.SECONDS))
                repeat(59) { assertTrue(processor.tryAccept(read)) }

                assertFalse(processor.tryAccept(read))
                val snapshot = processor.snapshot()
                assertEquals(48_000, snapshot.pendingSamples)
                assertEquals(48_000L + completedReads * 800L, snapshot.submittedSamples)
                assertEquals(completedReads * 800L, snapshot.processedSamples)
                assertEquals(completedReads, snapshot.finals.size)
                val failure = snapshot.state as SpeechProcessorState.Failed
                assertEquals("Speech inference cannot keep up. 48000 samples are pending, and the next 800 samples " +
                    "would exceed the 48000-sample limit.", failure.error.message)

                driver.release.countDown()
                assertTrue(driver.destroyed.await(5, TimeUnit.SECONDS))
                assertEquals(completedReads + 1, driver.pushes.get())
                assertTrue(processor.snapshot().finals.isEmpty())
            } finally {
                driver.release.countDown()
                processor.close()
            }
        }
    }

    @Test fun resetDropsQueuedAudioAndLateFinalBeforeStartingAtOffsetZero() = runBlocking {
        val driver = BlockingDriver()
        val session = SpeechSession(driver, 1, SpeechProfile.MOONSHINE_TINY_EN)
        val processor = LiveSpeechProcessor(session, maxQueuedSamples = 80_000)
        try {
            assertTrue(processor.tryAccept(ShortArray(800) { 1 }))
            assertTrue(driver.entered.await(5, TimeUnit.SECONDS))
            assertTrue(processor.tryAccept(ShortArray(800) { 2 }))
            assertTrue(processor.tryAccept(ShortArray(800) { 3 }))
            assertEquals(2_400, processor.snapshot().pendingSamples)

            val reset = async(start = CoroutineStart.UNDISPATCHED) { processor.reset() }
            assertFalse(reset.isCompleted)
            assertFalse(processor.tryAccept(ShortArray(800) { 4 }))
            driver.release.countDown()
            withTimeout(5_000) { reset.await() }

            val cleared = processor.snapshot()
            assertEquals(1, driver.pushes.get())
            assertEquals(0, cleared.pendingSamples)
            assertEquals(0L, cleared.submittedSamples)
            assertEquals(0L, cleared.processedSamples)
            assertTrue(cleared.finals.isEmpty())
            assertTrue(processor.tryAccept(ShortArray(800) { 5 }))
            processor.finish()
            assertEquals(SpeechProcessorState.Finished, withTimeout(5_000) {
                processor.state.first { it != SpeechProcessorState.Running }
            })
            val final = processor.snapshot().finals.single()
            assertEquals("frame 5", final.text)
            assertEquals(800L, final.audioEndSamples)
            assertEquals(2, driver.pushes.get())
            assertTrue(processor.snapshot().finals.isEmpty())
        } finally {
            driver.release.countDown()
            processor.close()
        }
    }
}
