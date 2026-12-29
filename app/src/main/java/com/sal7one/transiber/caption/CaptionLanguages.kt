package com.sal7one.transiber.caption

import com.sal7one.transiber.R as UiR
import com.sal7one.transiber.i18n.UiMessage
import com.sal7one.common_jni.language.LanguageCatalog
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.common_jni.speech.SpeechLanguage
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.transiber.byok.CloudSpeechLanguages
import com.sal7one.transiber.byok.CloudConfigStore.SttMode
import com.sal7one.transiber.byok.OpenAiAudioClient

/** Picker options come from recognition + adapter capabilities, never the display-name catalog. */
data class CaptionLanguageChoices(
    val codes: Set<String>,
    val note: String,
    val languages: List<com.sal7one.common_jni.speech.SpeechSourceLanguage> = emptyList(),
    /** A provider-validated code field, not an assertion that every ISO language is supported. */
    val allowsLanguageCode: Boolean = false,
    val localizedNote: UiMessage? = null,
) {
    constructor(codes: Set<String>, note: UiMessage,
        languages: List<com.sal7one.common_jni.speech.SpeechSourceLanguage> = emptyList(),
        allowsLanguageCode: Boolean = false) : this(codes, note.toString(), languages, allowsLanguageCode, note)
    val allowsSelection: Boolean get() = codes.size > 1 || allowsLanguageCode
    fun accepts(code: String): Boolean = code in codes ||
        (allowsLanguageCode && CloudSpeechLanguages.isExplicitLanguageCode(code))
    fun customCode(query: String): String? = query.trim().lowercase(java.util.Locale.ROOT)
        .takeIf { allowsLanguageCode && CloudSpeechLanguages.isExplicitLanguageCode(it) && it !in codes }
    fun pickerCodes(selected: String): Set<String> = if (accepts(selected)) codes + selected else codes
}

/** The actual selected model, resolved identically before start and in both settings surfaces. */
data class CaptionLanguageModel(val id: String, val label: String = id, val whisperVocabulary: Int? = null,
    /** Present only for a verified language-specific package. Never inferred from its filename. */
    val fixedSourceLanguage: String? = null)

object CaptionLanguages {
    val openAiTranslation: CaptionLanguageChoices get() = CaptionLanguageChoices(
        CloudSpeechLanguages.openAiTranslationSuggestions,
        UiMessage(UiR.string.capability_note_ace2e8aaad, "OpenAI checks the requested language when you connect. This list shows language names, not guaranteed model coverage. Search by name or enter a 2–3 letter language code."),
        allowsLanguageCode = true,
    )
    private fun hinted(label: String, codes: Set<String>, explanation: UiMessage) = CaptionLanguageChoices(
        codes + "auto", UiMessage(UiR.string.capability_note_c1aacd9629, "%1\$s · %2\$s", listOf(label, explanation)),
        codes.map { com.sal7one.common_jni.speech.SpeechSourceLanguage(it, true) })
    private fun automatic(label: String, explanation: UiMessage) = CaptionLanguageChoices(setOf("auto"), UiMessage(UiR.string.capability_note_c1aacd9629, "%1\$s · %2\$s", listOf(label, explanation)))

