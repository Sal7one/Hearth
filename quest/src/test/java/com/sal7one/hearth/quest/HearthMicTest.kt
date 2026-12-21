package com.sal7one.hearth.quest

import com.sal7one.hearth.quest.HearthSpeechTurns.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class HearthMicTest {
    private val turns = HearthSpeechTurns()

    @Test fun aClearedPreviewFlushesOnceAndRepeatedUtterancesAreDistinct() {
        repeat(2) {
            assertEquals(Action.Preview, turns.advance(1600, true, "where"))
            assertEquals(Action.Hold, turns.advance(1600, true, "where"))
            assertEquals(Action.Preview, turns.advance(1600, true, "where is the cup"))
            assertEquals(Action.Finish, turns.advance(1600, false, ""))
            repeat(20) { assertEquals(Action.Hold, turns.advance(1600, false, "")) }
        }
    }

    @Test fun shortSpeechWithoutAPreviewFlushesOnSampleTime() {
        assertEquals(Action.Hold, turns.advance(1600, true, ""))
        assertEquals(Action.Hold, turns.advance(14_399, false, ""))
        assertEquals(Action.Finish, turns.advance(1, false, ""))
        assertEquals(Action.Hold, turns.advance(1600, false, ""))
    }

    @Test fun idleAudioCannotCutOffANewPhraseAndContinuousAudioIsBounded() {
        repeat(149) { assertEquals(Action.Hold, turns.advance(1600, false, "")) }
        assertEquals(Action.Preview, turns.advance(1600, false, "quiet speech"))
        repeat(58) { assertEquals(Action.Hold, turns.advance(1600, true, "quiet speech")) }
        assertEquals(Action.Finish, turns.advance(1600, true, "one more word"))
        assertEquals(Action.Preview, turns.advance(1600, true, "new"))
    }

    @Test fun idleWindowsAreRotatedEvenWithoutAnEnergyHint() {
        repeat(2) {
            repeat(149) { assertEquals(Action.Hold, turns.advance(1600, false, "")) }
            assertEquals(Action.Finish, turns.advance(1600, false, ""))
        }
    }
}
