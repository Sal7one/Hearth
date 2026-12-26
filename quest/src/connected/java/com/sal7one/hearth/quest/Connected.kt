package com.sal7one.hearth.quest

import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineKind
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.core.providers.CloudProvider
import com.sal7one.transiber.translation.CloudTranslationConnection
import com.sal7one.transiber.translation.CloudTranslationProtocol
import com.sal7one.transiber.translation.TextTranslationProvider
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal val services: ServiceFactory? = ConnectedServices()

/** Only installed in the connected app. Neither keys nor history have a disk cache. */
internal class ConnectedServices(private val post: suspend (Request) -> String = ::postText) : ServiceFactory {
    override val translations = TextTranslationProvider.entries.sortedBy { it != TextTranslationProvider.LIBRETRANSLATE }.map {
        val title = when (it) {
            TextTranslationProvider.GOOGLE -> "Google"
            TextTranslationProvider.AZURE -> "Azure"
            else -> it.label
        }
        TranslationOption(it.id, it.label, title, it.defaultEndpoint, hasRegion = it == TextTranslationProvider.AZURE,
            optionalKey = it == TextTranslationProvider.LIBRETRANSLATE)
    }

    override fun speech(provider: SpeechProvider, model: String, key: String): SpeechConnection {
        if (provider == SpeechProvider.ElevenLabs) {
            com.sal7one.transiber.byok.ScribeStream.validate(key, model)
            return SpeechConnection(model) { context -> ScribeMic(context, model, key) }
        }
        val client = CloudTranscription(provider, model, key, post)
        return SpeechConnection(model) { context -> CloudMic(context, client::transcribe) }
    }

    override fun labels(endpoint: String, key: String, option: TranslationOption, region: String): LabelTranslator {
        val provider = TextTranslationProvider.fromId(option.id)
        val connection = CloudTranslationConnection(provider, endpoint, key, region)
        // Build but never dispatch a validation request. Credentials are bound to this URL.
        CloudTranslationProtocol.translateRequest(connection, "check", "en", "es")
        return object : LabelTranslator {
            override val descriptor = EngineDescriptor(provider.id, option.title, PipelineStage.TRANSLATION, EngineKind.CLOUD)
            override suspend fun translate(english: String, language: String): String {
                require(language in RoomWords.languages && english.length in 1..3000)
                val response = post(CloudTranslationProtocol.translateRequest(connection, english, "en", language))
                return try {
                    val text = CloudTranslationProtocol.parseTranslation(provider, response)
                    if (provider == TextTranslationProvider.GOOGLE) {
                        android.text.Html.fromHtml(text, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
                            .also { require(it.isNotEmpty()) }
                    } else text
                } catch (_: Exception) {
                    throw ServiceFailure("$providerLabel returned an invalid translation.")
                }
            }
        }
    }

    override fun chat(endpoint: String, model: String, key: String): TutorConversation {
        require(endpoint.none { it.isWhitespace() || it == '\\' })
        val url = requireNotNull(endpoint.toHttpUrlOrNull())
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null &&
            url.fragment == null && url.encodedPath.trimEnd('/').endsWith("/chat/completions"))
        require(model.isNotBlank() && model.length <= 128 && key.all { it.code in 33..126 })
        val host = listOf(CloudProvider.OPENAI, CloudProvider.OPENROUTER).find {
            url.host == it.root.substringAfter("https://").substringBefore('/')
        }
        if (host != null) {
            require(url.toString().trimEnd('/') == "${host.root}/chat/completions")
            host.validateKey(key)
        }
        return TutorConversation { language, history ->
            val target = if (language == "zh") "Mandarin (simplified Chinese)" else languageNames.getValue(language)
            require(history.lastOrNull()?.learner == true)
            val prompt = "You are Pip, a friendly $target tutor for an English-speaking beginner. " +
                "Practise everyday situations. Give one short natural reply and ask one question in $target. " +
                "Return only a JSON object with string fields text (reply in $target), english (translation), " +
                "pronunciation (tone-marked pinyin for Mandarin, otherwise empty) and feedback " +
                "(one brief helpful correction in English when needed, otherwise empty)."
            val messages = JSONArray().put(JSONObject().put("role", "system").put("content", prompt))
            history.takeLast(11).forEach { message ->
                require(message.text.isNotBlank() && message.text.length <= 1024)
                messages.put(JSONObject().put("role", if (message.learner) "user" else "assistant").put("content", message.text))
            }
            val body = JSONObject().put("model", model).put("messages", messages)
            if (host == CloudProvider.OPENAI) {
                body.put("max_completion_tokens", 400)
                if (model == "gpt-6-luna") body.put("reasoning_effort", "none")
            } else {
                body.put("max_tokens", 400)
                if (host == CloudProvider.OPENROUTER && model == "openai/gpt-6-luna")
                    body.put("reasoning", JSONObject().put("effort", "none"))
            }
            val request = Request.Builder().url(url)
                .apply { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            val response = post(request)
            try {
                val content = JSONObject(response).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").get("content") as String
                val fields = JSONObject(content.trim().removePrefix("```json").removeSuffix("```").trim())
                fun field(name: String, required: Boolean = false): String {
                    val value = if (!required && !fields.has(name)) "" else (fields.get(name) as String).trim()
                    require(value.length <= 512 && (!required || value.isNotBlank()))
                    return value
                }
                TutorReply(field("text", true), field("english", true), field("pronunciation"), field("feedback"))
            } catch (_: Exception) {
                throw ServiceFailure("The model did not return a valid bilingual reply. Check its JSON support.")
            }
        }
    }
}

internal val http by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(24, TimeUnit.SECONDS).build()
}

internal suspend fun postText(request: Request): String = suspendCancellableCoroutine { continuation ->
    val call = http.newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(ServiceFailure("Connection failed. Check the service address and network."))
        }

        override fun onResponse(call: Call, response: Response) {
            response.use {
                try {
                    if (!it.isSuccessful) throw ServiceFailure("Service returned HTTP ${it.code}. Check your endpoint and key.")
                    val body = it.body ?: throw ServiceFailure("Empty service response.")
                    val bytes = body.byteStream().readNBytes(65537)
                    if (bytes.size > 65536) throw ServiceFailure("Service response is too large.")
                    continuation.resume(bytes.decodeToString(throwOnInvalidSequence = true))
                } catch (failure: Exception) {
                    continuation.resumeWithException(failure as? ServiceFailure ?: ServiceFailure("Could not read the service reply."))
                }
            }
        }
    })
}
