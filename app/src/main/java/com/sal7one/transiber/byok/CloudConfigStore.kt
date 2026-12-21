package com.sal7one.transiber.byok

import com.sal7one.hearth.core.providers.CloudProvider
import android.content.Context

/**
 * Cloud provider configuration (NETWORK CODE — play distribution only).
 *
 * The BYOK client is endpoint-agnostic: provider presets fill the base URL
 * and model ids, and every value is user-editable. An OpenAI key on the
 * OpenAI endpoint, an OpenRouter key on the OpenRouter endpoint, or any
 * OpenAI-compatible gateway on a custom URL.
 */
object CloudConfigStore {

    private const val PREFS = "byok_cloud_config"

    /** How cloud STT runs: batch (OpenRouter/OpenAI-compatible REST) or
     * TRUE streaming (WebSocket interim results) per provider. Groq is
     * deliberately absent — verified 2026-08: Groq STT is REST-only, use
     * its OpenAI-compatible endpoint (https://api.groq.com/openai/v1) as a
     * Custom batch provider instead. */
    enum class SttMode(val label: String) {
        BATCH("Batch"),
        STREAMING_SONIOX("Streaming · Soniox v6"),
        STREAMING_ELEVENLABS("Streaming · ElevenLabs Scribe"),
        STREAMING_DEEPGRAM("Streaming · Deepgram"),
        STREAMING_OPENAI("Streaming · OpenAI"),
        STREAMING_ASSEMBLYAI("Streaming · AssemblyAI"),
    }

    fun sttMode(context: Context): SttMode = runCatching {
        SttMode.valueOf(prefs(context).getString("stt_mode", SttMode.BATCH.name)!!)
    }.getOrDefault(SttMode.BATCH)

    fun setSttMode(context: Context, mode: SttMode) {
        prefs(context).edit().putString("stt_mode", mode.name).apply()
    }

    internal fun scribeModel(context: Context): String =
        prefs(context).getString("scribe_model", null)?.takeIf { it in ScribeStream.models } ?: ScribeStream.V3

    internal fun setScribeModel(context: Context, model: String) {
        require(model in ScribeStream.models)
        prefs(context).edit().putString("scribe_model", model).apply()
    }

    enum class Provider(val label: String, val baseUrl: String, val sttModel: String, val ttsModel: String, val ttsVoice: String) {
        OPENAI(CloudProvider.OPENAI.label, CloudProvider.OPENAI.root, OpenAiAudioClient.DEFAULT_TRANSCRIPTION_MODEL,
            CloudProvider.OPENAI.ttsModels.first(), CloudProvider.OPENAI.defaultVoice),
        OPENROUTER(
            CloudProvider.OPENROUTER.label,
            CloudProvider.OPENROUTER.root,
            // This preset uses the batch transcription API.
            "nvidia/nemotron-3.5-asr-streaming-multilingual-0.6b",
            CloudProvider.OPENROUTER.ttsModels.first(),
            CloudProvider.OPENROUTER.defaultVoice,
        ),
        CUSTOM("Custom", "", "", "", "alloy"),
    }

    fun provider(context: Context): Provider = runCatching {
        Provider.valueOf(prefs(context).getString("provider", Provider.OPENAI.name)!!)
    }.getOrDefault(Provider.OPENAI)

    fun baseUrl(context: Context): String {
        val stored = prefs(context).getString("base_url", null)
        return stored?.takeIf { it.isNotBlank() } ?: provider(context).baseUrl
    }

    fun sttModel(context: Context): String {
        val stored = prefs(context).getString("stt_model", null)
        return normalizeModel(stored?.takeIf { it.isNotBlank() } ?: provider(context).sttModel)
    }

    private fun normalizeModel(model: String): String {
        // Normalize known non-existent slugs: OpenRouter has no
        // 'openai/whisper' — the real ids are openai/whisper-1 and
        // openai/whisper-large-v3. A wrong slug is a guaranteed 400.
        return when (model) {
            "openai/whisper" -> "openai/whisper-1"
            else -> model
        }
    }

    fun ttsModel(context: Context): String {
        val stored = prefs(context).getString("tts_model", null)
        return stored?.takeIf { it.isNotBlank() } ?: provider(context).ttsModel
    }

    fun ttsVoice(context: Context): String {
        val stored = prefs(context).getString("tts_voice", null)
        return stored?.takeIf { it.isNotBlank() } ?: provider(context).ttsVoice
    }

    internal fun batchSpeech(context: Context): BatchSpeech {
        val values = prefs(context).all
        val provider = Provider.valueOf(values["provider"] as? String ?: Provider.OPENAI.name)
        val endpoint = SpeechEndpoint.parse(provider, values["base_url"] as? String ?: provider.baseUrl)
        val model = (values["stt_model"] as? String).orEmpty().ifBlank { provider.sttModel }
        return BatchSpeech(endpoint, normalizeModel(model))
    }

    internal fun keyEndpoint(context: Context): SpeechEndpoint? =
        if (sttMode(context) == SttMode.STREAMING_OPENAI) SpeechEndpoint.openAi
        else runCatching { batchSpeech(context).endpoint }.getOrNull()

    fun setProvider(context: Context, provider: Provider) {
        prefs(context).edit().putString("provider", provider.name)
            .putString("base_url", provider.baseUrl).putString("stt_model", provider.sttModel).apply()
    }

    fun setBaseUrl(context: Context, url: String) {
        val root = SpeechEndpoint.parse(Provider.CUSTOM, url).root
        prefs(context).edit().putString("base_url", root).apply()
    }

    fun setSttModel(context: Context, model: String) {
        prefs(context).edit().putString("stt_model", model.trim()).apply()
    }

    fun setTtsModel(context: Context, model: String) {
        prefs(context).edit().putString("tts_model", model.trim()).apply()
    }

    fun setTtsVoice(context: Context, voice: String) {
        prefs(context).edit().putString("tts_voice", voice.trim()).apply()
    }

    /** Save one explicit speech preset without touching voice choices. */
    fun configureSpeech(context: Context, provider: Provider, endpoint: String, model: String, mode: SttMode) {
        check(ByokPolicy.FEATURE_BYOK) { "Cloud services are unavailable in the offline build" }
        check(prefs(context).edit().putString("provider",provider.name).putString("base_url",SpeechEndpoint.parse(provider, endpoint).root)
            .putString("stt_model",model.trim()).putString("stt_mode",mode.name).commit()) { "Could not save cloud speech setup" }
    }

    private fun prefs(context: Context) =
        com.sal7one.transiber.preferences.UserPreferences.store(context, PREFS)
}
