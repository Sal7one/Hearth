package com.sal7one.transiber.byok

import com.sal7one.common_jni.model.AudioChunk
import com.sal7one.common_jni.model.SttConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class RemoteWhisperEngineTest {
    private fun chunk(ms: Int, level: Short = 1_000) =
        AudioChunk(ShortArray(ms * 16) { level }, 16_000, 0, ms.toLong())

    private fun fixture(block: suspend (RemoteWhisperEngine, MockWebServer) -> Unit) = runBlocking {
        MockWebServer().use { server ->
            val engine = RemoteWhisperEngine("", server.loopbackUrl("/v1").toString(), "fixture")
            try {
                val start = engine.initialize("", SttConfig.forStreaming())
                if (ByokPolicy.FEATURE_BYOK) {
                    start.getOrThrow()
                    block(engine, server)
                } else {
                    assertTrue(start.isFailure)
                    assertTrue(engine.pushAudioChunk(chunk(250)).isFailure)
                    engine.onCaptureEnded()
                    assertFalse(engine.awaitingEndOfAudio)
                    assertEquals(0, server.requestCount)
                }
            } finally { engine.release() }
        }
    }

    @Test fun endFlushesShortSpeechOnceAndWaitsForFinalDelivery() = fixture { engine, server ->
        server.enqueue(MockResponse().setBody("""{"text":"last words"}"""))
        engine.pushAudioChunk(chunk(300)).getOrThrow()
        assertEquals(0, server.requestCount)
        engine.onCaptureEnded()
        engine.onCaptureEnded()
        assertTrue(engine.pushAudioChunk(chunk(100)).isFailure)
        withTimeout(5_000) { engine.awaitChange() }
        assertTrue(engine.awaitingEndOfAudio)
        assertEquals(listOf("last words"), engine.takeFinals())
        withTimeout(5_000) { while (engine.awaitingEndOfAudio) delay(5) }
        assertTrue(engine.takeFinals().isEmpty())
        assertEquals(1, server.requestCount)
    }

    @Test fun bufferedTailDoesNotDisplaceQueuedUtterances() = fixture { engine, server ->
        engine.pushAudioChunk(chunk(4_000)).getOrThrow()
        // Hold the first response until both queue slots and the final short buffer are occupied.
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        repeat(2) { engine.pushAudioChunk(chunk(4_000)).getOrThrow() }
        engine.pushAudioChunk(chunk(250)).getOrThrow()
        engine.onCaptureEnded()
        val lines = listOf("first", "second", "third", "tail")
        lines.forEach { server.enqueue(MockResponse().setBody("""{"text":"$it"}""")) }
        val result = withTimeout(5_000) { engine.finalize().getOrThrow() }
        assertEquals(lines.joinToString(" "), result.fullText)
        assertEquals(lines, engine.takeFinals())
        assertFalse(engine.awaitingEndOfAudio)
        assertEquals(4, server.requestCount)
    }

    @Test fun cancelNeverSubmitsTheBufferedTail() = fixture { engine, server ->
        engine.pushAudioChunk(chunk(200)).getOrThrow()
        engine.cancelInput()
        engine.onCaptureEnded()
        assertFalse(engine.awaitingEndOfAudio)
        assertTrue(engine.takeFinals().isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test fun resetAndSilenceDoNotTriggerAnUpload() = fixture { engine, server ->
        engine.pushAudioChunk(chunk(200)).getOrThrow()
        engine.reset().getOrThrow()
        engine.pushAudioChunk(chunk(200, 0)).getOrThrow()
        engine.onCaptureEnded()
        withTimeout(5_000) { while (engine.awaitingEndOfAudio) delay(5) }
        assertEquals(0, server.requestCount)
    }

    @Test fun endingKeepsTheProviderFailureAvailableToThePoller() = fixture { engine, server ->
        server.enqueue(MockResponse().setResponseCode(429))
        engine.pushAudioChunk(chunk(200)).getOrThrow()
        engine.onCaptureEnded()
        withTimeout(5_000) { engine.awaitChange() }
        assertTrue(engine.awaitingEndOfAudio)
        assertTrue(engine.takeLastErrorForUi().orEmpty().contains("429"))
        assertNull(engine.takeLastErrorForUi())
        withTimeout(5_000) { while (engine.awaitingEndOfAudio) delay(5) }
        assertTrue(engine.takeFinals().isEmpty())
    }
}
