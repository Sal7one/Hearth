package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.SpeechLanguage

/** Provenance of the engine's primary text, independent of the selected display mode. */
enum class CaptionTextRole { SOURCE, TARGET, INTERMEDIATE }

internal fun captionPrimaryRole(route: CaptionTranslationRoute, engineTranslatesToTarget: Boolean): CaptionTextRole = when {
    engineTranslatesToTarget || route == CaptionTranslationRoute.ENGLISH_TASK -> CaptionTextRole.TARGET
    route == CaptionTranslationRoute.ENGLISH_PIVOT -> CaptionTextRole.INTERMEDIATE
    else -> CaptionTextRole.SOURCE
}

internal data class CaptionVisiblePair(val original: String? = null, val translation: String? = null) {
    val empty: Boolean get() = original == null && translation == null
    val text: String get() = listOfNotNull(original, translation).joinToString("\n")
}

internal enum class CaptionEmptyText { LISTENING, WAITING_TRANSLATION, ORIGINAL_UNAVAILABLE }

/** Phone, TV and clipboard share the display choice and optional temporary source captions. */
internal object CaptionPresentation {
    fun display(config: CaptionOverlayConfig): CaptionDisplay =
        if (config.mode == CaptionMode.CAPTIONS) CaptionDisplay.ORIGINAL else config.display

    fun pair(original: String, translation: String?, role: CaptionTextRole, display: CaptionDisplay,
             showOriginalWhileTranslating: Boolean = false): CaptionVisiblePair {
        val source = original.takeIf { role == CaptionTextRole.SOURCE && it.isNotBlank() }
        val target = translation?.takeIf { it.isNotBlank() }
            ?: original.takeIf { role == CaptionTextRole.TARGET && it.isNotBlank() }
        return CaptionVisiblePair(
            original = source.takeIf { display != CaptionDisplay.TRANSLATED ||
                (showOriginalWhileTranslating && target == null) },
            translation = target.takeUnless { display == CaptionDisplay.ORIGINAL },
        )
    }

    // A speaker may already be speaking the target language in either an Auto or
    // explicit-source session. Keep that line readable once across all engines,
    // without inventing a translation or leaking other untranslated languages.
    private fun visible(
        original: String, translated: String?, role: CaptionTextRole, language: String?,
        config: CaptionOverlayConfig,
    ): CaptionVisiblePair {
        val selection = display(config)
        val textBridge = selection != CaptionDisplay.ORIGINAL && role == CaptionTextRole.SOURCE &&
            (config.textTranslationProviderId.isNotBlank() ||
                (config.localTranslationEnabled && config.effectiveEngine.speechBackend != null))
        val auto = textBridge && config.effectiveEngine == CaptionEngineChoice.NEMOTRON && config.streamLanguage == "auto"
        if (auto && selection == CaptionDisplay.BOTH && language == null &&
            original.isNotBlank() && translated?.trim().equals(original.trim(), ignoreCase = true)) {
            return CaptionVisiblePair(original = original)
        }
        // The controller records the language resolved by the running model. A setting
        // changed later must never relabel an earlier line as the current target.
        if (textBridge && language != null &&
            SpeechLanguage.normalize(language) == config.target.languageTag &&
            original.isNotBlank()) {
            return if (selection == CaptionDisplay.TRANSLATED) CaptionVisiblePair(translation = original)
            else CaptionVisiblePair(original = original)
        }
        return pair(original, translated, role, selection, config.showOriginalWhileTranslating)
    }

    private fun visible(line: CaptionLine, config: CaptionOverlayConfig) = visible(
        line.original, line.translation ?: line.previewTranslation.takeIf { config.showPartial },
        line.primaryRole, line.sourceLanguage, config,
    )

    fun line(line: CaptionLine, config: CaptionOverlayConfig, includeName: Boolean = config.inferSpeakerNames): CaptionVisiblePair {
        val visible = visible(line, config)
        val speaker = line.speaker ?: return visible
        if (visible.empty) return visible
        val name = line.speakerName?.takeIf { includeName }
        val label = if (name == null) "[S$speaker]" else "[S$speaker · $name?]"
        return if (visible.original != null) visible.copy(original = "$label " + visible.original)
        else visible.copy(translation = "$label " + visible.translation)
    }

    fun partial(content: CaptionReadingSnapshot, config: CaptionOverlayConfig): CaptionVisiblePair =
        visible(content.partial, content.partialTranslation, content.partialRole,
            content.partialLanguage ?: knownCaptionHistoryLanguage(config.streamLanguage), config)

    fun finals(content: CaptionReadingSnapshot, config: CaptionOverlayConfig, reading: Boolean): List<CaptionLine> {
        val limit = if (reading) content.history.size else config.historyLines.coerceIn(0, 8) + 1
        val selected = ArrayList<CaptionLine>(limit)
        for (index in content.history.indices.reversed()) {
            val item = content.history[index]
            if (visible(item, config).empty) continue
            selected.add(item)
            if (selected.size == limit) break
        }
        selected.reverse()
        return selected
    }

    /** Copies the held snapshot's selected text, without status/error messages or hidden source captions. */
    fun copyText(content: CaptionReadingSnapshot, config: CaptionOverlayConfig): String =
        (content.history.map { line(it, config, includeName = false).text } + partial(content, config).text)
            .filter(String::isNotBlank).joinToString("\n")

    fun emptyText(content: CaptionReadingSnapshot, config: CaptionOverlayConfig): CaptionEmptyText {
        val hasText = content.history.any {
            it.original.isNotBlank() || !it.translation.isNullOrBlank() ||
                (config.showPartial && !it.previewTranslation.isNullOrBlank())
        } ||
            content.partial.isNotBlank() || !content.partialTranslation.isNullOrBlank()
        return when {
            !hasText -> CaptionEmptyText.LISTENING
            display(config) == CaptionDisplay.ORIGINAL -> {
                val targetOnly = content.history.any { it.primaryRole != CaptionTextRole.SOURCE && it.original.isNotBlank() } ||
                    (content.partialRole != CaptionTextRole.SOURCE && content.partial.isNotBlank())
                if (targetOnly) CaptionEmptyText.ORIGINAL_UNAVAILABLE else CaptionEmptyText.LISTENING
            }
            else -> CaptionEmptyText.WAITING_TRANSLATION
        }
    }
}
