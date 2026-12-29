package com.sal7one.transiber.byok

import org.json.JSONObject
import kotlin.math.roundToLong

/** Collect stable segments while replacing only the current segment's hypothesis. */
internal class DeepgramTranscript {
    data class Update(val interim: String = "", val final: String? = null)

    private val settled = StringBuilder()
    private var draft = ""
    private var lastWordMs: Long? = null
    private var publishedThroughMs = -1L
    private var pendingEndMs: Long? = null

    private fun interim() = when {
        settled.isEmpty() -> draft
        draft.isEmpty() -> settled.toString()
        else -> "$settled $draft"
    }

    fun accept(event: JSONObject): Update {
        val alternative = event.optJSONObject("channel")?.optJSONArray("alternatives")?.optJSONObject(0)
        val text = alternative?.optString("transcript").orEmpty().trim()
        val words = alternative?.optJSONArray("words")
        val wordMs = words?.optJSONObject(words.length() - 1)?.millis("end")
        // A late copy of a stable segment must not replace a newer draft.
        if (wordMs != null && wordMs <= publishedThroughMs) return Update(interim())
        val end = event.optBoolean("speech_final")
        if (!event.optBoolean("is_final") && !end) {
            draft = text
            return Update(interim())
        }
        draft = ""
        if (text.isNotEmpty()) {
            if (settled.isNotEmpty()) settled.append(' ')
            settled.append(text)
            lastWordMs = wordMs
        }
        // A speaker can keep talking without an endpoint. Publish stable text before it grows too large.
        return if (end || (lastWordMs != null && lastWordMs == pendingEndMs) ||
            settled.length >= MAX_PENDING_CHARS) Update(final = finish())
            else Update(interim = settled.toString())
    }

    /** A separate silence event may precede its final result or follow a newer draft. */
    fun utteranceEnd(event: JSONObject): Update? {
        val end = event.millis("last_word_end") ?: return null
        if (end <= publishedThroughMs || end < (lastWordMs ?: -1L)) return null
        if (end != lastWordMs) {
            pendingEndMs = end
            return null
        }
        return Update(interim = draft, final = finish())
    }

    fun finish(): String? {
        val text = settled.toString().takeIf { it.isNotEmpty() }
        lastWordMs?.let { publishedThroughMs = it }
        lastWordMs = null
        pendingEndMs = null
        settled.clear()
        return text
    }

    private fun JSONObject.millis(key: String): Long? =
        optDouble(key).takeIf { it.isFinite() && it >= 0 }?.let { (it * 1000).roundToLong() }

    private companion object {
        const val MAX_PENDING_CHARS = 4096
    }
}
