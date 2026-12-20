package com.sal7one.transiber.byok

import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Pool connections across utterances. A retry or redirect must never replay captured audio. */
internal val speechHttp by lazy {
    OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
}

/** OpenAI-compatible batch client. One instance belongs to one speech session. */
class OpenAiAudioClient(
    private val apiKey: String,
    private val baseUrl: String = "https://api.openai.com/v1",
    private val model: String = DEFAULT_TRANSCRIPTION_MODEL,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 15_000,
) {

    private val lock = Any()
    private val active = mutableSetOf<Call>()
    private var closed = false
    private val http by lazy {
        speechHttp.newBuilder()
            .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(maxOf(connectTimeoutMs, readTimeoutMs, 1).toLong(), TimeUnit.MILLISECONDS)
            .build()
    }

    fun cancel() {
        val calls = synchronized(lock) {
            closed = true
            active.toList()
        }
        calls.forEach { it.cancel() }
    }

    /** /audio/transcriptions: speech → text in the spoken language. */
    fun transcribe(wav: ByteArray, language: String? = null, prompt: String? = null): String =
        call("/audio/transcriptions", wav, language, prompt)

    /** /audio/translations: any language → English (NOT offered by all providers). */
    fun translateToEnglish(wav: ByteArray): String = call("/audio/translations", wav, null, null)

    private val root by lazy {
        val raw = baseUrl.trim().trimEnd('/')
        val url = raw.toHttpUrlOrNull() ?: throw ByokHttpException("Invalid speech API root")
        if (url.scheme == "http" && url.host in setOf("127.0.0.1", "localhost", "::1") &&
            url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
            // Loopback is used only by host-side transport fixtures.
            raw.removeSuffix("/audio/transcriptions").removeSuffix("/audio/translations")
        } else {
            SpeechEndpoint.parse(CloudConfigStore.Provider.CUSTOM, raw).root
        }
    }

    internal fun modelFor(translateToEnglish: Boolean): String =
        if (translateToEnglish && model == DEFAULT_TRANSCRIPTION_MODEL && root == CloudConfigStore.Provider.OPENAI.baseUrl)
            "whisper-1" else model

    private fun call(path: String, wav: ByteArray, language: String?, prompt: String? = null): String {
        check(ByokPolicy.FEATURE_BYOK) { "Cloud services are unavailable in the offline build" }
        val translate = path == "/audio/translations"
        val requestModel = modelFor(translate)
        // OkHttp writes the original WAV into its sink without building a second full multipart array.
        val parts = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "utterance.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", requestModel)
        language?.takeIf { it.isNotBlank() && it != "auto" }?.let {
            parts.addFormDataPart(if (requestModel == DEFAULT_TRANSCRIPTION_MODEL) "languages[]" else "language", it)
        }
        prompt?.takeIf { it.isNotBlank() }?.let { parts.addFormDataPart("prompt", it) }
        parts.addFormDataPart("response_format", "json")
        val request = Request.Builder().url(root + path).post(parts.build())
        if (apiKey.isNotBlank()) request.header("Authorization", "Bearer $apiKey")
        val call = http.newCall(request.build())
        synchronized(lock) {
            check(!closed) { "Speech session closed" }
            active += call
        }
        try {
            return call.execute().use { response ->
                if (!response.isSuccessful) throw ByokHttpException("Speech provider returned HTTP ${response.code}")
                val source = response.body?.source() ?: throw ByokHttpException("Empty speech response")
                if (source.request(1_048_577)) throw ByokHttpException("Speech response exceeds 1 MiB")
                val body = source.readUtf8()
                val result = try { JSONObject(body) }
                catch (_: org.json.JSONException) { throw ByokHttpException("Invalid speech provider JSON") }
                if (result.has("error")) {
                    val code = result.optJSONObject("error")?.optInt("code", -1)?.takeIf { it > 0 }
                    throw ByokHttpException("Speech provider reported an error" + (code?.let { " ($it)" } ?: ""))
                }
                val transcript = result.opt("text")
                if (transcript !is String) throw ByokHttpException("Provider response is missing a transcription text string")
                transcript.trim()
            }
        } catch (e: IOException) {
            throw ByokHttpException("Speech request failed (${e.javaClass.simpleName})")
        } finally {
            synchronized(lock) { active -= call }
        }
    }

    companion object {
        internal const val DEFAULT_TRANSCRIPTION_MODEL = "gpt-transcribe"
    }
}

class ByokHttpException(message: String) : Exception(message)
