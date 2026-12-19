package com.sal7one.transiber.caption

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.sal7one.common_jni.speech.SpeechProfile
import org.junit.Assert.*
import org.junit.Test

class SpeechTuningTest {
    @Test fun patientExtendsOnlyTheThreeNewCheckpointsAndKeepsTheStandardSilenceCutoff() {
        val patient = SpeechTuning(12_000, 600)
        assertEquals(patient, SpeechTuning.PATIENT)
        assertEquals(SpeechTuning.STANDARD.silenceMs, patient.silenceMs)
        assertTrue(SpeechTuning.isValid(patient.maxUtteranceMs, patient.silenceMs))
        assertFalse(patient.isStandard)
        val supported = setOf(SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN,
            SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8)
        val written = prefs()
        for (profile in SpeechProfile.entries) {
            assertEquals(profile.id, profile in supported, SpeechTuning.offersPatient(profile))
            assertEquals(profile.id, patient.takeIf { profile in supported }, patient.presetFor(profile))
            assertNull(SpeechTuning(12_000, 620).presetFor(profile))
            SpeechTuning.writeInto(written, profile.id, patient)
            assertEquals(patient, SpeechTuning.fromPreferences(written, profile.id))
        }
        for (profile in supported) {
            SpeechTuning.writeInto(written, profile.id, SpeechTuning.STANDARD)
            assertEquals(SpeechTuning.STANDARD, SpeechTuning.fromPreferences(written, profile.id))
            SpeechTuning.writeInto(written, profile.id, null)
            assertNull(SpeechTuning.fromPreferences(written, profile.id))
        }
        assertEquals(patient, SpeechTuning.fromPreferences(written, SpeechProfile.COHERE_TRANSCRIBE_2_NANO.id))
    }

    private fun prefs(vararg pairs: Pair<String, Int>): MutablePreferences =
        mutablePreferencesOf(*pairs.map { androidx.datastore.preferences.core.intPreferencesKey(it.first) to it.second }.toTypedArray())

    @Test fun presetsMatchThemselvesAndStandardKeepsItsOriginalTiming() {
        SpeechTuning.PRESETS.forEach { preset ->
            assertTrue(preset.matches(SpeechTuning(preset.maxUtteranceMs, preset.silenceMs)))
            assertEquals(preset, preset.preset)
        }
        assertTrue(SpeechTuning(4000, 600).isStandard)
        assertEquals(SpeechTuning.STANDARD, SpeechTuning(4000, 600).preset)
        assertNull(SpeechTuning(3000, 600).preset)
    }

    @Test fun boundsMirrorSpeechOptionsValidation() {
        // Presets must stay within the runtime's accepted SpeechOptions ranges.
        SpeechTuning.PRESETS.forEach { assertTrue(SpeechTuning.isValid(it.maxUtteranceMs, it.silenceMs)) }
        assertTrue(SpeechTuning.isValid(1000, 200))
        assertTrue(SpeechTuning.isValid(15000, 2000))
        assertFalse(SpeechTuning.isValid(999, 600))
        assertFalse(SpeechTuning.isValid(15020, 600))
        assertFalse(SpeechTuning.isValid(4000, 199))
        assertFalse(SpeechTuning.isValid(4000, 2020))
        assertFalse(SpeechTuning.isValid(4010, 600))
        assertFalse(SpeechTuning.isValid(4000, 610))
    }

    @Test fun explicitStandardAndAutomaticRemainDistinctPerProfile() {
        val written = prefs()
        SpeechTuning.writeInto(written, "phonon-2", SpeechTuning.RESPONSIVE)
        assertEquals(SpeechTuning.RESPONSIVE, SpeechTuning.fromPreferences(written, "phonon-2"))
        assertNull(SpeechTuning.fromPreferences(written, "moonshine-tiny-en-v2"))

        SpeechTuning.writeInto(written, "moonshine-tiny-en-v2", SpeechTuning.STANDARD)
        assertEquals(SpeechTuning.STANDARD, SpeechTuning.fromPreferences(written, "moonshine-tiny-en-v2"))
        assertEquals(SpeechTuning.RESPONSIVE, SpeechTuning.fromPreferences(written, "phonon-2"))

        SpeechTuning.writeInto(written, "phonon-2", null)
        assertNull(SpeechTuning.fromPreferences(written, "phonon-2"))
        assertEquals(SpeechTuning.STANDARD, SpeechTuning.fromPreferences(written, "moonshine-tiny-en-v2"))
    }

    @Test fun legacyValuesStayManualUntilResetAndAutomaticDoesNotPinTheRecommendation() {
        val profile = SpeechProfile.PARAKEET_110M
        val saved = prefs("${profile.id}.window" to 3660, "${profile.id}.silence" to 480)
        fun effective() = SpeechDeliveryPolicy.effective(profile, SpeechTuning.fromPreferences(saved, profile.id))
        assertEquals(SpeechTuning(3660, 480), effective())
        for (preset in listOf(SpeechTuning.PATIENT, SpeechTuning.EAGER, SpeechTuning.STANDARD)) {
            SpeechTuning.writeInto(saved, profile.id, preset)
            assertEquals(preset, effective())
        }
        SpeechTuning.writeInto(saved, profile.id, null)
        assertEquals(SpeechDeliveryPolicy.recommended(profile), effective())
        assertTrue(saved.asMap().isEmpty())
    }

    @Test fun invalidManualWriteKeepsThePreviousPair() {
        val written = prefs()
        val id = SpeechProfile.PARAKEET_110M.id
        SpeechTuning.writeInto(written, id, SpeechTuning.PATIENT)
        assertThrows(IllegalArgumentException::class.java) {
            SpeechTuning.writeInto(written, id, SpeechTuning(4000, 610))
        }
        assertEquals(SpeechTuning.PATIENT, SpeechTuning.fromPreferences(written, id))
    }

    /**
     * The capture queue is sized from the shared 16 s backlog and never below one
     * utterance window. The old fixed 3 s ceiling sat below the default 4 s window,
     * so the queue overflowed even when the backend kept up.
     */
    @Test fun queueBudgetCoversTheBacklogAndTheUtteranceWindow() {
        // The 16 s backlog floor applies to every preset, including the eager 1200 ms one.
        assertEquals(256_000, speechQueueBudgetSamples(4000))
        assertEquals(256_000, speechQueueBudgetSamples(1200))
        assertEquals(256_000, speechQueueBudgetSamples(3000))
        // The largest window the app offers still fits inside the floor.
        assertEquals(256_000, speechQueueBudgetSamples(15000))
        assertEquals(SPEECH_BACKLOG_MS * 16, 256_000)
        // Beyond the backlog the budget grows with the window.
        assertEquals(272_000, speechQueueBudgetSamples(17000))
        SpeechTuning.PRESETS.forEach { preset ->
            assertTrue("${preset.maxUtteranceMs} ms window needs more than the backlog",
                speechQueueBudgetSamples(preset.maxUtteranceMs) >= preset.maxUtteranceMs * 16)
            assertTrue(speechQueueBudgetSamples(preset.maxUtteranceMs) <= 480_000)
        }
    }

    @Test fun corruptOrOutOfRangeStoredValuesFallBackToDefault() {
        val corrupt = prefs("phonon-2.window" to 4005, "phonon-2.silence" to 600)
        assertNull(SpeechTuning.fromPreferences(corrupt, "phonon-2"))
        val half = prefs("phonon-2.silence" to 400)
        assertNull(SpeechTuning.fromPreferences(half, "phonon-2"))
    }
}
