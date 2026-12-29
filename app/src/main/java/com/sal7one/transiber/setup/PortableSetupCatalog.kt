package com.sal7one.transiber.setup

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.transiber.caption.CaptionEngineChoice
import com.sal7one.transiber.caption.captionEngine
import com.sal7one.transiber.caption.speechBackend
import com.sal7one.transiber.models.SpeechArtifactCatalog
import com.sal7one.transiber.models.SpeechArtifactKind
import com.sal7one.transiber.translation.TranslationOptions

internal object PortableSetupCatalog {
    /** A verified speech adapter supplies each actual source at runtime. */
    fun supportsLocalTranslation(speech: PortableSpeechStage?, translation: PortableTranslationStage): Boolean {
        if (speech != null && speech.translationSource() != translation.sourceLanguage) return false
        if (translation.sourceLanguage != "auto")
            return TranslationOptions.supports(translation.modelId, translation.sourceLanguage, translation.targetLanguage)
        val model = speech?.model ?: return false
        val profile = model.catalogId?.let { SpeechArtifactCatalog.find(it)?.profile?.id } ?: model.profile
        return profile == SpeechProfile.NEMOTRON_3_5_ASR_0_6B.id &&
            translation.modelId == LocalBundlePresets.LIVE_TRANSLATOR &&
            LocalBundlePresets.supportsAutoTranslation(translation.targetLanguage)
    }

    fun validateSpeech(stage: PortableSpeechStage) {
        val ref = stage.model
        if (ref.family == "cloud") {
            require(ref.catalogId != null && ref.profile == null) { "Cloud speech needs a local connection reference." }
            return
        }
        val artifact = ref.catalogId?.let { checkNotNull(SpeechArtifactCatalog.find(it)) { "Unknown speech catalog reference: $it" } }
        val engine = artifact?.engine ?: SpeechArtifactCatalog.all.firstOrNull { it.family == ref.family }?.engine
            ?: error("Unknown speech model family: ${ref.family}")
        if (artifact != null) {
            require(artifact.family == ref.family) { "Speech family does not match the catalog reference." }
            require(ref.profile == null || artifact.profile?.id == ref.profile) { "Speech profile does not match the catalog reference." }
            require(artifact.profile?.acceptsSource(stage.sourceLanguage) ?: (stage.sourceLanguage == "auto" || stage.sourceLanguage in artifact.languages)) { "The speech model does not support the spoken language." }
        } else if (engine.speechBackend != null) {
            require(ref.digestKind == "tree" && ref.profile != null) { "Custom speech packages need a profile and tree SHA-256." }
            val profile = SpeechProfile.fromId(checkNotNull(ref.profile))
            require(profile.captionEngine == engine) { "Custom speech profile belongs to a different engine." }
            require(profile.acceptsSource(stage.sourceLanguage)) { "Custom speech profile does not support the spoken language." }
        } else {
            require(ref.profile == null) { "Legacy speech files do not have package profiles." }
            require(ref.digestKind == if (engine == CaptionEngineChoice.WHISPER) "file" else "tree") { "Speech digest type does not match the model family." }
        }
    }
}
