package com.sal7one.hearth.quest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class WordCardsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun correctionsKeepTheIdAndProgressAndReviewRotatesTheDeckAcrossRestarts() {
        val store = WordCards(folder.root)
        val cup = store.save(" cup ", " كوب ", " Where is the cup? ")
        val shelf = store.save("shelf", "رف", "")
        assertNotEquals(cup.id, shelf.id)
        assertEquals(listOf(shelf, cup), store.cards.value)
        store.review(shelf.id, known = false)
        assertEquals(cup, store.cards.value.first())
        store.review(shelf.id, known = true)
        val fixed = store.save("the shelf", "الرف", "On the shelf.", shelf.id)
        assertEquals(shelf.id, fixed.id)
        assertEquals(2, fixed.reviewCount)
        assertEquals(1, fixed.knownCount)
        assertEquals(listOf(fixed, WordCard(cup.id, "cup", "كوب", "Where is the cup?")), WordCards(folder.root).cards.value)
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
}
