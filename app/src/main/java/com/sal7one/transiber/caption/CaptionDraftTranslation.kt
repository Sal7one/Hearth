package com.sal7one.transiber.caption

import com.sal7one.common_jni.translation.CaptionTranslationBridge
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.TranslationTiming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Main-thread sampler for the visible draft. A recognizer may append words faster
 * than the translator can decode. Keep a compatible prefix in flight and sample
 * the newest text on the next tick. The bridge always gives finals priority.
 */
internal class CaptionDraftTranslation(
    private val scope: CoroutineScope,
    private val display: (String, String) -> Unit,
) {
    private data class Draft(val text: String, val source: String?, val bridge: CaptionTranslationBridge)

    private var pending: Job? = null
    private var candidate: Draft? = null
    @Volatile private var revision = 0L

    fun reset() {
        revision++
        pending?.cancel()
        pending = null
        candidate = null
    }

    fun update(text: String, source: String?, config: CaptionOverlayConfig,
               bridge: CaptionTranslationBridge?, headroom: Boolean) {
        if (bridge == null || !headroom || !eligible(text, source, config)) {
            if (candidate != null) reset()
            return
        }
        val previous = candidate
        if (previous != null) {
            if (previous.bridge !== bridge || previous.source != source) reset()
            else if (previous.text == text) return
            else if (!compatible(previous.text, text)) revision++
        }
        candidate = Draft(text, source, bridge)
        if (pending?.isActive == true) return
        pending = scope.launch {
            // Parakeet already spaces out its previews. Coalesce short native token bursts.
            delay(if (config.effectiveEngine == CaptionEngineChoice.PARAKEET) 40L else 120L)
            var retries = 0
            while (true) {
                val latest = candidate ?: return@launch
                val ticket = revision
                val valid = { revision == ticket }
                val deliver: (Long, String, TranslationTiming) -> Unit = { _, translation, _ ->
                    scope.launch {
                        if (ticket == revision) display(latest.text, translation)
                    }
                }
                val accepted = if (latest.source == null)
                    latest.bridge.offerUnidentifiedDraft(latest.text, valid, deliver)
                else latest.bridge.offerDraft(latest.text, latest.source, valid, deliver)
                if (accepted) {
                    delay(SAMPLE_MS)
                    if (candidate === latest) return@launch
                    retries = 0
                } else {
                    // Model startup or a final can briefly occupy the worker. Do not
                    // require another ASR event to translate a still-visible phrase.
                    if (retries++ >= MAX_RETRIES) return@launch
                    delay(RETRY_MS)
                    if (candidate !== latest) retries = 0
                }
            }
        }
    }

    companion object {
        private const val SAMPLE_MS = 500L
        private const val RETRY_MS = 100L
        private const val MAX_RETRIES = 12
        private const val PUNCTUATION = ".,?!:;…،؛؟。！？、，：；"

        /** Don't attach the translation for “can” to “can't”, or “cat” to “catch”. */
        internal fun compatible(earlier: String, current: String): Boolean {
            val prefix = earlier.trimEnd { it.isWhitespace() || it in PUNCTUATION }
            if (prefix.isEmpty() || !current.startsWith(prefix, ignoreCase = true)) return false
            val next = current.getOrNull(prefix.length) ?: return true
            return next.isWhitespace() || next in PUNCTUATION ||
                (Character.isIdeographic(prefix.last().code) && Character.isIdeographic(next.code))
        }

        internal fun eligible(text: String, source: String?, config: CaptionOverlayConfig): Boolean {
            if (!config.showPartial || !config.useSentenceContext || config.paused ||
                config.mode != CaptionMode.TRANSLATE || config.display == CaptionDisplay.ORIGINAL ||
                !config.localTranslationEnabled ||
                (config.textTranslationProviderId.isNotBlank() && config.textTranslationProviderId != "local")) return false
            val target = config.target.languageTag
            val model = Ct2Catalog.find(config.localTranslationModelId) ?: return false
            val phrase = text.trim()
            if (text.length > 240 || phrase.length < 4 || phrase.none(Char::isLetter)) return false
            if (source == null) {
                return config.effectiveEngine == CaptionEngineChoice.NEMOTRON && config.streamLanguage == "auto" &&
                    model.id == "ct2-small100-int8" && target in model.targets &&
                    (phrase.any(Char::isWhitespace) || phrase.any { Character.isIdeographic(it.code) })
            }
            val language = sentenceLanguage(source, null, target) ?: return false
            return (model.quickMtInt8 || model.id == "ct2-small100-int8") && model.supports(language, target) &&
                (phrase.any(Char::isWhitespace) || language == "zh")
        }
    }
}
