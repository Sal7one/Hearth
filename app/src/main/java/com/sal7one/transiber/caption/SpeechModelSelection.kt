package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.SpeechLanguage
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.transiber.translation.TranslationOptions

// Engine selection and preference restoration both happen before the installed model loads.
// All the profiles for each explicit-language engine share their spoken languages.
private val explicitSources = SpeechProfile.entries.filterNot { it.capabilities.automaticSourceLanguage }
    .associate { it.captionEngine to it.capabilities.sourceLanguages }

/** Null leaves automatic detection and fixed-language models on their existing paths. */
internal fun CaptionOverlayConfig.requiredSpokenLanguage(forEngine: CaptionEngineChoice = engine): String? {
    val languages = explicitSources[forEngine] ?: return null
    if (streamLanguage in languages) return streamLanguage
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
    // An open picker can outlive a model switch. Ignore its stale Auto callback.
    if (explicitSources[engine]?.contains(code) == false) return this
    return copy(streamLanguage = if (code == "model") "auto" else code)
}

/** Explicit STT activation changes only that stage and preserves a valid spoken-language choice. */
internal fun activateSpeechModel(previous: CaptionOverlayConfig, profile: SpeechProfile, modelId: String): CaptionOverlayConfig {
    val source = previous.requiredSpokenLanguage(profile.captionEngine)
        ?: previous.streamLanguage.takeIf(profile::acceptsSource) ?: "auto"
    return previous.copy(engine = profile.captionEngine, modelId = modelId, streamLanguage = source)
}
