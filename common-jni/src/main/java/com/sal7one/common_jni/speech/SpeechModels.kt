package com.sal7one.common_jni.speech

import com.sal7one.hearth.core.models.TinyAsrCatalog

/** Runtime identity is separate from model format: arbitrary ONNX/GGUF files are not ASR models. */
enum class SpeechBackend(val id: String) {
    MOONSHINE("moonshine"), QWEN3_ASR("qwen3_asr"), OMNILINGUAL_CTC("omnilingual_ctc"), PHONON("phonon"), TRANSCRIBEPSY("transcribepsy"), NEMOTRON_3_5("nemotron_3_5"),
    COHERE("cohere_asr"), COHERE_V2("cohere_v2"), FUNASR_MLT("funasr_mlt_nano"), VOXTRAL_REALTIME("voxtral_realtime"), AUDAR("audar_mtmd"), OWSM("owsm"), TINYASR("tinyasr"),
    PARAKEET("parakeet"), TSTT("tstt");

    /** Declared adapter combinations. Call SpeechRuntime.availability to check the installed build. */
    fun supports(acceleration: SpeechAcceleration): Boolean = when (acceleration) {
        SpeechAcceleration.CPU -> true
        SpeechAcceleration.VULKAN -> this == TRANSCRIBEPSY || this == COHERE || this == COHERE_V2 ||
            this == FUNASR_MLT || this == VOXTRAL_REALTIME
        SpeechAcceleration.OPENCL -> this == TRANSCRIBEPSY
    }
}
enum class SpeechStreamingKind { UTTERANCE_WINDOWED, CACHE_AWARE }
enum class SpeechAcceleration(val id: String) { CPU("cpu"), VULKAN("vulkan"), OPENCL("opencl") }
enum class SpeechProfile(val id: String, val backend: SpeechBackend) {
    MOONSHINE_TINY_EN("moonshine-tiny-en-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_BASE_EN("moonshine-base-en-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_BASE_AR("moonshine-base-ar-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_BASE_ES("moonshine-base-es-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_TINY_JA("moonshine-tiny-ja-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_TINY_KO("moonshine-tiny-ko-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_BASE_JA("moonshine-base-ja-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_BASE_UK("moonshine-base-uk-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_BASE_VI("moonshine-base-vi-v2", SpeechBackend.MOONSHINE),
    MOONSHINE_BASE_ZH("moonshine-base-zh-v2", SpeechBackend.MOONSHINE),
    QWEN3_ASR_0_6B("qwen3-asr-0.6b", SpeechBackend.QWEN3_ASR),
    QWEN3_ASR_1_7B("qwen3-asr-1.7b", SpeechBackend.QWEN3_ASR),
    OMNILINGUAL_CTC_300M_V2("omnilingual-ctc-300m-v2-int8", SpeechBackend.OMNILINGUAL_CTC),
    PHONON_2("phonon-2", SpeechBackend.PHONON),
    PHONON_2_5("phonon-2.5", SpeechBackend.PHONON),
    TRANSCRIBEPSY_250M_EU_SUB("transcribepsy-250m-eu-sub-q8", SpeechBackend.TRANSCRIBEPSY),
    NEMOTRON_3_5_ASR_0_6B("nemotron-3.5-asr-0.6b", SpeechBackend.NEMOTRON_3_5),
    COHERE_ARABIC_07_2026("cohere-transcribe-arabic-07-2026", SpeechBackend.COHERE),
    COHERE_TRANSCRIBE_2_NANO("cohere-transcribe-2.0-nano", SpeechBackend.COHERE_V2),
    COHERE_TRANSCRIBE_2("cohere-transcribe-2.0", SpeechBackend.COHERE_V2),
    COHERE_NEMOTRON_SPEAKERS("cohere-nano-nemotron-3-speakers", SpeechBackend.COHERE_V2),
    FUNASR_MLT_NANO_2512("fun-asr-mlt-nano-2512", SpeechBackend.FUNASR_MLT),
    VOXTRAL_MINI_REALTIME_2602("voxtral-mini-4b-realtime-2602", SpeechBackend.VOXTRAL_REALTIME),
    AUDAR_ASR_V1_FLASH("audar-asr-v1-flash", SpeechBackend.AUDAR),
    OWSM_V4_BASE_102M("owsm-v4-base-102m", SpeechBackend.OWSM),
    TINYASR_AM("tinyasr-am", SpeechBackend.TINYASR),
    TINYASR_AR("tinyasr-ar", SpeechBackend.TINYASR),
    TINYASR_BE("tinyasr-be", SpeechBackend.TINYASR),
    TINYASR_BG_SR_HR_BS_SL_MK("tinyasr-bg-sr-hr-bs-sl-mk", SpeechBackend.TINYASR),
    TINYASR_BN("tinyasr-bn", SpeechBackend.TINYASR),
    TINYASR_EL("tinyasr-el", SpeechBackend.TINYASR),
    TINYASR_EN_ES_IT_PT("tinyasr-en-es-it-pt", SpeechBackend.TINYASR),
    TINYASR_EN_FA("tinyasr-en-fa", SpeechBackend.TINYASR),
    TINYASR_EN_KM("tinyasr-en-km", SpeechBackend.TINYASR),
    TINYASR_EN_RU_UK("tinyasr-en-ru-uk", SpeechBackend.TINYASR),
    TINYASR_FA("tinyasr-fa", SpeechBackend.TINYASR),
    TINYASR_FR_DE("tinyasr-fr-de", SpeechBackend.TINYASR),
    TINYASR_GU_BN_PA_SI_OR_AS("tinyasr-gu-bn-pa-si-or-as", SpeechBackend.TINYASR),
    TINYASR_HE("tinyasr-he", SpeechBackend.TINYASR),
    TINYASR_HI_MR_UR("tinyasr-hi-mr-ur", SpeechBackend.TINYASR),
    TINYASR_HU_FI_ET("tinyasr-hu-fi-et", SpeechBackend.TINYASR),
    TINYASR_ID_MS("tinyasr-id-ms", SpeechBackend.TINYASR),
    TINYASR_JA("tinyasr-ja", SpeechBackend.TINYASR),
    TINYASR_KA_HY("tinyasr-ka-hy", SpeechBackend.TINYASR),
    TINYASR_KK_KY("tinyasr-kk-ky", SpeechBackend.TINYASR),
    TINYASR_KO("tinyasr-ko", SpeechBackend.TINYASR),
    TINYASR_KU("tinyasr-ku", SpeechBackend.TINYASR),
    TINYASR_LT_LV("tinyasr-lt-lv", SpeechBackend.TINYASR),
    TINYASR_MN("tinyasr-mn", SpeechBackend.TINYASR),
    TINYASR_MY("tinyasr-my", SpeechBackend.TINYASR),
    TINYASR_NL_SV_NO_DA_IS_AF("tinyasr-nl-sv-no-da-is-af", SpeechBackend.TINYASR),
    TINYASR_PL_CS_SK("tinyasr-pl-cs-sk", SpeechBackend.TINYASR),
    TINYASR_RO_SQ("tinyasr-ro-sq", SpeechBackend.TINYASR),
    TINYASR_TA_TE_KN_ML("tinyasr-ta-te-kn-ml", SpeechBackend.TINYASR),
    TINYASR_TG("tinyasr-tg", SpeechBackend.TINYASR),
    TINYASR_TH_LO("tinyasr-th-lo", SpeechBackend.TINYASR),
    TINYASR_TK("tinyasr-tk", SpeechBackend.TINYASR),
    TINYASR_TR_AZ("tinyasr-tr-az", SpeechBackend.TINYASR),
    TINYASR_TT_BA("tinyasr-tt-ba", SpeechBackend.TINYASR),
    TINYASR_UZ("tinyasr-uz", SpeechBackend.TINYASR),
    TINYASR_VI("tinyasr-vi", SpeechBackend.TINYASR),
    TINYASR_YUE("tinyasr-yue", SpeechBackend.TINYASR),
    TINYASR_ZH("tinyasr-zh", SpeechBackend.TINYASR),
    PARAKEET_110M("parakeet-tdt-ctc-110m", SpeechBackend.PARAKEET),
    PARAKEET_UNIFIED_EN("parakeet-unified-en-0.6b", SpeechBackend.PARAKEET),
    COHERE_TRANSCRIBE_2_NANO_Q8("cohere-transcribe-2.0-nano-q8", SpeechBackend.COHERE_V2),
    TSTT_PARAKEET_110M("tstt-parakeet-110m", SpeechBackend.TSTT),
    TSTT_CONFORMER_SMALL("tstt-conformer-small", SpeechBackend.TSTT),
    TSTT_COHERE_NANO_Q8("tstt-cohere-nano-q8", SpeechBackend.TSTT);

    /** Leave enough time to benefit from a preview before decoding the full utterance. */
    fun supportsParakeetDrafts(maxUtteranceMs: Int): Boolean = when (this) {
        PARAKEET_110M -> maxUtteranceMs >= 2_000
        PARAKEET_UNIFIED_EN -> maxUtteranceMs >= 4_000
        else -> false
    }

    /** Monolingual checkpoints carry their source identity even when the caller chooses Auto. */
    val fixedSourceLanguage: String? get() = when (this) {
        MOONSHINE_TINY_EN, MOONSHINE_BASE_EN, PHONON_2, PARAKEET_110M, PARAKEET_UNIFIED_EN,
        TSTT_PARAKEET_110M, TSTT_CONFORMER_SMALL -> "en"
        MOONSHINE_BASE_AR -> "ar"
        MOONSHINE_BASE_ES -> "es"
        MOONSHINE_TINY_JA, MOONSHINE_BASE_JA -> "ja"
        MOONSHINE_TINY_KO -> "ko"
        MOONSHINE_BASE_UK -> "uk"
        MOONSHINE_BASE_VI -> "vi"
        MOONSHINE_BASE_ZH -> "zh"
        else -> if (backend == SpeechBackend.TINYASR) tinyPack.languages.singleOrNull() else null
    }

    private val tinyPack get() = checkNotNull(TinyAsrCatalog.find(id))

    // Preserve distinct scripts and dialects supported by the recognizer before reducing a locale to its base.
    private fun recognitionLanguage(selection: String): String {
        return if (backend == SpeechBackend.TINYASR) selection.trim().lowercase(java.util.Locale.ROOT).replace('_', '-')
        else SpeechLanguage.normalize(selection)
    }

    /** A fixed-language model declares its language; this does not add a decoder language hint. */
    internal fun runtimeSourceLanguage(selection: String): String {
        val source = recognitionLanguage(selection)
        return if (source == "auto") fixedSourceLanguage ?: source else source
    }

    /** Recognition selection, including Auto, is validated consistently by UI/imports/runtime. */
    fun acceptsSource(selection: String): Boolean {
        val code = recognitionLanguage(selection)
        return if (code == "auto") capabilities.automaticSourceLanguage
        else code in capabilities.sourceLanguages
    }

    private fun fixedLanguageCapabilities() = SpeechCapabilities(
        streaming = SpeechStreamingKind.UTTERANCE_WINDOWED,
        partialResults = false, sourceLanguages = setOf(requireNotNull(fixedSourceLanguage)),
        sourceLanguageHints = emptySet(), configurableThreads = true,
    )

    val capabilities: SpeechCapabilities get() = when (backend) {
        SpeechBackend.MOONSHINE, SpeechBackend.PARAKEET -> fixedLanguageCapabilities()
        SpeechBackend.TSTT -> if (this == TSTT_COHERE_NANO_Q8) cohereCapabilities() else fixedLanguageCapabilities()
        SpeechBackend.QWEN3_ASR -> SpeechCapabilities(
            streaming = SpeechStreamingKind.UTTERANCE_WINDOWED,
            partialResults = false, sourceLanguages = QWEN_LANGUAGES, sourceLanguageHints = QWEN_LANGUAGES,
            configurableThreads = true,
        )
        SpeechBackend.OMNILINGUAL_CTC -> SpeechCapabilities(
            streaming = SpeechStreamingKind.UTTERANCE_WINDOWED,
            partialResults = false, sourceLanguages = setOf("en", "ar", "ru", "zh"), sourceLanguageHints = emptySet(),
            configurableThreads = true,
        )
        SpeechBackend.TINYASR -> tinyPack.languages.toSet().let { languages ->
            SpeechCapabilities(SpeechStreamingKind.CACHE_AWARE, true, languages, languages,
                configurableThreads = true, automaticSourceLanguage = languages.size == 1)
        }
        SpeechBackend.PHONON -> SpeechCapabilities(
            streaming = SpeechStreamingKind.UTTERANCE_WINDOWED,
            partialResults = false,
            sourceLanguages = if (this == PHONON_2_5) PHONON_25_LANGUAGES else setOf("en"),
            // The transducer has no decoder language hint or language-identification output.
            sourceLanguageHints = emptySet(),
            configurableThreads = true,
        )
        SpeechBackend.TRANSCRIBEPSY -> SpeechCapabilities(
            streaming = SpeechStreamingKind.UTTERANCE_WINDOWED,
            partialResults = false, sourceLanguages = setOf("en", "nl", "fr", "de", "it", "pl", "pt", "es"),
            sourceLanguageHints = emptySet(), configurableThreads = true,
        )
        SpeechBackend.COHERE -> SpeechCapabilities(SpeechStreamingKind.UTTERANCE_WINDOWED, false,
            setOf("ar", "en"), setOf("ar", "en"), true, automaticSourceLanguage = false)
        // Transcribe 2 does not return a detected source code to the translation stage.
        SpeechBackend.COHERE_V2 -> cohereCapabilities()
        SpeechBackend.AUDAR, SpeechBackend.OWSM -> SpeechCapabilities(SpeechStreamingKind.UTTERANCE_WINDOWED, false,
            setOf("ar", "en"), setOf("ar", "en"), true)
        SpeechBackend.FUNASR_MLT -> SpeechCapabilities(SpeechStreamingKind.UTTERANCE_WINDOWED, false,
            FUN_LANGUAGES, FUN_LANGUAGES, true)
        SpeechBackend.VOXTRAL_REALTIME -> SpeechCapabilities(SpeechStreamingKind.UTTERANCE_WINDOWED, true,
            "ar en fr es de ru zh ja it pt nl hi ko".split(' ').toSet(), emptySet(), true)
        SpeechBackend.NEMOTRON_3_5 -> SpeechCapabilities(
            streaming = SpeechStreamingKind.CACHE_AWARE,
            partialResults = true, sourceLanguages = NEMO_LANGUAGES, sourceLanguageHints = NEMO_LANGUAGES,
            configurableThreads = false,
        )
    }

    companion object {
        fun fromId(id: String): SpeechProfile = entries.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Unsupported speech model profile: $id")
        private val FUN_LANGUAGES = "ar en zh yue ja ko vi id th ms fil hi bg hr cs da nl et fi el hu ga lv lt mt pl pt ro sk sl sv".split(' ').toSet()
        private val COHERE_V2_LANGUAGES = "en fr de it es pt el nl pl zh ja ko vi ar".split(' ').toSet()
        private fun cohereCapabilities() = SpeechCapabilities(SpeechStreamingKind.UTTERANCE_WINDOWED, false,
            COHERE_V2_LANGUAGES, COHERE_V2_LANGUAGES, true, automaticSourceLanguage = false)
        private val PHONON_25_LANGUAGES = "en es fr de it pt nl pl ru uk ro cs sk bg hr sv da fi et lv lt hu sl mt el".split(' ').toSet()
        private val QWEN_LANGUAGES = "zh en yue ar de fr es pt id it ko ru th vi ja tr hi ms nl sv da fi pl cs fil fa el hu mk ro".split(' ').toSet()
        // Excludes NVIDIA's adaptation-only languages, which need fine-tuning.
        private val NEMO_LANGUAGES = "en es fr it pt nl de tr ru ar hi ja ko vi uk pl sv cs nb da bg fi hr sk zh hu ro et".split(' ').toSet()
    }
}
/** Recognition coverage and explicit language control are separate facts per runtime. */
data class SpeechSourceLanguage(val code: String, val canForce: Boolean)

data class SpeechCapabilities(
    val streaming: SpeechStreamingKind,
    val partialResults: Boolean,
    val sourceLanguages: Set<String>,
    val sourceLanguageHints: Set<String>,
    val configurableThreads: Boolean,
    val automaticSourceLanguage: Boolean = true,
) {
    val languages: List<SpeechSourceLanguage> get() = sourceLanguages.map { SpeechSourceLanguage(it, it in sourceLanguageHints) }
    val sampleRate: Int get() = 16000
    val channels: Int get() = 1
    val translationTargets: Set<String> get() = emptySet()
    val wordTimestamps: Boolean get() = false
}

data class SpeechOptions(
    /** Spoken language, never the requested translation language. */
    val sourceLanguage: String = "auto",
    /** Per-session CPU budget; null selects the backend default. NeMo exposes no thread-count option. */
    val numThreads: Int? = null,
    /** Nemotron lookahead: 0/1/3/6/13 frames, each 80ms. Not total caption latency. */
    val rightContext: Int = 3,
    /** Maximum utterance window; Nemotron forces a decoder endpoint while retaining loaded weights. */
    val maxUtteranceMs: Int = 4000,
    val silenceMs: Int = 600,
    val silenceThresholdDb: Float = -45f,
    /** Optional GPU engines are loaded only after explicit selection, never by CPU availability probes. */
    val acceleration: SpeechAcceleration = SpeechAcceleration.CPU,
    /** Writable app-private cache for compiled Adreno kernels. Only used by the explicit OpenCL runtime. */
    val gpuCacheDirectory: java.io.File? = null,
    /** Live overlay only. File recognition and throughput benchmarks retain final-only output. */
    val parakeetDrafts: Boolean = false,
) {
    internal fun validate(profile: SpeechProfile) {
        require(numThreads == null || numThreads in 1..8) { "numThreads must be in 1..8" }
        require(numThreads == null || profile.capabilities.configurableThreads) { "Nemotron runtime does not expose per-session thread control" }
        require(rightContext in setOf(0, 1, 3, 6, 13)) { "rightContext must be 0, 1, 3, 6 or 13" }
        require(maxUtteranceMs in 1000..15000 && maxUtteranceMs % 20 == 0) { "maxUtteranceMs must be 1000..15000 in 20ms frames" }
        require(silenceMs in 200..2000 && silenceMs % 20 == 0) { "silenceMs must be 200..2000 in 20ms frames" }
        require(silenceThresholdDb.isFinite() && silenceThresholdDb in -100f..-10f) { "Invalid silenceThresholdDb" }
        require(profile.backend.supports(acceleration)) {
            "Unsupported speech backend acceleration"
        }
        require(profile.acceptsSource(sourceLanguage)) {
            "${profile.id} does not support this source-language selection: $sourceLanguage"
        }
    }
}

/** Normalize provider language names/locales without claiming an unknown language is English. */
object SpeechLanguage {
    private val names = "chinese:zh english:en cantonese:yue arabic:ar german:de french:fr spanish:es portuguese:pt indonesian:id italian:it korean:ko russian:ru thai:th vietnamese:vi japanese:ja turkish:tr hindi:hi malay:ms dutch:nl swedish:sv danish:da finnish:fi polish:pl czech:cs filipino:fil persian:fa greek:el hungarian:hu macedonian:mk romanian:ro mandarin:zh"
        .split(' ').associate { it.substringBefore(':') to it.substringAfter(':') }
    fun normalize(value: String): String {
        val v = value.trim().lowercase(java.util.Locale.ROOT).replace('_', '-')
        return names[v] ?: v.substringBefore('-')
    }
    internal fun nemoLocale(value: String): String {
        val explicit = value.trim().replace('_', '-')
        val localeVariants = listOf("en-US", "en-GB", "es-US", "es-ES", "fr-FR", "fr-CA", "pt-BR", "pt-PT")
        localeVariants.firstOrNull { it.equals(explicit, ignoreCase = true) }?.let { return it }
        val normalized = normalize(value)
        if (normalized == "auto") return "auto"
        val overrides = mapOf("en" to "en-US", "es" to "es-ES", "fr" to "fr-FR", "pt" to "pt-PT", "ar" to "ar-AR", "zh" to "zh-CN", "ja" to "ja-JP", "ko" to "ko-KR", "hi" to "hi-IN", "uk" to "uk-UA", "vi" to "vi-VN", "cs" to "cs-CZ", "sv" to "sv-SE", "da" to "da-DK", "nb" to "nb-NO", "et" to "et-EE")
        return overrides[normalized] ?: "$normalized-${normalized.uppercase(java.util.Locale.ROOT)}"
    }
}

/** A successfully linked adapter still needs a verified model and a successful [SpeechRuntime.open]. */
data class SpeechAvailability @JvmOverloads constructor(
    val backend: SpeechBackend,
    val available: Boolean,
    val revision: String?,
    val error: String?,
    val acceleration: SpeechAcceleration = SpeechAcceleration.CPU,
    val abiVersion: Int? = null,
    /** Contract of a paired profile only. Zero for plain ASR, backend-only probes or a failed probe. */
    val speakerLabelLimit: Int = 0,
)
data class SpeechTranscript(
    val utteranceId: Long,
    val revision: Long,
    val text: String,
    val sourceLanguage: String?,
    val isFinal: Boolean,
    /** Position in the captured audio. This is not a word-alignment timestamp. */
    val audioEndSamples: Long,
    val speaker: Int? = null,
)
/**
 * Decode-side backlog reported by an asynchronous utterance backend. Absent for
 * backends that decode synchronously inside accept().
 */
data class SpeechBacklog(
    val pendingSamples: Long = 0,
    val droppedSamples: Long = 0,
    val decodedSamples: Long = 0,
    val inferenceNanos: Long = 0,
    val decodeFailures: Long = 0,
    val lastError: String? = null,
)
data class SpeechUpdate(
    val transcripts: List<SpeechTranscript>,
    val acceptedSamples: Long,
    val inferenceNanos: Long,
    val backlog: SpeechBacklog? = null,
)
