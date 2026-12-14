package com.sal7one.transiber.caption

/** Tentative, session-only labels from explicit spoken introductions. Never match voices. */
internal class CaptionSpeakerNames {
    private val names = arrayOfNulls<String>(9)
    private val ambiguous = BooleanArray(9)

    fun observe(speaker: Int, text: String): String? {
        if (speaker !in 1..8 || ambiguous[speaker]) return null
        if (text.length <= 96) {
            val name = (english.matchEntire(text) ?: arabic.matchEntire(text))?.groupValues?.get(1)
            if (name != null) {
                val previous = names[speaker]
                if (previous != null && !previous.equals(name, ignoreCase = true)) {
                    ambiguous[speaker] = true
                    names[speaker] = null
                } else names[speaker] = name
            }
        }
        return names[speaker]
    }

    fun clear() {
        names.fill(null)
        ambiguous.fill(false)
    }

    private companion object {
        val english = Regex("""(?i:(?:(?:hello|hi)[,.!]?\s+)?my name is )(\p{Lu}[\p{Ll}\p{M}]{1,29})[.!]?""")
        val arabic = Regex("""(?:(?:مرحبا|أهلا)[،,.!]?\s+)?[اإ]سمي ([ء-غف-ي][ء-غف-يَ-ْ]{1,29})[.!]?""")
    }
}
