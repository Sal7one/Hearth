package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.SpeechLanguage
import com.sal7one.common_jni.translation.CaptionTranslationBridge
import com.sal7one.common_jni.translation.TranslationTiming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun CaptionOverlayConfig.canUseSentenceContext(spoken: String): Boolean =
    mode == CaptionMode.TRANSLATE && effectiveEngine.speechBackend != null &&
        localTranslationEnabled && localTranslationModelId.isNotBlank() &&
        (textTranslationProviderId.isBlank() || textTranslationProviderId == "local") &&
        when (val language = SpeechLanguage.normalize(spoken)) {
            "auto" -> true
            "en", "ar" -> language != target.languageTag
            else -> false
        }

/** An unfinished local utterance may absorb only its immediate neighbour. */
internal class CaptionFragment(
    val id: Long,
    val text: String,
    val language: String,
    val speaker: Int?,
    private val endSamples: Long,
    private val atMs: Long,
) {
    @Volatile var superseded = false
        private set
    private var preview: String? = null

    fun show(translation: String) { preview = translation }

    fun supersede() {
        superseded = true
        preview = null
    }

    fun settle(): String? = preview.also { preview = null }

    fun joins(next: String, source: String?, nextSpeaker: Int?, end: Long, now: Long): Boolean {
        if (superseded || source != language || nextSpeaker != speaker || now - atMs !in 0..WINDOW_MS ||
            end - endSamples !in 1..WINDOW_SAMPLES || next.length + text.length + 1 > MAX_CHARS ||
            next.equals(text, ignoreCase = true) || !sameScript(next, language)) return false
        val first = next.trimStart('"', '\'', '“', '«').substringBefore(' ').trimEnd('.', '?', '!', '؟', ',', '،').lowercase()
        return first.isNotBlank() && first !in turnOpeners
    }

    companion object {
        // Compare captured audio too. A stalled worker can deliver unrelated finals in one poll.
        const val WINDOW_MS = 5_000L
        private const val WINDOW_SAMPLES = WINDOW_MS * 16
        private const val MAX_CHARS = 320
        private val turnOpeners = setOf("yes", "no", "okay", "yeah", "hello", "thanks", "نعم", "حسنا", "مرحبا", "شكرا")
        private val english = setOf(
            "a", "an", "the", "my", "our", "your", "their", "its", "his", "her",
            "to", "for", "with", "of", "from", "into", "about", "at", "on", "in", "by",
            "as", "before", "after", "until", "through", "during", "without", "unless", "while",
            "if", "because", "although", "whether", "when", "that", "which", "and", "or", "but",
            "i", "we", "you", "they", "he", "she", "will", "would", "could", "should",
            "is", "are", "was", "were", "been", "don't", "doesn't", "didn't", "can't", "not",
        )
        private val arabic = setOf(
            "أن", "ان", "إن", "لأن", "لان", "إذا", "اذا", "لكن", "ولكن", "حتى", "كي", "لكي",
            "عندما", "بينما", "الذي", "التي", "الذين", "من", "إلى", "الى", "على", "في", "عن",
            "مع", "عند", "قبل", "بعد", "بين", "بدون", "هذا", "هذه", "لم", "لن", "سوف", "قد",
            "عشان", "اللي", "راح", "أبي", "ابغى", "أبغى",
        )
        private val indirectObjects = setOf("me", "us", "him", "them")
        private val transferVerbs = setOf("give", "gave", "send", "sent", "show", "showed", "tell", "told",
            "bring", "brought", "offer", "teach", "ask", "buy", "pass", "hand", "lend", "get", "make")

        fun unfinished(text: String, language: String): Boolean {
            if (text.length !in 3..MAX_CHARS || !sameScript(text, language)) return false
            val last = text.last()
            if (last == ',' || last == '،') return true
            if (' ' !in text || !last.isLetter()) return false
            return if (language == "en") {
                val lower = text.lowercase().replace('’', '\'')
                val word = lower.substringAfterLast(' ')
                word in english || (word in indirectObjects &&
                    lower.substringBeforeLast(' ').trimEnd().substringAfterLast(' ') in transferVerbs)
            } else text.substringAfterLast(' ') in arabic
        }

        private fun sameScript(text: String, language: String): Boolean {
            val expected = when (language) {
                "en" -> Character.UnicodeScript.LATIN
                "ar" -> Character.UnicodeScript.ARABIC
                else -> return false
            }
            var letters = 0
            for (c in text) {
                if (!c.isLetter()) continue
                if (Character.UnicodeScript.of(c.code) != expected) return false
                letters++
            }
            return letters > 0
        }
    }
}

internal fun sentenceLanguage(source: String?, detected: String?, target: String): String? {
    val language = SpeechLanguage.normalize(source ?: return null)
    if (language == target || (language != "en" && language != "ar")) return null
    val reported = detected?.let(SpeechLanguage::normalize)
    if (reported == "mul" || (knownCaptionHistoryLanguage(reported) != null && reported != language)) return null
    return language
}

/** Main-thread state. Only the superseded flag is read by the translation worker. */
internal class CaptionSentenceContext(
    private val scope: CoroutineScope,
    private val bridge: CaptionTranslationBridge,
    private val display: (Long, String, TranslationTiming, Boolean) -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val commit: (Long, String, Boolean) -> Unit,
) {
    private var pending: CaptionFragment? = null
    private var expiry: Job? = null

    fun preview(id: Long, text: String, language: String, speaker: Int?, endSamples: Long, readAloud: Boolean) {
        val fragment = CaptionFragment(id, text, language, speaker, endSamples, now())
        val accepted = bridge.offer(id, text, language, valid = { !fragment.superseded }) { line, translation, timing ->
            scope.launch {
                if (fragment.superseded) return@launch
                val tentative = pending === fragment
                if (tentative) fragment.show(translation)
                display(line, translation, timing, tentative)
            }
        }
        if (!accepted) return
        pending = fragment
        expiry = scope.launch {
            // Bound the extra wait for speech synthesis. Visual previews never wait for this timer.
            delay(if (readAloud) 1_200L else CaptionFragment.WINDOW_MS)
            if (pending === fragment) finish()
        }
    }

    fun continueWith(text: String, language: String?, speaker: Int?, endSamples: Long): CaptionFragment? {
        val previous = pending ?: return null
        if (previous.joins(text, language, speaker, endSamples, now()) &&
            bridge.offer(previous.id, previous.text + " " + text, language)) {
            previous.supersede()
            finish()
            return previous
        }
        finish()
        return null
    }

    fun finish(readAloud: Boolean = true) {
        val previous = pending ?: return
        pending = null
        expiry?.cancel()
        expiry = null
        previous.settle()?.let { commit(previous.id, it, readAloud) }
    }
}
