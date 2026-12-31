package com.sal7one.hearth.desktop.ui.screens.presets

import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.core.models.ModelMeasurement

internal data class PresetSpeech(val language: String, val modelId: String)

internal data class PresetDefinition(
    val id: String,
    val title: String,
    val description: String,
    val speechId: String,
    val translationId: String? = null,
    val voiceId: String? = null,
    val voiceStyle: String = "",
    val sourceLanguage: String,
    val targetLanguage: String? = null,
    val featured: Boolean = false,
    val fallback: Boolean = false,
    val alternateSpeech: PresetSpeech? = null,
) {
    // Install both packs, but only open the one the user chooses.
    val modelIds get() = stages.values.toList() + listOfNotNull(alternateSpeech?.modelId)
    fun withSpeechLanguage(language: String?): PresetDefinition {
        if (language == null || language == sourceLanguage) return this
        val other = requireNotNull(alternateSpeech?.takeIf { it.language == language })
        return copy(sourceLanguage = other.language, speechId = other.modelId,
            alternateSpeech = PresetSpeech(sourceLanguage, speechId))
    }

    val stages: Map<PipelineStage, String> get() = buildMap {
        put(PipelineStage.STT, speechId)
        translationId?.let { put(PipelineStage.TRANSLATION, it) }
        voiceId?.let { put(PipelineStage.TTS, it) }
    }
}

internal data class PresetStage(
    val label: String,
    val modelName: String,
    val installed: Boolean,
    val activity: String? = null,
)

internal data class PresetView(
    val id: String,
    val title: String,
    val description: String,
    val languages: String,
    val stages: List<PresetStage>,
    val active: Boolean,
    val downloadIds: List<String>,
    val downloadBytes: Long,
    val totalBytes: Long,
    val featured: Boolean,
    val unavailableReason: String? = null,
    val measurements: List<ModelMeasurement> = emptyList(),
    val speechLanguages: List<String> = emptyList(),
    val activeLanguage: String? = null,
) {
    val ready: Boolean get() = unavailableReason == null && stages.all { it.installed }
    val statusLabel: String
        get() = when {
            unavailableReason != null -> "Unavailable"
            !ready && stages.any { it.activity != null } -> "Preparing"
            !ready -> "Needs download"
            active -> "Active"
            else -> "Ready"
        }
}

internal data class PresetsState(
    val presets: List<PresetView> = emptyList(),
) {
    val starter: PresetView? get() = presets.firstOrNull { it.featured && it.ready }
        ?: presets.firstOrNull { it.featured && it.unavailableReason == null }
}