    fun source(config: CaptionOverlayConfig, cloudMode: SttMode,
        model: CaptionLanguageModel = CaptionLanguageModel(config.modelId)): CaptionLanguageChoices = when (config.engine) {
        CaptionEngineChoice.MOONSHINE -> {
            val profile = SpeechProfile.entries.firstOrNull { it.id == model.id && it.backend == com.sal7one.common_jni.speech.SpeechBackend.MOONSHINE }
            val language = profile?.fixedSourceLanguage ?: model.fixedSourceLanguage
            if (language == null) automatic(model.label, UiMessage(UiR.string.model_fixed_language_unknown,
                "Import or select a verified model to see its spoken language."))
            else CaptionLanguageChoices(setOf(language), UiMessage(UiR.string.model_fixed_language_note,
                "%1\$s recognizes %2\$s only. Change the model to change the spoken language.",
                listOf(model.label, com.sal7one.common_jni.translation.TranslationLanguages.label(language))),
                listOf(com.sal7one.common_jni.speech.SpeechSourceLanguage(language, false)))
        }
        CaptionEngineChoice.TINYASR -> {
            val pack = TinyAsrCatalog.find(model.id)
            if (pack == null) automatic(model.label, UiMessage(UiR.string.model_fixed_language_unknown,
                "Import or select a verified model to see its spoken language."))
            else {
                val capabilities = SpeechProfile.fromId(pack.id).capabilities
                CaptionLanguageChoices(capabilities.sourceLanguages, UiMessage(UiR.string.speech_tinyasr_note,
                    "Choose one spoken language from the installed pack. TinyASR streams captions on your device with Silero VAD."),
                    capabilities.languages)
            }
        }
        CaptionEngineChoice.TSTT -> {
            val profile = TsttCatalog.find(model.id)?.profile
            if (profile == null) automatic(model.label, UiMessage(UiR.string.model_fixed_language_unknown,
                "Import or select a verified model to see its spoken language."))
            else CaptionLanguageChoices(profile.capabilities.sourceLanguages,
                UiMessage(UiR.string.speech_tstt_note, CaptionEngineChoice.TSTT.explanation), profile.capabilities.languages)
        }
        CaptionEngineChoice.PARAKEET -> CaptionLanguageChoices(
            SpeechProfile.PARAKEET_110M.capabilities.sourceLanguages,
            UiMessage(UiR.string.speech_parakeet_note, CaptionEngineChoice.PARAKEET.explanation),
            SpeechProfile.PARAKEET_110M.capabilities.languages)
        CaptionEngineChoice.PHONON -> when (model.id) {
            SpeechProfile.PHONON_2.id -> CaptionLanguageChoices(setOf("en"), UiMessage(UiR.string.model_phonon_language_note,
                "Phonon 2 · This model recognizes English only. No automatic language detection or override is needed."),
                SpeechProfile.PHONON_2.capabilities.languages)
            SpeechProfile.PHONON_2_5.id -> CaptionLanguageChoices(SpeechProfile.PHONON_2_5.capabilities.sourceLanguages + "auto",
                UiMessage(UiR.string.model_phonon_25_language_note,
                    "Phonon 2.5 · 25 European languages. Choose a known spoken language for translation; this labels the recognized text and does not force the decoder. Auto provides original captions with an unknown source. Arabic and Chinese speech are not supported."),
                SpeechProfile.PHONON_2_5.capabilities.languages)
            else -> automatic(model.label, UiMessage(UiR.string.model_fixed_language_unknown,
                "Import or select a verified model to see its spoken language."))
        }
        CaptionEngineChoice.OMNILINGUAL -> {
            val capabilities = SpeechProfile.OMNILINGUAL_CTC_300M_V2.capabilities
            CaptionLanguageChoices(capabilities.sourceLanguages + "auto",
                UiMessage(UiR.string.model_omnilingual_language_note,
                    "Omnilingual CTC · The model cannot force a spoken language. Choose a known source to label captions for translation; recognition still detects automatically. Auto is CC-only when the source is unknown."),
                capabilities.languages)
        }
        CaptionEngineChoice.TRANSCRIBEPSY -> {
            val capabilities = SpeechProfile.TRANSCRIBEPSY_250M_EU_SUB.capabilities
            CaptionLanguageChoices(capabilities.sourceLanguages + "auto",
                UiMessage(UiR.string.model_transcribepsy_language_note,
                    "TranscribePsy · Eight European languages, with final text after short utterances. Choose a known source for translation; this does not force recognition. Auto keeps the source unknown and provides original captions only."),
                capabilities.languages)
        }
        CaptionEngineChoice.COHERE -> CaptionLanguageChoices(setOf("ar", "en"),
            UiMessage(UiR.string.speech_cohere_note, "Cohere Arabic · Choose Arabic or English. Automatic language detection is unavailable."),
            SpeechProfile.COHERE_ARABIC_07_2026.capabilities.languages)
        CaptionEngineChoice.COHERE_V2 -> CaptionLanguageChoices(
            SpeechProfile.COHERE_TRANSCRIBE_2_NANO.capabilities.sourceLanguages,
            UiMessage(UiR.string.speech_cohere_v2_note, "Choose one of 14 spoken languages. Nano uses less memory. The Nemotron 3 option adds up to eight numbered speakers."),
            SpeechProfile.COHERE_TRANSCRIBE_2_NANO.capabilities.languages)
        CaptionEngineChoice.AUDAR -> hinted("Audar Flash", setOf("ar", "en"),
            UiMessage(UiR.string.speech_audar_note, "Audar Flash · Auto or explicit Arabic/English; final captions after bounded utterances. Requires decoder and BF16 audio encoder. Phone quality and speed are unverified."))
        CaptionEngineChoice.OWSM -> hinted("OWSM v4 Base", setOf("ar", "en"),
            UiMessage(UiR.string.speech_owsm_note, "OWSM v4 Base · Experimental compact model. Auto or explicit Arabic/English; utterance finals. Host Arabic examples contain substantial errors; phone quality and speed are unverified."))
        CaptionEngineChoice.FUNASR_MLT -> hinted("Fun-ASR MLT Nano", SpeechProfile.FUNASR_MLT_NANO_2512.capabilities.sourceLanguageHints,
            UiMessage(UiR.string.speech_funasr_note, "Fun-ASR MLT Nano · Multilingual utterance captions, including Arabic and English. Auto or an explicit spoken language."))
        CaptionEngineChoice.VOXTRAL -> CaptionLanguageChoices(SpeechProfile.VOXTRAL_MINI_REALTIME_2602.capabilities.sourceLanguages + "auto",
            UiMessage(UiR.string.speech_voxtral_note, "Voxtral Realtime · Recognition accepts no language hint. Choose a known source to label text for translation; Auto leaves the source unknown. Bounded windowed partials; phone performance is unverified."),
            SpeechProfile.VOXTRAL_MINI_REALTIME_2602.capabilities.languages)
        CaptionEngineChoice.NEMOTRON, CaptionEngineChoice.QWEN -> {
            val profile = if (config.engine == CaptionEngineChoice.NEMOTRON) SpeechProfile.NEMOTRON_3_5_ASR_0_6B
                else if (model.id == SpeechProfile.QWEN3_ASR_1_7B.id) SpeechProfile.QWEN3_ASR_1_7B else SpeechProfile.QWEN3_ASR_0_6B
            val capabilities = profile.capabilities
            CaptionLanguageChoices(capabilities.languages.filter { it.canForce }.map { it.code }.toSet() + "auto",
                UiMessage(UiR.string.capability_note_492861ff93, "%1\$s · Choose a language to bypass automatic language selection, or choose Auto. Only languages supported by this model and runtime are listed.", listOf(profile.label)), capabilities.languages)
        }
        CaptionEngineChoice.VOSK -> if (model.fixedSourceLanguage != null) CaptionLanguageChoices(setOf(model.fixedSourceLanguage),
            UiMessage(UiR.string.model_fixed_language_note,
                "%1\$s recognizes %2\$s only. Change the model to change the spoken language.",
                listOf(model.label, com.sal7one.common_jni.translation.TranslationLanguages.label(model.fixedSourceLanguage))),
            listOf(com.sal7one.common_jni.speech.SpeechSourceLanguage(model.fixedSourceLanguage, false)))
        else CaptionLanguageChoices(setOf("model"),
            UiMessage(UiR.string.capability_note_8b97049ba5, "%1\$s · The installed model fixes the spoken language. Change the model to change language; automatic detection and language overrides are unavailable.", listOf(model.label.ifBlank { "Vosk" })))
        CaptionEngineChoice.WHISPER -> when (model.whisperVocabulary) {
            51864 -> CaptionLanguageChoices(setOf("en"), UiMessage(UiR.string.capability_note_302c201b8d, "%1\$s · English-only model. Spoken language is fixed to English; no detection is needed.", listOf(model.label)),
                listOf(com.sal7one.common_jni.speech.SpeechSourceLanguage("en", false)))
            51865, 51866 -> hinted(model.label, if (model.whisperVocabulary == 51865) LanguageCatalog.whisperCodes - "yue" else LanguageCatalog.whisperCodes,
                UiMessage(UiR.string.capability_note_6b9bbaddde, "Choose a language to skip detection, or choose Auto. Coverage comes from this model's vocabulary."))
            else -> automatic(model.label.ifBlank { "Whisper" }, UiMessage(UiR.string.capability_note_825ace0f79, "Language capabilities are unavailable until a supported model is imported. No language override will be sent."))
        }
        CaptionEngineChoice.CLOUD -> when {
            cloudMode == SttMode.STREAMING_SONIOX -> hinted("Soniox v6", CloudSpeechLanguages.sonioxCodes, UiMessage(UiR.string.capability_note_f03453f699, "Select a language hint, or Auto. A hint guides recognition; it does not prohibit other languages."))
            cloudMode == SttMode.STREAMING_ELEVENLABS -> hinted("ElevenLabs Scribe", CloudSpeechLanguages.scribeCodes, UiMessage(UiR.string.capability_note_a9bb5b597d, "Select a spoken-language hint, or Auto. Select a source explicitly when using the local translation bridge."))
            cloudMode == SttMode.STREAMING_ASSEMBLYAI -> automatic("AssemblyAI streaming", UiMessage(UiR.string.capability_note_8975a9a157, "Automatic source language only in this connection. There is no manual language control."))
            cloudMode == SttMode.STREAMING_OPENAI && captionTranslationRoute(config,cloudMode) == CaptionTranslationRoute.LIVE_TARGET -> automatic("OpenAI live translation", UiMessage(UiR.string.capability_note_1ffb589569, "Detects the spoken language automatically. This translation connection does not accept a source-language override."))
            cloudMode == SttMode.BATCH && captionTranslationRoute(config,cloudMode).sttToEnglish -> automatic(model.label.ifBlank { "Cloud audio translation" }, UiMessage(UiR.string.capability_note_e752f4c2db, "The audio-translation endpoint detects the source automatically; it accepts no language override."))
            cloudMode == SttMode.STREAMING_DEEPGRAM -> hinted("Deepgram Nova-3", CloudSpeechLanguages.deepgramCodes,
                UiMessage(UiR.string.capability_note_51deda856c, "Select the spoken language for dedicated recognition. Auto uses multilingual mode (55 languages)."))
            cloudMode == SttMode.STREAMING_OPENAI -> hinted("OpenAI gpt-live-transcribe", CloudSpeechLanguages.cloudTranscriptionCodes,
                UiMessage(UiR.string.capability_note_5715f3cacd, "Select the spoken language to send an explicit recognition hint, or choose Auto."))
            model.id == OpenAiAudioClient.DEFAULT_TRANSCRIPTION_MODEL || model.id.substringAfterLast('/') == "whisper-1" ||
                model.id.substringAfterLast('/').startsWith("whisper-large-v3") ||
                Regex("gpt-4o-(mini-)?transcribe(-[0-9]{4}-[0-9]{2}-[0-9]{2})?").matches(model.id.substringAfterLast('/')) -> hinted(model.label, CloudSpeechLanguages.cloudTranscriptionCodes,
                    UiMessage(UiR.string.capability_note_5715f3cacd, "Select the spoken language to send an explicit recognition hint, or choose Auto."))
            else -> automatic(model.label.ifBlank { "Custom cloud model" }, UiMessage(UiR.string.capability_note_be018a0a4e, "Manual spoken-language selection is not available for this model in this app. Recognition uses its default language behavior."))
        }
    }

