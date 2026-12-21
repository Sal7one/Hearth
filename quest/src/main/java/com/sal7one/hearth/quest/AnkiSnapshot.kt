package com.sal7one.hearth.quest

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.InputStream

/** Parse a whole snapshot before asking the learner to replace anything. The caller owns the stream. */
data class AnkiSnapshot(val language: String, val cards: List<WordCard>) {
    companion object {
        private const val MAX_BYTES = 2 * 1024 * 1024
        private val noteId = Regex("[A-Za-z0-9_-]{1,96}")
        private val fields = setOf("id", "term", "translation", "example", "pinyin")

        fun read(input: InputStream): AnkiSnapshot {
            val bytes = try {
                input.readNBytes(MAX_BYTES + 1)
            } catch (_: Exception) {
                throw IllegalArgumentException("Could not read the Anki file.")
            }
            require(bytes.size <= MAX_BYTES) { "Choose an Anki snapshot no larger than 2 MiB." }
            // Parser exceptions can contain fragments of the learner's notes.
            val root = try {
                Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as JsonObject
            } catch (_: Exception) {
                throw IllegalArgumentException("Choose a valid UTF-8 Anki snapshot.")
            }
            require(root.keys == setOf("version", "language", "notes") && root["version"] == JsonPrimitive(1)) {
                "Choose a version 1 Anki snapshot."
            }
            val language = root.text("language")
            require(language in RoomWords.languages) { "Unsupported Anki language." }
            val notes = root["notes"] as? JsonArray ?: throw IllegalArgumentException("Missing Anki notes.")
            require(notes.size in 1..WordCards.MAX_IMPORTED) { "Choose a snapshot with 1–${WordCards.MAX_IMPORTED} notes." }
            val seen = mutableSetOf<String>()
            val cards = notes.map { note ->
                require(note is JsonObject && note.keys.all { it in fields }) { "Unrecognized Anki note fields." }
                val id = note.text("id")
                require(noteId.matches(id) && seen.add(id)) { "Invalid or duplicate Anki note ID." }
                WordCard(
                    id = "anki-$language-$id",
                    term = note.text("term").trim(),
                    translation = note.text("translation").trim(),
                    example = note.text("example", optional = true).trim(),
                    targetLanguage = language,
                    pinyin = note.text("pinyin", optional = true).trim(),
                )
            }
            return AnkiSnapshot(language, cards)
        }

        private fun JsonObject.text(key: String, optional: Boolean = false): String {
            if (optional && key !in this) return ""
            val value = this[key]
            require(value is JsonPrimitive && value.isString) { "Missing or invalid Anki text field." }
            return value.content
        }
    }
}
