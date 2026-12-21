package com.sal7one.hearth.desktop.runtime

import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineKind
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.core.providers.CloudProvider
import java.net.URI

/** Binds shared provider capabilities to stable desktop setup IDs and isolated key slots. */
class DesktopCloudRoute internal constructor(
    val provider: CloudProvider,
    val engine: EngineDescriptor,
    val models: List<String>,
) {
    val fixed = provider != CloudProvider.OPENAI
    val credentialId = "${engine.stage.name.lowercase()}-${engine.id}"
    val envKey = "env:${provider.name}_API_KEY"
    val customModel = !fixed || engine.stage == PipelineStage.TRANSLATION

    internal val audioFormat = if (provider == CloudProvider.ELEVENLABS) "wav_24000" else "wav"

    fun defaultVoice(model: String, endpoint: String): String {
        if (provider == CloudProvider.OPENAI &&
            (endpoint.ifBlank { engine.defaultEndpoint } != engine.defaultEndpoint ||
                provider.defaultVoice !in provider.voiceOptions(model).values)) return "alloy"
        return provider.defaultVoice
    }

    fun acceptsCredential(id: String) = id == credentialId || id == envKey
}

object DesktopCloudRoutes {
    private val routes = CloudProvider.entries.flatMap { provider ->
        val brand = if (provider == CloudProvider.OPENAI) "OpenAI-compatible" else provider.label
        fun route(stage: PipelineStage, title: String, endpoint: String, models: List<String>) = DesktopCloudRoute(
            provider,
            EngineDescriptor("${provider.name.lowercase()}-${stage.name.lowercase()}", "$brand $title", stage,
                EngineKind.CLOUD, streaming = stage == PipelineStage.STT, requiresCredential = true,
                defaultEndpoint = endpoint, defaultModel = models.first()),
            models,
        )
        // The desktop decoder consumes PCM WAV. On OpenRouter only Gemini voices support this format.
        val voices = provider.ttsModels.filter { provider != CloudProvider.OPENROUTER || it.startsWith("google/gemini-") }
        buildList {
            if (provider.sttModels.isNotEmpty()) add(route(PipelineStage.STT,
                if (provider == CloudProvider.ELEVENLABS) "Scribe" else "transcription",
                provider.transcriptionUrl(), provider.sttModels))
            provider.translationModel?.let {
                add(route(PipelineStage.TRANSLATION, "translation", "${provider.root}/chat/completions", listOf(it)))
            }
            if (voices.isNotEmpty()) add(route(PipelineStage.TTS, "speech",
                if (provider == CloudProvider.ELEVENLABS) "${provider.root}/text-to-speech"
                else provider.synthesisUrl(provider.defaultVoice, "wav"), voices))
        }
    }.associateBy { it.engine.id }

    val engines = routes.values.map { it.engine }
    operator fun get(id: String) = routes[id]
    internal fun requireRoute(selection: EngineSelection, stage: PipelineStage) =
        requireNotNull(routes[selection.engineId]?.takeIf { it.engine.stage == stage }) { "Invalid provider for $stage" }

    private val voiceIdFormat = Regex("[A-Za-z0-9_-]{1,128}")
    fun validVoiceId(value: String) = voiceIdFormat.matches(value)

    /** Reserved references are checked before the UI writes keys and before runtime reads them. */
    fun credentialIssue(engineId: String, endpoint: String, credentialId: String): String? {
        val route = routes[engineId]
        if (route?.fixed == true) {
            return if (route.acceptsCredential(credentialId)) null else "Choose a credential for ${route.provider.label} in Connections."
        }
        if (routes.values.any { it.fixed && it.acceptsCredential(credentialId) })
            return "Choose a separate credential for this provider."
        if (credentialId == "env:OPENAI_API_KEY") {
            val address = endpoint.ifBlank { route?.engine?.defaultEndpoint.orEmpty() }
            val uri = runCatching { URI(address) }.getOrNull()
            if (route == null || uri?.scheme != "https" || uri.host != URI(route.provider.root).host || uri.port !in setOf(-1, 443))
                return "Use a dedicated credential for a custom server."
        }
        return null
    }

    fun issue(selection: EngineSelection, voiceId: String): String? {
        credentialIssue(selection.engineId, selection.endpoint, selection.credentialId)?.let { return it }
        val route = routes[selection.engineId]?.takeIf { it.fixed } ?: return null
        val engine = route.engine
        val label = route.provider.label
        return when {
            selection.endpoint.ifBlank { engine.defaultEndpoint } != engine.defaultEndpoint ->
                "Restore the official $label endpoint in Connections."
            !route.customModel && selection.modelId.ifBlank { engine.defaultModel } !in route.models ->
                "Choose a model for $label in Connections."
            engine.stage == PipelineStage.TTS && route.provider == CloudProvider.OPENROUTER &&
                voiceId.ifBlank { route.provider.defaultVoice } !in route.provider.voiceOptions(selection.modelId.ifBlank { engine.defaultModel }).values ->
                "Choose an OpenRouter voice in Voices."
            engine.stage == PipelineStage.TTS && !validVoiceId(voiceId.ifBlank { route.provider.defaultVoice }) ->
                "Enter your $label voice ID in Voices."
            else -> null
        }
    }

    internal fun endpoint(selection: EngineSelection, voiceId: String, defaultEndpoint: String): URI {
        issue(selection, voiceId)?.let { throw IllegalArgumentException(it) }
        val route = routes[selection.engineId]
        if (route == null || !route.fixed) return DesktopCloud.providerRequestEndpoint(
            selection.endpoint.ifBlank { route?.engine?.defaultEndpoint ?: defaultEndpoint }, selection.engineId)
        if (route.provider == CloudProvider.ELEVENLABS && route.engine.stage == PipelineStage.TTS)
            return URI(route.provider.synthesisUrl(voiceId, route.audioFormat))
        return URI(route.engine.defaultEndpoint)
    }
}
