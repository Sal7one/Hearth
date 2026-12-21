package com.sal7one.common_jni.translation

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineKind
import com.sal7one.hearth.core.EngineRegistryBuilder
import com.sal7one.hearth.core.PipelineStage

/** Bind the already-open phone translator. The controller still owns cancellation and close. */
fun EngineRegistryBuilder.includeTranslator(engine: CancellableTextTranslator, label: String = engine.id) {
    val kind = if (engine is NetworkCaptionTranslator) EngineKind.CLOUD else EngineKind.LOCAL
    translate(EngineDescriptor(engine.id, label, PipelineStage.TRANSLATION, kind)) { text, _, source, target ->
        val direction = TranslationDirection(source, target)
        check(direction in engine.directions) { "$label does not support $source → $target" }
        engine.translate(text, direction)
    }
}
