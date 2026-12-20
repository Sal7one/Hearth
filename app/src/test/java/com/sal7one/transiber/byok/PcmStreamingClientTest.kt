package com.sal7one.transiber.byok

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class PcmStreamingClientTest {
    private class FakeSocket : WebSocket, WebSocket.Factory {
        private val request = Request.Builder().url("https://speech.invalid").build()
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(101).message("Switching Protocols").build()
        var accept = true
        var queued = 0L
        val controls = mutableListOf<String>()
        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket = this
        override fun request() = request
        override fun queueSize() = queued
        override fun send(bytes: ByteString) = accept
        override fun send(text: String) = accept.also { if (it) controls.add(text) }
        override fun close(code: Int, reason: String?) = true
        override fun cancel() = Unit
    }

    private fun withStream(test: (PcmStreamingClient, FakeSocket, List<String>) -> Unit) {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val socket = FakeSocket()
        val events = mutableListOf<String>()
        val client = PcmStreamingClient("finish", { events.add("ready") }, { events.add(it) },
            { text, _ -> events.add(text) })
        try {
            client.connect(socket.request(), socket)
            test(client, socket, events)
        } finally { client.close() }
    }

    @Test fun refusedFirstFrameNeverSignalsReady() = withStream { client, socket, events ->
        socket.accept = false
        client.onOpen(socket, socket.response)
        assertTrue(events.single().contains("rejected"))
    }

    @Test fun refusalAndSocketBacklogFailAdmission() = withStream { client, socket, _ ->
        client.onOpen(socket, socket.response)
        socket.queued = 32_000
        assertTrue(runCatching { client.sendPcm(ShortArray(800)) }.exceptionOrNull() is IllegalStateException)
        socket.queued = 0
        socket.accept = false
        assertTrue(runCatching { client.sendPcm(ShortArray(800)) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { client.onCaptureEnded() }.exceptionOrNull() is IllegalStateException)
    }

    @Test fun normalCloseBeforeFinishIsAnErrorAndNeverIncludesPeerText() = withStream { client, socket, events ->
        client.onOpen(socket, socket.response)
        client.onClosing(socket, 1000, "untrusted reason")
        assertEquals(listOf("ready", "Speech socket closed unexpectedly (code 1000)"), events)
    }

    @Test fun expectedCloseAcceptsTailAndSendsFinishOnce() = withStream { client, socket, events ->
        client.onOpen(socket, socket.response)
        client.onCaptureEnded()
        client.onMessage(socket, "trailing words")
        client.onClosing(socket, 1000, "")
        client.close()
        assertEquals(listOf("ready", "trailing words"), events)
        assertEquals(listOf("finish"), socket.controls)
    }
}
