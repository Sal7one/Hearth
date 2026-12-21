package com.sal7one.hearth.quest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AnkiSnapshotTest {
    private val note = """{"id":"key_1-A","term":"cup","translation":"la taza"}"""
    private fun snapshot(notes: String = note, language: String = "es") =
        """{"version":1,"language":"$language","notes":[$notes]}"""

    private fun reject(json: String) {
        val error = assertThrows(IllegalArgumentException::class.java) { AnkiSnapshot.read(json.byteInputStream()) }
        assertNull(error.cause)
        assertFalse(error.message.orEmpty().contains("private content"))
    }

    @Test fun preservesLanguageScopedIdsAndUnicodeAndAcceptsMissingOptionalFields() {
        assertEquals(WordCard("anki-es-key_1-A", "cup", "la taza"),
            AnkiSnapshot.read(snapshot().byteInputStream()).cards.single())
        val zh = """{"term":" cup ","id":"key_1-A","pinyin":"bēizi","translation":"杯子","example":"杯子在哪里？"}"""
        val imported = AnkiSnapshot.read(snapshot(zh, "zh").byteInputStream())
        assertEquals("zh", imported.language)
        assertEquals(WordCard("anki-zh-key_1-A", "cup", "杯子", "杯子在哪里？", targetLanguage = "zh", pinyin = "bēizi"),
            imported.cards.single())
    }

    @Test fun oneInvalidNoteRejectsTheEntireSnapshotWithoutLeakingContent() {
        for (bad in listOf(
            note, "null", "{}", note.replace("key_1-A", "private content"),
            note.replace("key_1-A", "x".repeat(97)),
            note.replace("key_1-A", "two").replace("\"cup\"", "42"),
            note.replace("key_1-A", "two").replace("cup", "   "),
            note.replace("key_1-A", "two").replace("la taza", "💡".repeat(61)),
            note.replace("key_1-A", "two").dropLast(1) + ""","other":"private content"}""",
            note.replace("key_1-A", "two").dropLast(1) + ""","example":null}""",
            note.replace("key_1-A", "two").dropLast(1) + ""","pinyin":"bēizi"}""",
        )) reject(snapshot("$note,$bad"))
        reject(snapshot(""))
        reject(snapshot(language = "fr"))
        reject(snapshot().replace(":1,", ":\"1\","))
        reject(snapshot().replace(":1,", ":2,"))
        reject(snapshot().dropLast(1) + ""","name":"private content"}""")
        reject("""{"notes":"private content"""")
    }

    @Test fun checksStrictUtf8AndBoundsBeforeAcceptingAnyNote() {
        val invalid = snapshot().replace("cup", "private content").toByteArray()
        invalid[invalid.indexOf('p'.code.toByte())] = 0xff.toByte()
        assertThrows(IllegalArgumentException::class.java) { AnkiSnapshot.read(invalid.inputStream()) }
        val oversized = ByteArray(2 * 1024 * 1024 + 1234) { 32 }
        snapshot().toByteArray().copyInto(oversized)
        val stream = oversized.inputStream()
        assertThrows(IllegalArgumentException::class.java) { AnkiSnapshot.read(stream) }
        assertEquals(1233, stream.available())
        val maximum = (1..WordCards.MAX_IMPORTED).joinToString(",") { note.replace("key_1-A", "id_$it") }
        assertEquals(WordCards.MAX_IMPORTED, AnkiSnapshot.read(snapshot(maximum).byteInputStream()).cards.size)
        reject(snapshot("$maximum,$note"))
    }
}
