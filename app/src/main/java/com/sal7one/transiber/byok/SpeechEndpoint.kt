package com.sal7one.transiber.byok

import com.sal7one.transiber.byok.CloudConfigStore.Provider
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI
import java.security.MessageDigest

/** One normalized API root for discovery, credential lookup and dispatch. */
internal class SpeechEndpoint private constructor(val provider: Provider, val root: String) {
    val isOpenRouter get() = root == Provider.OPENROUTER.baseUrl
    val keyField: String by lazy {
        val digest = MessageDigest.getInstance("SHA-256").digest("${provider.name}|$root".toByteArray())
        "speech_v2_" + digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        val openAi by lazy { parse(Provider.OPENAI, Provider.OPENAI.baseUrl) }

        fun parse(provider: Provider, raw: String): SpeechEndpoint {
            val base = raw.trim().trimEnd('/')
                .removeSuffix("/audio/transcriptions").removeSuffix("/audio/translations").trimEnd('/')
            val uri = runCatching { URI(base) }.getOrNull()
            val url = base.toHttpUrlOrNull()
            require(url != null && url.isHttps && uri?.host != null && uri.rawUserInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null && url.username.isEmpty() && url.password.isEmpty()) {
                "Use an HTTPS speech server without credentials, query or fragment."
            }
            val root = when (val normalized = url.toString().trimEnd('/')) {
                "https://api.openai.com" -> Provider.OPENAI.baseUrl
                "https://openrouter.ai" -> Provider.OPENROUTER.baseUrl
                else -> normalized
            }
            require(provider == Provider.CUSTOM || root == provider.baseUrl) {
                "Select Custom to use a different speech server."
            }
            return SpeechEndpoint(provider, root)
        }
    }
}

internal data class BatchSpeech(val endpoint: SpeechEndpoint, val model: String) {
    fun requireAudioTranslation() {
        require(!endpoint.isOpenRouter && !model.startsWith("inclusionAI/Ming-", ignoreCase = true)) {
            "This speech connection provides transcription. Choose a text translator and a spoken language."
        }
        if (endpoint.root == Provider.OPENAI.baseUrl) {
            require(model == OpenAiAudioClient.DEFAULT_TRANSCRIPTION_MODEL || model == "whisper-1") {
                "Audio translation requires Whisper. Choose a text translator for this speech model."
            }
        }
    }
}
