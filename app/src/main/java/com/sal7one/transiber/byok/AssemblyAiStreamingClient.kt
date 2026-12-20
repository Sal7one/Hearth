package com.sal7one.transiber.byok

import okhttp3.Request
import org.json.JSONObject

/**
 * AssemblyAI STREAMING speech-to-text client (v3 WebSocket, interim
 * results). NETWORK CODE — play distribution only; see [ByokPolicy].
 *
 * Verified against AssemblyAI's streaming reference 2026-08-23:
 *  - wss://streaming.assemblyai.com/v3/ws?sample_rate=16000
 *    (the v2 endpoint on api.assemblyai.com is the legacy protocol)
 *  - Authorization header carries the RAW API key — NO "Bearer" prefix
 *  - audio frames are raw binary PCM16 LE, 50–1000 ms per message
 *  - the server emits "Turn" events: end_of_turn=false carries the live
 *    partial, end_of_turn=true the settled utterance ("transcript" field)
 *  - the client ends a session by sending {"type":"Terminate"}
 */
class AssemblyAiStreamingClient(
    private val apiKey: String,
    private val sampleRate: Int = 16_000,
    private val speechModel: String = "universal-3-5-pro",
) : StreamingSttClient {

    override var onInterim: ((String) -> Unit)? = null
    override var onFinal: ((String) -> Unit)? = null
    override var onError: ((String) -> Unit)? = null
    override var onConnected: (() -> Unit)? = null

    private val transport = PcmStreamingClient(
        endMessage = """{"type":"Terminate"}""",
        connected = { onConnected?.invoke() },
        failed = { onError?.invoke(it) },
        receive = ::receive,
    )

    override fun connect() {
        check(ByokPolicy.FEATURE_BYOK) { "Cloud services are unavailable in the offline build" }
        val url = "wss://streaming.assemblyai.com/v3/ws" +
            "?sample_rate=$sampleRate&speech_model=$speechModel"
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", apiKey)
            .build()
        transport.connect(request)
    }

    private fun receive(text: String, ending: Boolean) {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (json.optString("type")) {
            "Turn" -> {
                val transcript = json.optString("transcript")
                if (transcript.isBlank()) return
                if (json.optBoolean("end_of_turn")) onFinal?.invoke(transcript)
                else onInterim?.invoke(transcript)
            }
            "Termination" -> if (!ending) onError?.invoke("Session terminated by provider")
        }
    }

    override fun sendPcm(pcm: ShortArray) = transport.sendPcm(pcm)
    override fun onCaptureEnded() = transport.onCaptureEnded()
    override fun close() = transport.close()
}
