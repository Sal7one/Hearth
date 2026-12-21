package com.sal7one.hearth.desktop.runtime

import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineKind
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineStage
import java.net.URI

/** Fixed hosts and dedicated credential references, including for imported desktop setups. */
object DesktopElevenLabs {
    const val STT = "elevenlabs-stt"
    const val TTS = "elevenlabs-tts"
    const val ENV_KEY = "env:ELEVENLABS_API_KEY"
    private const val API = "https://api.elevenlabs.io/v1"
    val speechModels = listOf("scribe_v3", "scribe_v2")
    val voiceModels = listOf("eleven_flash_v2_5", "eleven_v4", "eleven_v3", "eleven_multilingual_v2")
    val speech = EngineDescriptor(STT, "ElevenLabs Scribe", PipelineStage.STT, EngineKind.CLOUD,
        streaming = true, requiresCredential = true, defaultEndpoint = "$API/speech-to-text",
        defaultModel = speechModels.first())
    val voice = EngineDescriptor(TTS, "ElevenLabs speech", PipelineStage.TTS, EngineKind.CLOUD,
        requiresCredential = true, defaultEndpoint = "$API/text-to-speech", defaultModel = voiceModels.first())
    private val voiceIdFormat = Regex("[A-Za-z0-9_-]{1,128}")

    fun descriptor(id: String) = when (id) {
        STT -> speech
        TTS -> voice
        else -> null
    }

    fun validVoiceId(value: String) = voiceIdFormat.matches(value)
    fun credential(id: String) = when (id) {
        STT -> "stt-elevenlabs-stt"
        TTS -> "tts-elevenlabs-tts"
        else -> error("Unknown ElevenLabs engine")
    }

    fun issue(route: EngineSelection, voiceId: String): String? {
        val provider = descriptor(route.engineId)
        if (provider == null) {
            return if (route.credentialId in setOf(credential(STT), credential(TTS), ENV_KEY))
                "Choose a separate credential for this provider." else null
        }
        val models = if (route.engineId == STT) speechModels else voiceModels
        return when {
            route.credentialId != credential(route.engineId) && route.credentialId != ENV_KEY ->
                "Choose an ElevenLabs credential in Connections."
            route.endpoint.ifBlank { provider.defaultEndpoint } != provider.defaultEndpoint ->
                "Restore the official ElevenLabs endpoint in Connections."
            route.modelId.ifBlank { provider.defaultModel } !in models ->
                "Choose an ElevenLabs model in Connections."
            route.engineId == TTS && !validVoiceId(voiceId) -> "Enter your ElevenLabs voice ID in Voices."
            else -> null
        }
    }

    internal fun endpoint(route: EngineSelection, voiceId: String): URI {
        issue(route, voiceId)?.let { throw IllegalArgumentException(it) }
        return when (route.engineId) {
            STT -> URI(speech.defaultEndpoint)
            TTS -> URI("${voice.defaultEndpoint}/$voiceId?output_format=wav_24000")
            else -> error("Unknown ElevenLabs engine")
        }
    }
}
