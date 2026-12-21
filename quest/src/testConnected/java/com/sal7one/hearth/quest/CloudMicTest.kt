package com.sal7one.hearth.quest

import com.sal7one.common_jni.audio.PcmWave
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class CloudMicTest {
    private val frame = 320

    // Synthesized, amplitude-modulated PCM. No device, recorded speech or network access.
    private fun voice(frames: Int, varied: Boolean = true) = ShortArray(frames * frame) { i ->
        val gain = if (varied && i / frame % 8 < 4) 1200 else 4700
        (gain * sin(2 * PI * 250 * i / 16000)).toInt().toShort()
    }

    private fun clips(audio: ShortArray): List<ByteArray> {
        val collector = CloudPhrases()
        val result = mutableListOf<ByteArray>()
        val pcm = ByteBuffer.allocateDirect(2 * audio.size).order(ByteOrder.nativeOrder())
        pcm.asShortBuffer().put(audio)
        // AudioRecord is allowed to return a partial read. Split across analysis frames.
        for (i in audio.indices step 857) {
            collector.push(pcm, i * 2, minOf(857, audio.size - i) * 2) { result.add(it) }
        }
        return result
    }

    @Test fun silenceDcBriefBumpsSteadyTonesAndHissDoNotProduceRequests() {
        val random = Random(41)
        assertTrue(clips(ShortArray(16_000 * 8)).isEmpty())
        assertTrue(clips(ShortArray(16_000 * 8) { 16_000 }).isEmpty())
        assertTrue(clips(voice(4) + ShortArray(16_000)).isEmpty())
        assertTrue(clips(voice(650, varied = false)).isEmpty())
        assertTrue(clips(ShortArray(16_000 * 8) { random.nextInt(-6000, 6000).toShort() }).isEmpty())
    }

    @Test fun eachPauseFinishesOneClipWithPreRollAndTrimmedTrailingSilence() {
        val speech = voice(22)
        val result = clips(ShortArray(32 * frame) + speech + ShortArray(48 * frame) + speech + ShortArray(32 * frame))
        assertEquals(2, result.size)
        for (clip in result) {
            val wave = PcmWave.decode(clip)
            assertEquals(16_000, wave.sampleRate)
            assertArrayEquals(ShortArray(9 * frame) + speech + ShortArray(5 * frame), wave.samples)
        }
    }

    @Test fun sixSecondChunksAreContiguousAndNeverUploadAnUnfinishedTail() {
        val speech = voice(611)
        val result = clips(speech)
        assertEquals(2, result.size)
        result.forEachIndexed { i, wav ->
            assertEquals(192_044, wav.size)
            assertArrayEquals(speech.copyOfRange(96_000 * i, 96_000 * (i + 1)), PcmWave.decode(wav).samples)
        }
    }

    @Test fun oneInFlightOneQueuedAndNoLateTextAfterStop() = runBlocking {
        val resume = CompletableDeferred<Unit>()
        var calls = 0
        val uploads = CloudUploads({
            calls++
            withContext(NonCancellable) { resume.await() }
            "late reply"
        }, { 1L })
        val active = byteArrayOf(1)
        val waiting = byteArrayOf(2)
        val rejected = byteArrayOf(3)
        uploads.submit(active)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { uploads.run { fail("Late reply was delivered") } }
        try {
            uploads.submit(waiting)
            assertThrows(ServiceFailure::class.java) { uploads.submit(rejected) }
        } finally {
            job.cancel()
            uploads.close()
            resume.complete(Unit)
            job.join()
        }
        assertEquals(1, calls)
        for (audio in listOf(active, waiting, rejected)) assertArrayEquals(byteArrayOf(0), audio)
    }

    @Test fun expiredClipIsNeverSentAndUnknownExceptionsStayPrivate() {
        var now = 0L
        fun failure(request: suspend (ByteArray) -> String, wait: Long = 0): String? {
            val queue = CloudUploads(request) { now }
            queue.submit(byteArrayOf(4))
            now += wait
            return assertThrows(ServiceFailure::class.java) {
                runBlocking { queue.run { fail("Unexpected text") } }
            }.message
        }
        assertTrue(failure({ error("must not upload") }, 8_001)!!.contains("timed out"))
        assertFalse(failure({ error("secret endpoint") })!!.contains("secret"))
        assertEquals("Invalid key.", failure({ throw ServiceFailure("Invalid key.") }))
    }
}
