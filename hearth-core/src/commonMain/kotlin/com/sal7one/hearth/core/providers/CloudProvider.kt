package com.sal7one.hearth.core.providers

/** Source-controlled presets. A client still has to opt into a network session and supply its own transport. */
enum class CloudProvider(
    val label: String,
    val root: String,
    val sttModels: List<String>,
    val ttsModels: List<String>,
    val defaultVoice: String,
    val translationModel: String?,
) {
    OPENAI("OpenAI", "https://api.openai.com/v1",
        listOf(OPENAI_TRANSCRIBE, "whisper-1"),
        listOf("gpt-4o-mini-tts", "tts-1", "tts-1-hd"), "coral", "gpt-6-luna"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1",
        listOf("openai/whisper-large-v3-turbo", "openai/whisper-1", "nvidia/nemotron-3.5-asr-streaming-multilingual-0.6b"),
        listOf("google/gemini-3.8-flash-lite-tts", "google/gemini-3.8-flash-tts"), "Kore", "openai/gpt-6-luna"),
    ELEVENLABS("ElevenLabs", "https://api.elevenlabs.io/v1",
        listOf("scribe_v3", "scribe_v2"),
        listOf("eleven_flash_v2_5", "eleven_v4", "eleven_multilingual_v2", "eleven_v3"), "", null);

    val authHeader get() = if (this == ELEVENLABS) "xi-api-key" else "Authorization"

    /** Reject common copy/paste mixups without requiring a particular prefix for every account. */
    fun validateKey(key: String) {
        val mismatch = when (this) {
            OPENAI -> key.startsWith("sk-or-") || key.startsWith("sk_")
            OPENROUTER -> key.startsWith("sk_") || (key.startsWith("sk-") && !key.startsWith("sk-or-"))
            ELEVENLABS -> key.startsWith("sk-")
        }
        require(!mismatch && key.length in 1..1024 && key.all { it.code in 33..126 }) { "Enter a valid $label key." }
    }

    fun authorization(key: String): String {
        validateKey(key)
        return if (this == ELEVENLABS) key else "Bearer $key"
    }

    fun transcriptionUrl() = if (this == ELEVENLABS) "$root/speech-to-text" else "$root/audio/transcriptions"

    fun synthesisUrl(voice: String, format: String): String {
        if (this != ELEVENLABS) return "$root/audio/speech"
        require(voice.matches(voiceId)) { "Enter an ElevenLabs voice ID." }
        require(format in setOf("mp3_44100_128", "wav_24000")) { "Unsupported voice output format." }
        return "$root/text-to-speech/$voice?output_format=$format"
    }

    fun voiceOptions(model: String): Map<String, String> = when {
        this == ELEVENLABS -> infinity
        this == OPENROUTER && model.startsWith("google/gemini-") -> gemini
        this == OPENROUTER && !model.startsWith("openai/") -> emptyMap()
        model.removePrefix("openai/") in setOf("tts-1", "tts-1-hd") -> classic
        else -> openAi
    }

    fun supportsSpeed(model: String): Boolean = when (this) {
        OPENAI -> true
        OPENROUTER -> model.startsWith("openai/")
        ELEVENLABS -> model in setOf("eleven_flash_v2_5", "eleven_multilingual_v2", "eleven_flash_v2")
    }

    fun supportsRest(model: String): Boolean = this != ELEVENLABS ||
        model !in setOf("eleven_v4_turbo", "eleven_v3_conversational")

    companion object {
        private val voiceId = Regex("[A-Za-z0-9_-]{1,200}")
        private val infinity = mapOf("Talia" to "OZ0L6eISlOejga3XjDFt", "Eldrin" to "6WwXjDDEMyNmFG95zycZ",
            "Elara" to "WQP7cQUF5aAS6Axh5yaa", "Darian" to "gOupLcAkjEnguROwi4oS")
        private val classic = listOf("alloy", "echo", "fable", "onyx", "nova", "shimmer").associateWith { it }
        private val openAi = listOf("alloy", "ash", "ballad", "coral", "echo", "fable", "nova", "onyx",
            "sage", "shimmer", "verse", "marin", "cedar").associateWith { it }
        private val gemini = listOf("Zephyr", "Puck", "Charon", "Kore", "Fenrir", "Leda", "Orus", "Aoede",
            "Callirrhoe", "Autonoe", "Enceladus", "Iapetus", "Umbriel", "Algieba", "Despina", "Erinome",
            "Algenib", "Rasalgethi", "Laomedeia", "Achernar", "Alnilam", "Schedar", "Gacrux", "Pulcherrima",
            "Achird", "Zubenelgenubi", "Vindemiatrix", "Sadachbia", "Sadaltager", "Sulafat").associateWith { it }
    }
}

const val OPENAI_TRANSCRIBE = "gpt-transcribe"
const val SCRIBE_LIVE = "scribe_v3_live"
const val SCRIBE_REALTIME = "scribe_v2_realtime"
