package com.sal7one.transiber.byok

import org.json.JSONObject

/** Single-voice REST synthesis shared by the phone and connected Quest clients. No secrets here. */
internal object ElevenLabsVoice {
    const val DEFAULT_MODEL = "eleven_flash_v2_5"
    const val DEFAULT_VOICE = ""
    val models = listOf(DEFAULT_MODEL, "eleven_v4", "eleven_multilingual_v2", "eleven_v3")

    // ElevenLabs' suggested replacements for the retiring Sarah, George, Laura and Roger voices.
    // The wearer still chooses a voice explicitly. Availability depends on their account.
    val INFINITY_VOICES = mapOf(
        "Talia" to "OZ0L6eISlOejga3XjDFt",
        "Eldrin" to "6WwXjDDEMyNmFG95zycZ",
        "Elara" to "WQP7cQUF5aAS6Axh5yaa",
        "Darian" to "gOupLcAkjEnguROwi4oS",
    )

    class Request(val url: String, val body: String) {
        val header = "xi-api-key"
    }

    fun supportsSpeed(model: String) = model in setOf(DEFAULT_MODEL, "eleven_multilingual_v2", "eleven_flash_v2")

    fun supportsRest(model: String) = model !in setOf("eleven_v4_turbo", "eleven_v3_conversational")

    fun speech(model: String, voice: String, text: String, language: String? = null, speed: Float = 1f): Request {
        require(text.isNotBlank() && text.length <= 5000) { "Read aloud accepts 1–5000 characters" }
        require(voice.matches(Regex("[A-Za-z0-9_-]{1,200}"))) { "Enter an ElevenLabs voice ID." }
        require(model.matches(Regex("[A-Za-z0-9_.-]{1,200}")) && supportsRest(model)) {
            "Choose an ElevenLabs model for single-voice speech."
        }
        require(speed in .7f..1.2f) { "Voice speed must be between 0.7 and 1.2" }
        val body = JSONObject().put("model_id", model).put("text", text)
        if (supportsSpeed(model)) {
            body.put("voice_settings", JSONObject().put("speed", speed.toString().toDouble()))
        }
        // BCP 47 region and script subtags are not valid here. Let mixed-language previews auto-detect.
        val code = language.orEmpty().trim().substringBefore('-').substringBefore('_').lowercase()
        if (model != "eleven_multilingual_v2" && (code.matches(Regex("[a-z]{2}")) || code == "fil" || code == "yue")) {
            body.put("language_code", code)
        }
        return Request("https://api.elevenlabs.io/v1/text-to-speech/$voice?output_format=mp3_44100_128", body.toString())
    }
}
