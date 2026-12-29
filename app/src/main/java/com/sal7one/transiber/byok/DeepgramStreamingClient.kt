package com.sal7one.transiber.byok

import okhttp3.Request
import org.json.JSONObject

/**
 * Deepgram STREAMING speech-to-text client (WebSocket, interim results).
 * NETWORK CODE — play distribution only; see [ByokPolicy].
 *
 * https://developers.deepgram.com/reference/speech-to-text/listen-streaming
 *  - wss://api.deepgram.com/v1/listen with model=nova-3, language=multi
 *    (the multilingual model auto-detects across 55 languages), encoding=
 *    linear16, sample_rate=16000, channels=1, interim_results=true,
 *    smart_format=true, no_delay=true, utterance_end_ms=1000
 *  - Authorization: Token <secret key>, enforced before the WS upgrade
 *  - client frames: raw binary PCM16 LE audio; KeepAlive/CloseStream text
 *  - Results cover a segment. Preserve each is_final segment, and use
 *    speech_final or a matching UtteranceEnd to publish the utterance.
 *  - NET-0001 drops the socket when no frame arrives within 10 s of open
 *    and NET-0002 on prolonged silence — an idle timer streams 100 ms
 *    silence frames whenever capture is quiet (playback capture before
 *    media starts, mic gated by the OS, etc.)
 */
class DeepgramStreamingClient(
    private val apiKey: String,
    private val model: String = "nova-3",
    private val language: String? = "multi",
) : StreamingSttClient {

    override var onInterim: ((String) -> Unit)? = null
    override var onFinal: ((String) -> Unit)? = null
    override var onError: ((String) -> Unit)? = null
    override var onConnected: (() -> Unit)? = null

    private val transcript = DeepgramTranscript()
    private val transport = PcmStreamingClient(
        endMessage = """{"type":"CloseStream"}""",
        connected = { onConnected?.invoke() },
        failed = { onError?.invoke(it) },
        receive = ::receive,
    )

    override fun connect() {
        check(ByokPolicy.FEATURE_BYOK) { "Cloud services are unavailable in the offline build" }
        val url = buildString {
            append("wss://api.deepgram.com/v1/listen?model=").append(model)
            if (!language.isNullOrBlank()) append("&language=").append(language)
            append("&encoding=linear16&sample_rate=16000&channels=1")
            append("&interim_results=true&smart_format=true&no_delay=true")
            append("&utterance_end_ms=1000")
        }
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Token $apiKey")
            .build()
        transport.connect(request)
    }

    private fun receive(text: String, ending: Boolean) {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (json.optString("type")) {
            "Results", "UtteranceEnd" -> {
                val update = if (json.optString("type") == "Results") transcript.accept(json)
                    else transcript.utteranceEnd(json) ?: return
                update.final?.let { onFinal?.invoke(it) }
                onInterim?.invoke(update.interim)
            }
            "Metadata" -> if (ending) transcript.finish()?.let { onFinal?.invoke(it) }
            "Error" -> onError?.invoke(
                json.optString("description").ifBlank {
                    json.optString("message").ifBlank { "unknown Deepgram error" }
                },
            )
        }
    }

    override fun sendPcm(pcm: ShortArray) = transport.sendPcm(pcm)
    override fun onCaptureEnded() = transport.onCaptureEnded()
    override fun close() = transport.close()
}
