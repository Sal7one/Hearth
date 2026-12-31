package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.SpeechLanguage
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.hearth.core.models.TinyAsrEnglishArabic
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.transiber.models.SpeechArtifactCatalog
import com.sal7one.transiber.models.SpeechCatalogInstallations
import com.sal7one.transiber.translation.TranslationOptions

// Engine selection and preference restoration both happen before the installed model loads.
// These engines have several profiles with different explicit language lists.
internal val CaptionEngineChoice.profileSpecificSource: Boolean
    get() = this == CaptionEngineChoice.TINYASR || this == CaptionEngineChoice.TSTT

private val explicitSources = SpeechProfile.entries.filterNot {
    it.captionEngine.profileSpecificSource || it.capabilities.automaticSourceLanguage
}
    .associate { it.captionEngine to it.capabilities.sourceLanguages }

/** Null leaves automatic detection and fixed-language models on their existing paths. */
internal fun CaptionOverlayConfig.requiredSpokenLanguage(
    forEngine: CaptionEngineChoice = engine,
    profileId: String = modelId,
): String? {
    val languages = when (forEngine) {
        CaptionEngineChoice.TINYASR -> TinyAsrCatalog.find(profileId)?.languages?.toSet()
        CaptionEngineChoice.TSTT -> TsttCatalog.find(profileId)?.languages
        // Both English-only checkpoints take the same source, even before resolving an install ID.
        CaptionEngineChoice.PARAKEET -> SpeechProfile.PARAKEET_110M.capabilities.sourceLanguages
        else -> explicitSources[forEngine]
    } ?: return null
    val saved = streamLanguage.trim().lowercase(java.util.Locale.ROOT).replace('_', '-')
    if (saved in languages) return saved
    SpeechLanguage.normalize(streamLanguage).takeIf { it in languages }?.let { return it }

    // Repair old Auto selections. A single-direction translator gives a better default
    // than picking the first language alphabetically. Never change the selected translator.
    if (mode == CaptionMode.TRANSLATE) {
        if (textTranslationProviderId in setOf("", "local") && localTranslationModelId.isNotEmpty() &&
            localTranslationModelId != TranslationOptions.ML_KIT) {
            TranslationOptions.sourceLanguages(localTranslationModelId).singleOrNull()?.let { source ->
                if (source in languages && TranslationOptions.supports(localTranslationModelId, source, target.languageTag))
                    return source
            }
        }
        val preferred = if (target.languageTag == "en") "ar" else "en"
        if (preferred in languages) return preferred
    }
    return languages.first()
}

internal fun CaptionOverlayConfig.selectSpokenLanguage(code: String): CaptionOverlayConfig {
    if (engine == CaptionEngineChoice.PARAKEET) return copy(streamLanguage = "en")
    // An open picker can outlive a model switch. Ignore its stale Auto callback.
    if (engine.profileSpecificSource && (code == "auto" || code == "model")) return this
    if (engine == CaptionEngineChoice.TSTT && TsttCatalog.find(modelId)?.languages?.contains(code) == false) return this
    if (explicitSources[engine]?.contains(code) == false) return this
    return copy(streamLanguage = if (code == "model") "auto" else code)
}

/** Explicit STT activation changes only that stage and preserves a valid spoken-language choice. */
internal fun activateSpeechModel(previous: CaptionOverlayConfig, profile: SpeechProfile, modelId: String): CaptionOverlayConfig {
    val source = previous.requiredSpokenLanguage(profile.captionEngine, profile.id)
        ?: previous.streamLanguage.takeIf(profile::acceptsSource) ?: "auto"
    return previous.copy(engine = profile.captionEngine, modelId = modelId, streamLanguage = source)
}

/** IO only. A ZIP import can leave multiple copies of one pack, including a damaged older one. */
internal fun resolveTinyAsrCopies(installed: List<LocalSpeechModel>, selectedId: String): List<LocalSpeechModel> {
    val copies = installed.filter { it.profile.captionEngine == CaptionEngineChoice.TINYASR }
        .groupBy { it.profile }.filterValues { it.size > 1 }
    if (copies.isEmpty()) return installed
    val root = checkNotNull(copies.values.first().first().root.parentFile)
    val catalog = copies.keys.mapNotNull { SpeechArtifactCatalog.find(it.id) }
    val valid = SpeechCatalogInstallations(root).scan(catalog, emptyList(), installed, selectedId).publisher
    return installed.filter { it.profile !in copies || it == valid[it.profile.id] }
}

/** Use install IDs (including imported ZIPs), never catalog IDs as decoder paths. */
internal fun tinyAsrCaptionSwitches(
    config: CaptionOverlayConfig,
    installed: List<LocalSpeechModel>,
): Map<String, LocalSpeechModel> {
    if (config.engine != CaptionEngineChoice.TINYASR || config.mode != CaptionMode.CAPTIONS) return emptyMap()
    val tiny = installed.filter { it.profile.captionEngine == CaptionEngineChoice.TINYASR }
    val current = tiny.firstOrNull { it.id == config.modelId } ?: return emptyMap()
    // Preserve the current English pack (e.g. EN/RU/UK) when another one is also installed.
    val english = tiny.filter { it.profile.acceptsSource("en") }
        .minByOrNull { when {
            it.id == current.id -> 0
            it.profile.id == TinyAsrEnglishArabic.english.id -> 1
            else -> 2
        } } ?: return emptyMap()
    val arabic = tiny.filter { it.profile == SpeechProfile.TINYASR_AR }
        .minByOrNull { it.id != current.id } ?: return emptyMap()
    if (current != english && current != arabic) return emptyMap()
    return mapOf("en" to english, "ar" to arabic)
}

internal fun CaptionOverlayConfig.switchTinyAsrLanguage(code: String, model: LocalSpeechModel): CaptionOverlayConfig {
    if (engine != CaptionEngineChoice.TINYASR || mode != CaptionMode.CAPTIONS ||
        model.profile.captionEngine != CaptionEngineChoice.TINYASR || TinyAsrEnglishArabic.forLanguage(code) == null ||
        code !in model.profile.capabilities.sourceLanguages) return this
    val spoken = if (code == "ar" && streamLanguage in TinyAsrEnglishArabic.arabic.languages) streamLanguage else code
    return copy(modelId = model.id, streamLanguage = spoken)
}
