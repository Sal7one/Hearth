package com.sal7one.common_jni.translation

import com.sal7one.common_jni.speech.TranslationDirection

/** Recover a missing ASR language only when the chosen translator and caption script agree. */
internal object TranslationSourceEvidence {
    fun resolve(source: String?, text: String, target: String, directions: Set<TranslationDirection>): String? {
        val reported = source?.let(TranslationLanguages::normalize)
        if (reported != null && reported !in setOf("", "auto", "und", "mul")) return reported
        val scripts = text.codePoints().toArray().asSequence()
            .filter(Character::isLetter)
            .map(Character.UnicodeScript::of).toList()
        if (scripts.size < 2) return null
        val candidates = directions.asSequence().filter { it.target == target }
            .map { it.source }.distinct().filter { candidate ->
                val matching = scripts.count { script -> matches(candidate, script) }
                matching * 2 > scripts.size
            }.toList()
        return candidates.singleOrNull()
    }

    // Jisr can decode to the token limit on a line entirely in a third script.
    // Leave short names, numbers and mixed-language captions alone. Never reroute a provider.
    fun outsideJisrScripts(text: String): Boolean {
        var letters = 0
        var script: Character.UnicodeScript? = null
        var offset = 0
        while (offset < text.length) {
            val code = text.codePointAt(offset)
            offset += Character.charCount(code)
            if (!Character.isLetter(code)) continue
            val current = Character.UnicodeScript.of(code)
            when (current) {
                Character.UnicodeScript.ARABIC, Character.UnicodeScript.LATIN -> return false
                Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED, Character.UnicodeScript.UNKNOWN -> continue
                else -> {
                    if (script != null && current != script) return false
                    script = current
                    letters++
                }
            }
        }
        return letters >= 6
    }

    private fun matches(language: String, script: Character.UnicodeScript): Boolean =
        IndexTranslationLanguages.matchesScript(language, script)
}
