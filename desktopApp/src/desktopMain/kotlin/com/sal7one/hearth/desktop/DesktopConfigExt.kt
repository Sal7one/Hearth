package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.desktop.data.hasDesktopVulkanPath
import com.sal7one.hearth.desktop.runtime.DesktopCloudRoutes
import com.sal7one.hearth.desktop.ui.screens.settings.preferDetectedCompute

/**
 * Small, tested-by-use helpers for moving a stage selection through
 * [PipelineConfig]. They lived in the deleted first UI file; the new screens and
 * the application root share them unchanged.
 */
internal fun PipelineConfig.selection(stage: PipelineStage): EngineSelection? = when (stage) {
    PipelineStage.STT -> speech
    PipelineStage.TRANSLATION -> translation
    PipelineStage.TTS -> voice
}

internal fun PipelineConfig.select(stage: PipelineStage, selection: EngineSelection?): PipelineConfig = when (stage) {
    PipelineStage.STT -> copy(speech = selection)
    PipelineStage.TRANSLATION -> copy(translation = selection)
    PipelineStage.TTS -> copy(voice = selection, voiceId = if (voice?.engineId == selection?.engineId) voiceId else "")
}

/** Model hashes and profiles belong to a checkpoint. Only user tuning travels between downloads. */
internal fun EngineSelection.withSpeechTuning(previous: EngineSelection?): EngineSelection {
    if (previous == null || previous.engineId != engineId) return this
    val tuning = previous.options.filter { (key, value) ->
        when (key) {
            "threads", "windowMs", "gpuDevice" -> true
            "acceleration" -> value != "vulkan" || hasDesktopVulkanPath(engineId, modelId)
            else -> false
        }
    }
    return copy(options = tuning + options)
}

/** Applying a verified model keeps the options the user already set for that engine. */
internal fun PipelineConfig.useVerifiedModel(stage: PipelineStage, verified: EngineSelection): PipelineConfig {
    val previous = selection(stage)?.takeIf { it.engineId == verified.engineId }
    if (stage == PipelineStage.STT && previous?.modelId != verified.modelId)
        return select(stage, verified.withSpeechTuning(previous))
    return select(stage, verified.copy(options = previous?.options.orEmpty() + verified.options))
}

internal fun engineSelection(engine: EngineDescriptor) = EngineSelection(
    engine.id,
    modelId = engine.defaultModel,
    endpoint = engine.defaultEndpoint,
    credentialId = if (engine.requiresCredential) DesktopCloudRoutes[engine.id]?.credentialId
        ?: "${engine.stage.name.lowercase()}-${engine.id}" else "",
)

/** Clicking the current engine must preserve its verified model, credentials and tuning. */
internal fun PipelineConfig.chooseEngine(engine: EngineDescriptor, remembered: PipelineConfig? = null,
    installed: EngineSelection? = null): PipelineConfig {
    selection(engine.stage)?.takeIf { it.engineId == engine.id }?.let { current ->
        val resolved = preferDetectedCompute(engine, current)
        return if (resolved == current) this else select(engine.stage, resolved)
    }
    val previous = remembered?.selection(engine.stage)?.takeIf { it.engineId == engine.id }
    val route = preferDetectedCompute(engine,
        previous ?: installed?.takeIf { it.engineId == engine.id } ?: engineSelection(engine))
    val next = select(engine.stage, route)
    return if (engine.stage == PipelineStage.TTS && previous != null) next.copy(voiceId = remembered.voiceId,
        speakTranslatedText = remembered.speakTranslatedText) else next
}

/** Resolve legacy/imported routes without a compute choice after probing actual native devices. */
internal fun PipelineConfig.withDetectedCompute(engines: List<EngineDescriptor>): PipelineConfig =
    engines.fold(this) { config, engine ->
        val current = config.selection(engine.stage)?.takeIf { it.engineId == engine.id }
        val resolved = current?.let { preferDetectedCompute(engine, it) }
        if (resolved == null || resolved == current) config else config.select(engine.stage, resolved)
    }

internal fun PipelineConfig.enableReadAloud(engines: List<EngineDescriptor>,
    remembered: (String) -> PipelineConfig? = { null }, installed: (String) -> EngineSelection? = { null }): PipelineConfig {
    if (voice != null) return this
    val available = engines.filter { it.stage == PipelineStage.TTS && it.available }
    val preferred = available.firstOrNull { it.id == "supertonic-local" } ?: available.firstOrNull()
    check(preferred != null) { "No voice engine is available. Configure a voice engine before enabling read aloud." }
    return chooseEngine(preferred, remembered(preferred.id), installed(preferred.id))
}
