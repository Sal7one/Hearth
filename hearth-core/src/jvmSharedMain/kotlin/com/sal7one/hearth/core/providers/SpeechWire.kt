package com.sal7one.hearth.core.providers

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Android, Quest and desktop use the same wire rules without sharing an HTTP transport or key. */
object SpeechWire {
    fun languageField(model: String): String = when (model) {
        OPENAI_TRANSCRIBE -> "languages[]"
        else -> "language"
    }

    /** A missing result is a protocol error. A present, empty string can represent silence. */
    fun transcript(json: String): String {
        val result = try {
            Json.parseToJsonElement(json) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: throw IllegalArgumentException("Invalid transcription response")
        if ("error" in result) {
            val code = ((result["error"] as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull
            val detail = code?.takeIf { it in 100..599 }?.let { " ($it)" }.orEmpty()
            throw IllegalArgumentException("Speech provider reported an error$detail")
        }
        val text = result["text"] as? JsonPrimitive
        require(text != null && text.isString) { "Transcription response is missing a text string" }
        return text.content.trim()
    }

    fun voiceJson(
        provider: CloudProvider, model: String, voice: String, text: String, language: String?,
        format: String, speed: Float? = null, instructions: String = "",
    ): String {
        require(text.isNotBlank() && text.length <= 5000) { "Read aloud accepts 1–5000 characters" }
        require(model.length in 1..200 && model.isNotBlank() && !model.any(Char::isISOControl)) { "Invalid speech model" }
        require(voice.length <= 200 && !voice.any(Char::isISOControl)) { "Invalid voice ID" }
        require(provider == CloudProvider.OPENROUTER || voice.isNotBlank()) { "Choose a voice." }
        require(instructions.length <= 1000) { "Voice instructions exceed 1000 characters" }
        if (provider == CloudProvider.ELEVENLABS) {
            provider.synthesisUrl(voice, format)
            require(model.matches(Regex("[A-Za-z0-9_.-]{1,200}")) && provider.supportsRest(model)) {
                "Choose an ElevenLabs model for single-voice speech."
            }
            require(speed == null || speed in .7f..1.2f) { "Voice speed must be between 0.7 and 1.2" }
            val code = language.orEmpty().trim().substringBefore('-').substringBefore('_').lowercase()
            return buildJsonObject {
                put("model_id", model)
                put("text", text)
                if (speed != null && provider.supportsSpeed(model)) {
                    putJsonObject("voice_settings") { put("speed", speed) }
                }
                if (model != "eleven_multilingual_v2" && (code.matches(Regex("[a-z]{2}")) || code == "fil" || code == "yue")) {
                    put("language_code", code)
                }
            }.toString()
        }
        require(format in setOf("pcm", "wav", "mp3")) { "Unsupported voice output format." }
        require(speed == null || speed in .5f..2f) { "Voice speed must be between 0.5 and 2" }
        return buildJsonObject {
            put("model", model)
            put("input", text)
            put("response_format", format)
            if (voice.isNotBlank()) put("voice", voice)
            if (speed != null && provider.supportsSpeed(model)) put("speed", speed)
            if (provider == CloudProvider.OPENAI && model.startsWith("gpt-4o-mini-tts") && instructions.isNotBlank()) {
                put("instructions", instructions)
            }
        }.toString()
    }
}
