package com.sal7one.transiber.byok

import com.sal7one.hearth.core.providers.CloudProvider
import com.sal7one.hearth.core.providers.SCRIBE_LIVE
import com.sal7one.hearth.core.providers.SCRIBE_REALTIME
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Shared phone and Quest streaming transport. Only a session_started event admits microphone data. */
internal class ScribeStream(
    private val key: String,
    private val language: String,
    private val model: String,
    private val networkAllowed: Boolean,
    private val factory: WebSocket.Factory = http,
) : StreamingSttClient {
    companion object {
        const val V3 = SCRIBE_LIVE
        const val V2 = SCRIBE_REALTIME
        val models = mapOf(V3 to "Scribe v3 Live", V2 to "Scribe v2 Realtime")
        private val http by lazy {
            OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(15, TimeUnit.SECONDS).pingInterval(10, TimeUnit.SECONDS).build()
        }

        fun validate(key: String, model: String) {
            require(model in models) { "Choose a supported Scribe model." }
            CloudProvider.ELEVENLABS.validateKey(key)
        }
    }

    override var onInterim: ((String) -> Unit)? = null
    override var onFinal: ((String) -> Unit)? = null
    override var onError: ((String) -> Unit)? = null
    override var onConnected: (() -> Unit)? = null
    @Volatile private var socket: WebSocket? = null
    private val closed = AtomicBoolean()
    private val ready = AtomicBoolean()
    private val ending = AtomicBoolean()

    override fun connect() {
        check(networkAllowed) { "Network disabled in offline app" }
        check(socket == null && !closed.get()) { "Scribe session already used." }
        validate(key, model)
        val url = "${CloudProvider.ELEVENLABS.transcriptionUrl()}/realtime".toHttpUrl().newBuilder()
            .addQueryParameter("model_id", model)
            .addQueryParameter("audio_format", "pcm_16000")
            .addQueryParameter("include_timestamps", "false")
            .addQueryParameter("no_verbatim", "false")
        if (model == V3) url.addQueryParameter("commit_strategy", "turn_prediction")
        else url.addQueryParameter("commit_strategy", "vad").addQueryParameter("vad_silence_threshold_secs", "0.5")
        if (language != "auto") url.addQueryParameter("language_code", language)
        val request = Request.Builder().url(url.build()).header(CloudProvider.ELEVENLABS.authHeader, key).build()
        val opened = factory.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (closed.get()) return
                val event = try {
                    ScribeEvent.parse(text)
                } catch (_: Exception) {
                    return fail("Scribe returned an invalid message.")
                }
                when (event) {
                    ScribeEvent.Connected -> if (ready.compareAndSet(false, true)) onConnected?.invoke()
                    is ScribeEvent.Partial -> if (ready.get()) onInterim?.invoke(event.text)
                    is ScribeEvent.Final -> if (ready.get()) {
                        onFinal?.invoke(event.text)
                        onInterim?.invoke("")
                    }
                    is ScribeEvent.Error -> fail(event.message)
                    ScribeEvent.Ignore -> Unit
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                fail(response?.let { "Scribe HTTP ${it.code}" } ?: "Scribe connection failed.")

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (!ending.get()) fail("Scribe connection closed ($code).")
                else webSocket.close(1000, null)
            }
        })
        socket = opened
        if (closed.get()) opened.cancel()
    }

    private fun fail(reason: String) {
        if (closed.compareAndSet(false, true)) {
            socket?.cancel()
            onError?.invoke(reason)
        }
    }

    override fun sendPcm(pcm: ShortArray) {
        if (closed.get() || ending.get()) return
        check(ready.get()) { "Scribe session is not ready." }
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(pcm)
        send(Base64.getEncoder().encodeToString(bytes.array()), false)
    }

    private fun send(audio: String, commit: Boolean) {
        val ws = socket ?: return fail("Scribe connection unavailable.")
        // About 1.5 seconds of mono PCM after base64. Don't allow minutes of delayed playback.
        if (ws.queueSize() > 65_536L) return fail("Scribe audio fell behind. Check the network.")
        val message = JSONObject().put("message_type", "input_audio_chunk").put("audio_base_64", audio)
            .put("sample_rate", 16000).put("commit", commit)
        if (!closed.get() && !ws.send(message.toString())) fail("Scribe audio send failed.")
    }

    override fun onCaptureEnded() {
        if (!closed.get() && ending.compareAndSet(false, true)) send("", true)
    }

    override fun close() {
        closed.set(true)
        // Cancellation discards unsent audio. A graceful WebSocket close drains queued messages.
        socket?.cancel()
        socket = null
    }
}
