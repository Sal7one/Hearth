package com.sal7one.transiber.benchmark

import com.sal7one.hearth.tts.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BenchmarkVoiceProbeTest {
    @Test fun measuresGeneratedDurationWithoutPlaybackAndClosesTheRealSdkReader() = runBlocking {
        val engine = FixtureEngine()
        val reader = ArticleReader(engine)
        try {
            val measurement = BenchmarkVoiceProbe.measure(reader, "Hello", "en", "fixture")
            assertEquals(30.0, measurement.audioMs, .0001)
            assertTrue(measurement.firstAudioMs >= 0)
        } finally { reader.closeAndJoin() }
        assertTrue(engine.closed)
    }

    @Test fun emptyOrSilentOutputDoesNotBecomeSuccessfulSpeedResult() = runBlocking {
        for (silent in listOf(false, true)) {
            val reader = ArticleReader(FixtureEngine(empty = !silent, silent = silent))
            try {
                try { BenchmarkVoiceProbe.measure(reader, "Hello", "en", "fixture"); fail("Expected failed audio") }
                catch (error: IllegalStateException) { assertTrue(error.message.orEmpty(), "audio" in error.message.orEmpty() || "PCM" in error.message.orEmpty()) }
            } finally { reader.closeAndJoin() }
        }
    }

    @Test fun cancellationStopsSynthesisBeforeTheNextEngineCanStart() = runBlocking {
        val engine = FixtureEngine(blockUntilCancelled = true)
        val reader = ArticleReader(engine)
        val task = launch(Dispatchers.Default) { BenchmarkVoiceProbe.measure(reader, "Hello", "en", "fixture") }
        withTimeout(5000) { while (engine.frames == 0) yield() }
        task.cancelAndJoin()
        reader.closeAndJoin()
        assertTrue(engine.cancelled)
        assertTrue(engine.closed)
    }

    private class FixtureEngine(val empty: Boolean = false, val silent: Boolean = false, val blockUntilCancelled: Boolean = false) : SpeechEngine {
        private val stop = CountDownLatch(1)
        override val id = "fixture"
        override val voices = listOf(SpeechVoice("fixture", "Fixture", setOf("en")))
        @Volatile var frames = 0
        @Volatile var cancelled = false
        @Volatile var closed = false
        override fun synthesize(text: String, language: String, voice: SpeechVoice, options: SpeechOptions,
            cancellation: SpeechCancellation, emit: (PcmAudio) -> Unit) {
            if (empty) return
            cancellation.throwIfCancelled()
            emit(PcmAudio(FloatArray(441) { if (silent) 0f else .1f }, 44100))
            frames++
            if (blockUntilCancelled) {
                // Simulate native inference between callbacks. A loop emitting frames can stop
                // on a closed channel before the reader needs to call engine.cancel().
                check(stop.await(5, TimeUnit.SECONDS)) { "Reader did not cancel active inference" }
                cancellation.throwIfCancelled()
            } else {
                emit(PcmAudio(FloatArray(882) { if (silent) 0f else .1f }, 44100))
            }
        }
        override fun cancel() { cancelled = true; stop.countDown() }
        override fun close() { closed = true }
    }
}
