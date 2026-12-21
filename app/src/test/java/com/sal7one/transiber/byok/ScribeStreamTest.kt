package com.sal7one.transiber.byok

import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class ScribeStreamTest {
    private class Wire : WebSocket, WebSocket.Factory {
        lateinit var upgrade: Request
        lateinit var events: WebSocketListener
        val sent = mutableListOf<JSONObject>()
        var cancelled = false
        var queued = 0L
        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
            upgrade = request
            events = listener
            return this
        }
        override fun request() = upgrade
        override fun queueSize() = queued
        override fun cancel() { cancelled = true }
        override fun close(code: Int, reason: String?) = true
        override fun send(text: String) = sent.add(JSONObject(text))
        override fun send(bytes: ByteString): Boolean = error("Expected JSON")
        fun receive(value: String) = events.onMessage(this, value)
    }

    @Test fun modelSpecificTurnBoundariesAndOneFinalPerTurn() {
        for ((model, strategy) in listOf("scribe_v3_live" to "turn_prediction", "scribe_v2_realtime" to "vad")) {
            val wire = Wire()
            val stream = ScribeStream("fixture", "en", model, true, wire)
            val finals = mutableListOf<String>()
            var ready = 0
            stream.onConnected = { ready++ }
            stream.onFinal = { finals.add(it) }
            stream.connect()
            val url = wire.upgrade.url
            assertEquals("api.elevenlabs.io", url.host)
            assertEquals(model, url.queryParameter("model_id"))
            assertEquals(strategy, url.queryParameter("commit_strategy"))
            assertEquals("en", url.queryParameter("language_code"))
            assertEquals("fixture", wire.upgrade.header("xi-api-key"))
            assertFalse(url.toString().contains("fixture"))
            assertThrows(IllegalStateException::class.java) { stream.sendPcm(shortArrayOf(2)) }
            repeat(2) { wire.receive("""{"message_type":"session_started"}""") }
            assertEquals(1, ready)
            stream.sendPcm(shortArrayOf(258, -1))
            assertArrayEquals(byteArrayOf(2, 1, -1, -1), Base64.getDecoder().decode(wire.sent.single().getString("audio_base_64")))
            wire.receive("""{"message_type":"committed_transcript","text":"hello"}""")
            wire.receive("""{"message_type":"committed_transcript_with_timestamps","text":"hello"}""")
            repeat(2) { stream.onCaptureEnded() }
            assertEquals(2, wire.sent.size)
            assertTrue(wire.sent.last().getBoolean("commit"))
            stream.close()
            wire.receive("""{"message_type":"committed_transcript","text":"late"}""")
            assertEquals(listOf("hello"), finals)
            assertTrue(wire.cancelled)
        }
    }

    @Test fun noNetworkInOfflineModeAndBoundedAudioBacklog() {
        val wire = Wire()
        assertThrows(IllegalStateException::class.java) {
            ScribeStream("fixture", "en", ScribeStream.V3, false, wire).connect()
        }
        val stream = ScribeStream("fixture", "auto", ScribeStream.V3, true, wire)
        val errors = mutableListOf<String>()
        stream.onError = { errors.add(it) }
        stream.connect()
        assertNull(wire.upgrade.url.queryParameter("language_code"))
        wire.receive("""{"message_type":"session_started"}""")
        wire.queued = 100_000L
        stream.sendPcm(shortArrayOf(1, 2, 3))
        wire.receive("""{"message_type":"auth_error","error":"sensitive"}""")
        assertTrue(wire.cancelled)
        assertTrue(wire.sent.isEmpty())
        assertTrue(errors.single().contains("fell behind"))
    }
}
