package com.sal7one.transiber.byok

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Binary PCM16 transport shared by Deepgram and AssemblyAI. One instance per capture. */
internal class PcmStreamingClient(
    private val endMessage: String,
    private val connected: () -> Unit,
    private val failed: (String) -> Unit,
    private val receive: (String, Boolean) -> Unit,
) : WebSocketListener() {
    private var socket: WebSocket? = null
    private var keepalive: ScheduledExecutorService? = null
    private var lastAudioNanos = 0L
    private var ending = false

    @Synchronized
    fun connect(request: Request, factory: WebSocket.Factory = http) {
        check(ByokPolicy.FEATURE_BYOK) { "Cloud services are unavailable in the offline build" }
        check(socket == null && !ending) { "Speech stream already started" }
        socket = factory.newWebSocket(request, this)
    }

    @Synchronized
    override fun onOpen(webSocket: WebSocket, response: Response) {
        if (socket !== webSocket || ending) return
        // Both services need audio soon after opening. Never signal ready on a refused send.
        if (!sendSilence(webSocket)) return
        keepalive = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "speech-keepalive").apply { isDaemon = true }
        }.also { timer ->
            timer.scheduleWithFixedDelay({ keepAliveIfIdle(webSocket) }, 1, 1, TimeUnit.SECONDS)
        }
        connected()
    }

    @Synchronized
    private fun keepAliveIfIdle(ws: WebSocket) {
        if (ws === socket && !ending && System.nanoTime() - lastAudioNanos >= 800_000_000L) {
            sendSilence(ws)
        }
    }

    private fun sendSilence(ws: WebSocket): Boolean {
        if (!sendFrame(ws, silence)) {
            stopTimer()
            failed("Speech socket rejected a keepalive frame")
            return false
        }
        return true
    }

    private fun sendFrame(ws: WebSocket, data: ByteString): Boolean {
        if (ws.queueSize() + data.size > MAX_QUEUED_BYTES || !ws.send(data)) return false
        lastAudioNanos = System.nanoTime()
        return true
    }

    @Synchronized
    fun sendPcm(pcm: ShortArray) {
        if (pcm.isEmpty()) return
        val ws = checkNotNull(socket) { "Speech socket is disconnected" }
        check(!ending) { "Speech input already ended" }
        val bytes = ByteArray(pcm.size * 2)
        for (i in pcm.indices) {
            bytes[i * 2] = pcm[i].toByte()
            bytes[i * 2 + 1] = (pcm[i].toInt() shr 8).toByte()
        }
        check(sendFrame(ws, bytes.toByteString())) { "Speech socket rejected audio or exceeded one second of backlog" }
    }

    @Synchronized
    override fun onMessage(webSocket: WebSocket, text: String) {
        if (webSocket === socket) receive(text, ending)
    }

    @Synchronized
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        if (webSocket !== socket) return
        stopTimer()
        socket = null
        // Code 1000 before we requested an end still interrupts a live capture.
        if (!ending || code != 1000) failed("Speech socket closed unexpectedly (code $code)")
        webSocket.close(1000, null)
    }

    @Synchronized
    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        if (webSocket !== socket) return
        stopTimer()
        socket = null
        failed(response?.let { "HTTP ${it.code}" } ?: "Speech connection failed (${t.javaClass.simpleName})")
    }

    @Synchronized
    fun onCaptureEnded() {
        if (ending) return
        ending = true
        stopTimer()
        check(socket?.send(endMessage) == true) { "Speech socket rejected end of audio" }
    }

    @Synchronized
    fun close() {
        stopTimer()
        val ws = socket ?: return
        socket = null
        if (ending || ws.send(endMessage)) ws.close(1000, null) else ws.cancel()
        ending = true
    }

    private fun stopTimer() {
        keepalive?.shutdownNow()
        keepalive = null
    }

    private companion object {
        const val MAX_QUEUED_BYTES = 16_000 * 2 // One second of 16 kHz mono PCM16, including the next frame.
        val silence = ByteArray(3200).toByteString() // 100 ms
        val http by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS)
                .pingInterval(10, TimeUnit.SECONDS)
                .build()
        }
    }
}
