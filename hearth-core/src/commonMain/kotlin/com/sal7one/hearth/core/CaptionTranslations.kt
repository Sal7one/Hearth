package com.sal7one.hearth.core

/** One fixed local model and target per caption timeline. The owner serializes access. */
class CaptionTranslations {
    private data class Key(val text: String, val source: String)
    private val entries = linkedMapOf<Key, String>()

    fun lookup(text: String, source: String): String? {
        if (text.length > MAX_INPUT || source.length > 32) return null
        val key = Key(text, source)
        val hit = entries.remove(key) ?: return null
        entries[key] = hit
        return hit
    }

    fun remember(text: String, source: String, translation: String) {
        if (text.length > MAX_INPUT || source.length > 32 || translation.length > 4096 || translation.isBlank()) return
        val key = Key(text, source)
        entries.remove(key)
        entries[key] = translation
        if (entries.size > 32) entries.remove(entries.keys.first())
    }

    fun clear() = entries.clear()

    private companion object {
        const val MAX_INPUT = 2000
    }
}
