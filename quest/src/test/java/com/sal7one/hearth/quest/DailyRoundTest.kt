package com.sal7one.hearth.quest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class DailyRoundTest {
    @get:Rule val folder = TemporaryFolder()
    private var day = LocalDate.of(2026, 12, 21)
    private fun reopen() = WordCards(folder.root) { day }

    private fun WordCards.finish(start: DailyRound): DailyRound {
        var round = start
        repeat(round.questions.size - round.answered) {
            round = answer(round, round.current!!.card.translation)
        }
        assertTrue(round.complete)
        return round
    }

    @Test fun roomDecksShareConceptsWithExamplesReadingHintsAndUnambiguousChoices() {
        val store = reopen()
        val terms = RoomWords.forLanguage("es").map { it.term }
        assertEquals(listOf("es", "zh", "ru", "ar"), RoomWords.languages)
        assertTrue(terms.size >= 24 && terms.distinct().size == terms.size)
        for (language in RoomWords.languages) {
            val cards = RoomWords.forLanguage(language)
            assertEquals(terms, cards.map { it.term })
            for (card in cards) {
                assertEquals(language, card.targetLanguage)
                assertEquals(card, RoomWords.byId(card.id))
                assertEquals(language == "zh", card.pinyin.isNotBlank())
                assertTrue(card.example.isNotBlank() && !RoomWords.englishExample(card).isNullOrBlank())
            }
            val first = store.round(language)
            assertEquals(5, first.questions.size)
            assertEquals(5, first.questions.map { it.room }.distinct().size)
            first.questions.forEach { question ->
                assertEquals(3, question.choices.distinct().size)
                assertEquals(1, question.choices.count { it == question.card.translation })
            }
        }
        assertTrue(store.cards.value.isEmpty())
    }

    @Test fun resumedRoundRejectsDoubleTapsAndRevisitsMissesWithoutInflatingTheStreak() {
        val store = reopen()
        val first = store.round("es")
        val missed = first.current!!
        val wrong = missed.choices.first { it != missed.card.translation }
        val second = store.answer(first, wrong)
        assertEquals(0, second.correct)
        assertEquals(1, second.answered)
        assertEquals(second, store.answer(first, wrong))
        assertThrows(IllegalArgumentException::class.java) { store.answer(second, "unknown") }
        val restored = reopen()
        assertEquals(second, restored.round("es"))
        val completed = restored.finish(second)
        assertEquals(4, completed.correct)
        assertEquals(1, completed.streak)
        assertEquals(1, restored.finish(restored.round("ru")).streak)
        val practice = restored.practice("es")
        assertTrue(practice.practice)
        assertEquals(missed.card.id, practice.current!!.card.id)
        assertEquals(1, restored.finish(practice).streak)
        assertEquals(completed, reopen().round("es"))
        day = day.plusDays(1)
        val tomorrow = restored.round("es")
        assertFalse(tomorrow.complete)
        assertNotEquals(first.questions.map { it.card.id }, tomorrow.questions.map { it.card.id })
        assertThrows(IllegalArgumentException::class.java) { restored.answer(first, wrong) }
        assertEquals(2, restored.finish(tomorrow).streak)
        day = day.plusDays(2)
        val later = reopen()
        val reset = later.round("ar")
        assertEquals(0, reset.streak)
        assertEquals(1, later.finish(reset).streak)
    }

    @Test fun roomPinsAndCustomCardsTakePriorityAndMissingImportsAreReplacedWithoutChangingTheScore() {
        val store = reopen()
        val custom = store.save("suitcase", "la maleta", "")
        val a = WordCard("anki-es-one", "gloves", "los guantes")
        val b = WordCard("anki-es-two", "scarf", "la bufanda")
        store.replaceImported("es", listOf(a, b))
        val first = store.round("es", setOf(custom.id))
        assertEquals(custom, first.current!!.card)
        val second = store.answer(first, custom.translation)
        assertTrue(second.current!!.card.imported)
        assertEquals(second, reopen().round("es"))
        assertEquals(1, store.cards.value.single { it.id == custom.id }.knownCount)
        store.replaceImported("es", emptyList())
        val refreshed = store.answer(second, second.current!!.card.translation)
        assertEquals(1, refreshed.answered)
        assertEquals(1, refreshed.correct)
        assertTrue(refreshed.questions.none { it.card.imported })
        val restored = reopen()
        assertEquals(refreshed, restored.round("es"))
        assertEquals(5, restored.finish(refreshed).correct)
    }
}
