package com.sal7one.hearth.quest

import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.sal7one.hearth.core.providers.SpeechWire
import com.sal7one.transiber.byok.singleUse
import com.sal7one.transiber.byok.wavUpload
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** One provider, model and credential for the lifetime of a connected speech session. */
internal class CloudTranscription(
    private val provider: SpeechProvider,
    private val model: String,
    private val key: String,
    private val post: suspend (Request) -> String = ::postText,
) {
    init {
        provider.cloud.validateKey(key)
        when (provider) {
            SpeechProvider.ElevenLabs -> throw IllegalArgumentException("Scribe uses live streaming.")
            SpeechProvider.OpenAI -> {
                require(model in provider.cloud.sttModels) { "Choose a supported OpenAI speech model." }
            }
            SpeechProvider.OpenRouter -> {
                val slug = "[A-Za-z0-9][A-Za-z0-9._-]*"
                require(model.length <= 128 && Regex("$slug/$slug(:$slug)?").matches(model)) {
                    "Enter an OpenRouter speech model, such as openai/whisper-1."
                }
            }
        }
    }

    suspend fun transcribe(wav: ByteArray): String {
        if (wav.isEmpty() || wav.size > 2 * 1024 * 1024) throw ServiceFailure("Invalid speech clip length.")
        val request = withContext(Dispatchers.Default) {
            val cloud = provider.cloud
            val body = when (provider) {
                SpeechProvider.ElevenLabs -> error("Scribe uses live streaming.")
                SpeechProvider.OpenAI -> wavUpload(wav, model, "en")
                SpeechProvider.OpenRouter -> routerAudio(wav).singleUse()
            }
            Request.Builder().url(cloud.transcriptionUrl())
                .header(cloud.authHeader, cloud.authorization(key)).post(body).build()
        }
        // Transport errors and coroutine cancellation propagate unchanged. Never expose an API error body.
        val response = post(request)
        return try {
            SpeechWire.transcript(response)
        } catch (e: IllegalArgumentException) {
            throw ServiceFailure("$provider " + (e.message ?: "Invalid speech response"))
        }
    }

    private fun routerAudio(wav: ByteArray): RequestBody {
        val body = buildJsonObject {
            put("model", model)
            put("language", "en")
            putJsonObject("input_audio") {
                put("format", "wav")
                put("data", Base64.getEncoder().encodeToString(wav))
            }
        }
        return body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
    }
}
