package com.sal7one.hearth.quest

import org.junit.Assert.*
import org.junit.Test

class TutorPracticeTest {
    @Test fun everyGuidedPathHasFourRepliesAndCompletePrompts() {
        for (language in listOf("es", "zh", "ru", "ar")) {
            fun checkPhrase(phrase: TutorReply) {
                assertTrue(phrase.english.isNotBlank() && phrase.text.isNotBlank())
                assertEquals(language == "zh", phrase.pronunciation.isNotBlank())
            }
            fun visit(turn: TutorTurn, depth: Int) {
                checkPhrase(turn.prompt)
                assertEquals(if (depth == 4) 0 else 2, turn.options.size)
                for (option in turn.options) {
                    checkPhrase(option.phrase)
                    assertEquals(option, turn.match(option.phrase.text))
                    if (language == "zh") assertEquals(option, turn.match(option.phrase.pronunciation))
                    visit(option.next, depth + 1)
                }
            }
            for (scene in listOf(TutorScene.Cafe, TutorScene.Trip)) {
                val lesson = tutorLesson(language, scene)
                assertNotEquals(lesson.options[0].next.prompt, lesson.options[1].next.prompt)
                visit(lesson, 0)
            }
        }
    }

    @Test fun acceptsNaturalDictationPunctuationAndPinyinWithoutConfusingNegation() {
        val cafe = tutorLesson("es", TutorScene.Cafe)
        assertEquals("With milk or black?", cafe.match("Un cafe por favor")?.next?.prompt?.english)
        assertEquals("With lemon or mint?", cafe.match("Un té, por favor.")?.next?.prompt?.english)
        assertNull(cafe.match("No quiero un té, por favor."))
        assertNull(cafe.match("   "))
        val mandarin = tutorLesson("zh", TutorScene.Cafe)
        assertEquals("With milk or black?", mandarin.match("yi bei kafei xiexie")?.next?.prompt?.english)
    }
}
