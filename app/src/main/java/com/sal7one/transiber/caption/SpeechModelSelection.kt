package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.SpeechLanguage
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.common_jni.speech.SpeechProfile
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
