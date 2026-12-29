package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.SpeechLanguage
import com.sal7one.common_jni.translation.CaptionTranslationBridge
import com.sal7one.common_jni.translation.TranslationTiming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val sentenceContextLanguages: Set<String> = setOf("en", "ar", "es", "ru", "zh")

internal fun CaptionOverlayConfig.canUseSentenceContext(spoken: String): Boolean =
    mode == CaptionMode.TRANSLATE && effectiveEngine.speechBackend != null &&
        localTranslationEnabled && localTranslationModelId.isNotBlank() &&
        (textTranslationProviderId.isBlank() || textTranslationProviderId == "local") &&
        when (val language = SpeechLanguage.normalize(spoken)) {
            "auto" -> true
            in sentenceContextLanguages -> language != target.languageTag
            else -> false
        }

/** One revision of an unfinished sentence. Revisions never reset the first fragment's clocks. */
internal class CaptionFragment(
    val id: Long,
    val text: String,
    val language: String,
    val speaker: Int?,
    private val endSamples: Long,
    private val atMs: Long,
    private val readAloud: Boolean = false,
    private val firstEndSamples: Long = endSamples,
    private val lastPart: String = text,
    private val parts: Int = 1,
) {
    @Volatile var superseded = false
        private set
    private var preview: String? = null
    var muted = false
        private set
    var offered = false
        private set

    val canExtend get() = parts < MAX_PARTS && unfinished(text, language)
    val windowMs get() = if (readAloud) 1_200L else WINDOW_MS

    fun combinedWith(next: String): String = if (language == "zh") text + next else "$text $next"

    fun extend(next: String, end: Long) = CaptionFragment(
        id, combinedWith(next), language, speaker, end, atMs, readAloud, firstEndSamples, next, parts + 1,
    )

    fun markOffered() { offered = true }

    fun show(translation: String) { preview = translation }

    fun supersede() {
        superseded = true
        preview = null
    }

    fun settle(speak: Boolean): String? {
        muted = !speak
        return preview.also { preview = null }
    }

    fun joins(next: String, source: String?, nextSpeaker: Int?, end: Long, now: Long): Boolean {
        if (superseded || !canExtend || source != language || nextSpeaker != speaker ||
            now - atMs !in 0..windowMs || end <= endSamples || end - firstEndSamples !in 1..(windowMs * 16) ||
            next.length + text.length + (if (language == "zh") 0 else 1) > MAX_CHARS ||
            next.equals(lastPart, ignoreCase = true) || next.equals(text, ignoreCase = true) ||
            next.startsWith(combinedWith(""), ignoreCase = true) ||
            !sameScript(next, language)) return false
        val start = next.trimStart('"', '\'', '“', '«')
        if (start.startsWith('¿') || start.startsWith('¡')) return false
        if (language == "zh") return chineseTurnOpeners.none(start::startsWith)
        val first = start.substringBefore(' ').trimEnd('.', '?', '!', '؟', ',', '،').lowercase()
        return first.isNotBlank() && first !in turnOpeners
    }

    companion object {
        // Compare captured audio too. A stalled worker can deliver unrelated finals in one poll.
        const val WINDOW_MS = 5_000L
        private const val MAX_PARTS = 4
        private const val MAX_CHARS = 320
        private val turnOpeners = setOf(
            "yes", "no", "okay", "yeah", "hello", "thanks", "نعم", "حسنا", "مرحبا", "شكرا",
            "sí", "vale", "hola", "gracias", "да", "нет", "спасибо", "привет",
        )
        private val chineseTurnOpeners = setOf("你好", "谢谢", "好的", "是的", "謝謝")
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
        private val spanish = setOf(
            "el", "la", "los", "las", "un", "una", "unos", "unas", "mi", "tu", "su", "de", "del",
            "a", "al", "para", "por", "con", "sin", "en", "entre", "hacia", "desde", "hasta",
            "que", "porque", "aunque", "cuando", "mientras", "si", "pero", "y", "o", "voy", "puedes",
        )
        private val russian = setOf(
            "в", "во", "на", "по", "для", "из", "от", "к", "до", "с", "со", "без", "при", "о",
            "об", "между", "через", "после", "перед", "что", "чтобы", "если", "потому", "когда",
            "который", "и", "или", "но", "не", "буду", "будет", "нужно", "можете",
        )
        private val chineseEndings = setOf(
            "因为", "因為", "所以", "如果", "但是", "虽然", "雖然", "而且", "为了", "為了", "或者",
            "关于", "關於", "我想", "可以帮我", "可以幫我", "请把", "請把", "的", "把", "从", "從",
        )
        private val indirectObjects = setOf("me", "us", "him", "them")
        private val transferVerbs = setOf("give", "gave", "send", "sent", "show", "showed", "tell", "told",
            "bring", "brought", "offer", "teach", "ask", "buy", "pass", "hand", "lend", "get", "make")

        fun unfinished(text: String, language: String): Boolean {
            if (text.length !in 1..MAX_CHARS || !sameScript(text, language)) return false
            val last = text.last()
            if (last == ',' || last == '،' || last == '，' || last == '、') return true
            if (language == "zh") return chineseEndings.any(text::endsWith)
            if (!last.isLetter()) return false
            return if (language == "en") {
                val lower = text.lowercase().replace('’', '\'')
                val word = lower.substringAfterLast(' ')
                word in english || (word in indirectObjects &&
                    lower.substringBeforeLast(' ').trimEnd().substringAfterLast(' ') in transferVerbs)
            } else {
                val word = text.substringAfterLast(' ').lowercase()
                when (language) {
                    "ar" -> word in arabic
                    "es" -> word in spanish
                    "ru" -> word in russian
                    else -> false
                }
            }
        }

        private fun sameScript(text: String, language: String): Boolean {
            val expected = when (language) {
                "en", "es" -> Character.UnicodeScript.LATIN
                "ar" -> Character.UnicodeScript.ARABIC
                "ru" -> Character.UnicodeScript.CYRILLIC
                "zh" -> Character.UnicodeScript.HAN
                else -> return false
            }
            var letters = 0
            var index = 0
            while (index < text.length) {
                val cp = text.codePointAt(index)
                index += Character.charCount(cp)
                if (!Character.isLetter(cp)) continue
                if (Character.UnicodeScript.of(cp) != expected) return false
                letters++
            }
            return letters > 0
        }
    }
}

