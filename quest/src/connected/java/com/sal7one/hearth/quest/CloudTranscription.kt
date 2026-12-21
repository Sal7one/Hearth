package com.sal7one.hearth.quest

import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/** One provider, model and credential for the lifetime of a connected speech session. */
internal class CloudTranscription(
    private val provider: SpeechProvider,
    private val model: String,
    private val key: String,
    private val post: suspend (Request) -> String = ::postText,
) {
    init {
        require(key.length in 1..1024 && key.all { it.code in 33..126 }) { "Enter a valid $provider key." }
        when (provider) {
            SpeechProvider.ElevenLabs -> throw IllegalArgumentException("Scribe uses live streaming.")
            SpeechProvider.OpenAI -> {
                require(!key.startsWith("sk-or-") && !key.startsWith("sk_")) { "Use your OpenAI key." }
                require(model == "gpt-transcribe" || model == "whisper-1") { "Choose gpt-transcribe or whisper-1." }
            }
            SpeechProvider.OpenRouter -> {
                require(!key.startsWith("sk_") && (!key.startsWith("sk-") || key.startsWith("sk-or-"))) { "Use your OpenRouter key." }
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
            val (endpoint, body) = when (provider) {
                SpeechProvider.ElevenLabs -> error("Scribe uses live streaming.")
                SpeechProvider.OpenAI -> "https://api.openai.com/v1/audio/transcriptions" to openAiAudio(wav)
                SpeechProvider.OpenRouter -> "https://openrouter.ai/api/v1/audio/transcriptions" to routerAudio(wav)
            }
            // A repeatable byte array must not authorize an automatic replay of recorded speech.
            val singleUse = object : RequestBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
                override fun isOneShot() = true
            }
            Request.Builder().url(endpoint).header("Authorization", "Bearer $key").post(singleUse).build()
        }
        // Transport errors and coroutine cancellation propagate unchanged. Never expose an API error body.
        val response = post(request)
        val result = try {
            Json.parseToJsonElement(response) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: throw ServiceFailure("$provider returned invalid speech JSON.")
        if ("error" in result) {
            val code = ((result["error"] as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull
            val detail = code?.takeIf { it in 100..599 }?.let { " ($it)" }.orEmpty()
            throw ServiceFailure("$provider reported a speech error$detail. Check the key and model.")
        }
        val text = result["text"] as? JsonPrimitive
        if (text == null || !text.isString) throw ServiceFailure("$provider returned no transcription text.")
        return text.content.trim()
    }

    private fun openAiAudio(wav: ByteArray): RequestBody =
        MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "utterance.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", model)
            .addFormDataPart(if (model == "gpt-transcribe") "languages[]" else "language", "en")
            .addFormDataPart("response_format", "json")
            .build()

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