    fun target(config: CaptionOverlayConfig, cloudMode: SttMode,
               textLanguages: com.sal7one.transiber.translation.CloudTranslationLanguages? = null,
               model: CaptionLanguageModel = CaptionLanguageModel(config.modelId)): CaptionLanguageChoices {
        // A verified fixed-language model overrides a saved hint. Other paths
        // retain explicit invalid selections so translation cannot advertise them as Auto.
        val fixed = source(config, cloudMode, model).codes.singleOrNull()?.takeUnless { it in setOf("auto", "model") }
        val spoken = if (config.engine.profileSpecificSource) translationSource(config, cloudMode, model)
            else fixed ?: config.requiredSpokenLanguage() ?: config.streamLanguage
        return targetForSource(if (spoken == config.streamLanguage) config else config.copy(streamLanguage = spoken), cloudMode, textLanguages)
    }

    private fun targetForSource(config: CaptionOverlayConfig, cloudMode: SttMode,
               textLanguages: com.sal7one.transiber.translation.CloudTranslationLanguages?): CaptionLanguageChoices = when {
        config.textTranslationProviderId.isNotBlank() -> {
            val from = config.streamLanguage
            val known = from !in setOf("auto", "model", "und", "mul", "")
            if (config.textTranslationProviderId == "local") {
                val codes = com.sal7one.transiber.translation.TranslationOptions.targetLanguages(config.localTranslationModelId, config.streamLanguage)
                CaptionLanguageChoices(if (known) codes.filter { com.sal7one.transiber.translation.TranslationOptions.supports(config.localTranslationModelId, from, it) }.toSet() else codes,
                    UiMessage(UiR.string.capability_note_de49da057d, "%1\$s · text translation after speech recognition.", listOf(com.sal7one.transiber.translation.TranslationOptions.label(config.localTranslationModelId))))
            } else CaptionLanguageChoices(textLanguages?.targetLanguages.orEmpty().filter { !known || textLanguages?.supports(from,it) == true }.toSet(),
                if (textLanguages == null) UiMessage(UiR.string.capability_note_444ec285c4, "Set up this translation connection and check its languages first.") else UiMessage(UiR.string.capability_note_017b414f07, "Cloud text translation · supported targets from the chosen spoken language."))
        }
        config.engine == CaptionEngineChoice.CLOUD && cloudMode == SttMode.STREAMING_SONIOX ->
            CaptionLanguageChoices(CloudSpeechLanguages.sonioxCodes, UiMessage(UiR.string.capability_note_0f1a227949, "Soniox v6 integrated translation; original and translated text are retained separately."))
        config.engine == CaptionEngineChoice.CLOUD && cloudMode == SttMode.STREAMING_OPENAI ->
            openAiTranslation
        captionTranslationRoute(config.copy(mode = CaptionMode.TRANSLATE), cloudMode) == CaptionTranslationRoute.TEXT_TRANSLATOR && config.localTranslationModelId == com.sal7one.transiber.translation.TranslationOptions.ML_KIT ->
            CaptionLanguageChoices(com.sal7one.transiber.translation.TranslationOptions.mlKitCodes, UiMessage(UiR.string.capability_note_b410e7fbf2, "ML Kit · download spoken and target language packs in Models. Non-English pairs translate through English."))
        config.engine.speechBackend != null || captionTranslationRoute(config.copy(mode = CaptionMode.TRANSLATE), cloudMode) == CaptionTranslationRoute.TEXT_TRANSLATOR -> {
            val spec = TranslationCatalog.models.firstOrNull { it.id == config.localTranslationModelId }
            val known = config.streamLanguage !in setOf("auto", "model", "und", "mul", "")
            val targets = com.sal7one.transiber.translation.TranslationOptions.targetLanguages(config.localTranslationModelId, config.streamLanguage)
                .filter { !known || com.sal7one.transiber.translation.TranslationOptions.supports(config.localTranslationModelId, config.streamLanguage, it) }.toSet()
            CaptionLanguageChoices(targets,
                if (targets.isEmpty()) UiMessage(UiR.string.capability_note_0434e0f540, "Choose a known local translation model in Setup to load its languages.")
                else UiMessage(UiR.string.capability_note_38000e13f0, "%1\$s: %2\$s output languages. The spoken language must also be supported by this translation model.",
                    listOf(spec?.label ?: com.sal7one.transiber.translation.TranslationOptions.label(config.localTranslationModelId), targets.size)))
        }
        config.engine == CaptionEngineChoice.WHISPER || (config.engine == CaptionEngineChoice.CLOUD && cloudMode == SttMode.BATCH) ->
            CaptionLanguageChoices(setOf("en", "ar"), UiMessage(UiR.string.capability_note_c1004bf540, "English uses audio translation. Arabic needs the separate English → Arabic translation model."))
        else -> CaptionLanguageChoices(setOf("ar"), UiMessage(UiR.string.capability_note_949094c4d7, "This path needs English speech and the English → Arabic translation model. Other speech stays CC-only."))
    }

    /** Keep the recognition script/dialect intact until the text translation boundary. */
    fun translationSource(config: CaptionOverlayConfig, cloudMode: SttMode, model: CaptionLanguageModel): String {
        val source = effectiveSource(config, cloudMode, model)
        return if (config.engine == CaptionEngineChoice.TINYASR) TinyAsrCatalog.translationLanguage(source) else source
    }

    /** Never forward a remembered hint to an adapter which cannot accept it. */
    fun effectiveSource(config: CaptionOverlayConfig, cloudMode: SttMode, model: CaptionLanguageModel = CaptionLanguageModel(config.modelId)): String {
        config.requiredSpokenLanguage(profileId = model.id)?.let { return it }
        val selected = SpeechLanguage.normalize(config.streamLanguage)
        val choices = source(config, cloudMode, model)
        choices.codes.singleOrNull()?.takeIf { it !in setOf("auto", "model") }?.let { return it }
        return if (selected in choices.codes && selected != "model") selected else "auto"
    }
}
