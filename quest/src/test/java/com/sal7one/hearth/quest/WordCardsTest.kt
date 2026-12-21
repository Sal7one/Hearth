package com.sal7one.hearth.quest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataOutputStream
import java.io.IOException

class WordCardsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun correctionsKeepTheIdAndProgressAndReviewRotatesTheDeckAcrossRestarts() {
        val store = WordCards(folder.root)
        val cup = store.save(" cup ", " كوب ", " Where is the cup? ", targetLanguage = "ar")
        val shelf = store.save("shelf", "رف", "", targetLanguage = "ar")
        assertNotEquals(cup.id, shelf.id)
        assertEquals(listOf(shelf, cup), store.cards.value)
        store.review(shelf.id, known = false)
        assertEquals(cup, store.cards.value.first())
        store.review(shelf.id, known = true)
        val fixed = store.save("the shelf", "الرف", "On the shelf.", shelf.id)
        assertEquals(shelf.id, fixed.id)
        assertEquals(2, fixed.reviewCount)
        assertEquals(1, fixed.knownCount)
        assertEquals(listOf(fixed, WordCard(cup.id, "cup", "كوب", "Where is the cup?", targetLanguage = "ar")),
            WordCards(folder.root).cards.value)
    }

    @Test fun deletionSurvivesRestartAndStaleActionsCannotRecreateTheCard() {
        val store = WordCards(folder.root)
        val id = store.save("cup", "كوب", "").id
        store.remove(id)
        store.review(id, known = true)
        assertThrows(IllegalArgumentException::class.java) { store.save("cup", "كوب", "", id) }
        assertTrue(WordCards(folder.root).cards.value.isEmpty())
    }

    @Test fun invalidEditsAndOverflowDoNotEvictSavedCards() {
        val store = WordCards(folder.root)
        val cup = store.save("cup", "كوب", "")
        assertThrows(IllegalArgumentException::class.java) { store.save(" ", "كوب", "", cup.id) }
        assertThrows(IllegalArgumentException::class.java) { store.save("cup", " ", "", cup.id) }
        assertThrows(IllegalArgumentException::class.java) { store.save("cup", "كوب", "x".repeat(WordCards.MAX_EXAMPLE + 1), cup.id) }
        repeat(WordCards.MAX_CARDS - 1) { store.save("shelf $it", "رف $it", "") }
        assertThrows(IllegalArgumentException::class.java) { store.save("door", "باب", "") }
        assertEquals(cup, WordCards(folder.root).cards.value.last())
        store.save("the cup", "الكوب", "", cup.id)
        assertEquals(WordCards.MAX_CARDS, store.cards.value.size)
    }

    @Test fun aFailedWriteDoesNotPublishAnUnsavedReview() {
        val directory = folder.newFolder("deck")
        val store = WordCards(directory)
        val cup = store.save("cup", "كوب", "")
        assertTrue(directory.renameTo(folder.root.resolve("unavailable")))
        assertThrows(IOException::class.java) { store.review(cup.id, known = true) }
        assertEquals(listOf(cup), store.cards.value)
    }

    @Test fun originalArabicFileKeepsItsIdsExamplesAndScoresAcrossMigration() {
        DataOutputStream(folder.root.resolve("word-cards.bin").outputStream()).use {
            it.writeInt(0x48435731)
            it.writeInt(1)
            listOf("original-id", "cup", "كوب", "Where is the cup?", "en", "ar").forEach(it::writeUTF)
            it.writeInt(4)
            it.writeInt(3)
        }
        val store = WordCards(folder.root)
        val original = WordCard("original-id", "cup", "كوب", "Where is the cup?", "en", "ar", 4, 3)
        assertEquals(original, store.cards.value.single())
        val book = store.save("book", "书", "这是一本书。", targetLanguage = "zh", pinyin = "shū")
        assertEquals("es", store.save("tea", "el té", "").targetLanguage)
        assertEquals(listOf(book, original), WordCards(folder.root).cards.value.drop(1))
    }

    @Test fun snapshotsReplaceOnlyTheirImportedLanguageAndRejectInvalidUpdatesAtomically() {
        val store = WordCards(folder.root)
        val custom = store.save("door", "la puerta", "")
        val zh = WordCard("anki-zh-1", "key", "钥匙", targetLanguage = "zh", pinyin = "yàoshi")
        val es = WordCard("anki-es-1", "key", "llave")
        store.upsert(listOf(es, es.copy(id = "anki-es-2", term = "lamp", translation = "lámpara"), zh))
        store.review(es.id, true)
        val corrected = es.copy(translation = "la llave")
        assertEquals(1, store.replaceImported("es", listOf(corrected)))
        val expected = setOf(corrected.copy(reviewCount = 1, knownCount = 1), custom, zh)
        assertEquals(expected, WordCards(folder.root).cards.value.toSet())
        for (invalid in listOf(listOf(es, es), listOf(zh), listOf(custom), List(WordCards.MAX_IMPORTED + 1) { es })) {
            assertThrows(IllegalArgumentException::class.java) { store.replaceImported("es", invalid) }
        }
        assertEquals(expected, WordCards(folder.root).cards.value.toSet())
        store.replaceImported("es", emptyList())
        assertEquals(setOf(custom, zh), WordCards(folder.root).cards.value.toSet())
    }
}