internal fun sentenceLanguage(source: String?, detected: String?, target: String): String? {
    val language = SpeechLanguage.normalize(source ?: return null)
    if (language == target || language !in sentenceContextLanguages) return null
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
    private val isCurrent: () -> Boolean = { true },
    private val onFailedRevision: (Long) -> Unit = {},
    private val speculativePreview: Boolean = true,
    private val commit: (Long, String, Boolean) -> Unit,
) {
    private var pending: CaptionFragment? = null
    private var expiry: Job? = null

    fun preview(id: Long, text: String, language: String, speaker: Int?, endSamples: Long, readAloud: Boolean) {
        finish()
        val fragment = CaptionFragment(id, text, language, speaker, endSamples, now(), readAloud)
        if (speculativePreview) {
            if (!offerPreview(fragment)) {
                failed(fragment)
                return
            }
            fragment.markOffered()
        }
        pending = fragment
        // One deadline for the entire row. New fragments must never postpone speech indefinitely.
        expiry = scope.launch {
            delay(fragment.windowMs)
            if (pending?.id == id) finish()
        }
    }

    private fun failed(fragment: CaptionFragment) {
        // Even the first fragment may have carried an earlier speech-draft translation.
        scope.launch {
            if (isCurrent() && !fragment.superseded) onFailedRevision(fragment.id)
        }
    }

    private fun offerPreview(fragment: CaptionFragment): Boolean =
        bridge.offer(fragment.id, fragment.text, fragment.language,
            valid = { !fragment.superseded }, onFailure = { failed(fragment) }) { line, translation, timing ->
            scope.launch {
                if (fragment.superseded || !isCurrent()) return@launch
                val tentative = pending === fragment
                if (tentative) fragment.show(translation)
                // If finish(false) arrived before inference returned, keep the result for history
                // but do not let a later speech toggle read it out.
                display(line, translation, timing, tentative || fragment.muted)
                if (fragment.muted) commit(line, translation, false)
            }
        }

    fun continueWith(text: String, language: String?, speaker: Int?, endSamples: Long): CaptionFragment? {
        val previous = pending ?: return null
        if (previous.joins(text, language, speaker, endSamples, now())) {
            val next = previous.extend(text, endSamples)
            val tentative = next.canExtend
            if (tentative && !speculativePreview) {
                // Finals-only engines join unfinished fragments without double-decoding.
                previous.supersede()
                pending = next
                return previous
            }
            val accepted = if (tentative) offerPreview(next) else
                bridge.offer(next.id, next.text, next.language, onFailure = { failed(next) })
            if (accepted) {
                next.markOffered()
                previous.supersede()
                if (tentative) pending = next else {
                    pending = null
                    expiry?.cancel()
                    expiry = null
                }
                return previous
            }
        }
        // Keep the previous translation on rejection. The caller still owns the new caption.
        finish()
        return null
    }

    fun finish(readAloud: Boolean = true, flushUnoffered: Boolean = true) {
        val previous = pending ?: return
        pending = null
        expiry?.cancel()
        expiry = null
        val settled = previous.settle(readAloud)
        if (settled != null) {
            commit(previous.id, settled, readAloud)
        } else if (!previous.offered && flushUnoffered) {
            previous.markOffered()
            val accepted = if (readAloud) {
                bridge.offer(previous.id, previous.text, previous.language, onFailure = { failed(previous) })
            } else {
                offerPreview(previous)
            }
            if (!accepted) failed(previous)
        }
    }
}
