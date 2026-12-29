package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.SpeechBackend
import com.sal7one.common_jni.speech.SpeechProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechDeliveryPolicyTest {
    private val policy = SpeechDeliveryPolicy

    @Test fun automaticTimingCoversEveryLocalSpeechProfile() {
        for (profile in SpeechProfile.entries) {
            val recommended = policy.recommended(profile)
            val expected = when {
                profile == SpeechProfile.PARAKEET_110M ||
                    profile == SpeechProfile.NEMOTRON_3_5_ASR_0_6B -> SpeechTuning(6_000, 600)
                profile == SpeechProfile.PARAKEET_UNIFIED_EN -> SpeechTuning(8_000, 600)
                profile.backend in setOf(SpeechBackend.MOONSHINE, SpeechBackend.PHONON,
                    SpeechBackend.TRANSCRIBEPSY, SpeechBackend.TSTT) -> SpeechTuning(4_000, 400)
                else -> SpeechTuning(4_000, 600)
            }
            assertEquals(profile.id, expected, recommended)
            assertTrue(profile.id, SpeechTuning.isValid(recommended.maxUtteranceMs, recommended.silenceMs))
            assertEquals(profile.id, recommended, policy.effective(profile, null))
            assertEquals(profile.id, recommended, policy.effective(profile, SpeechTuning(1_001, 600)))
            assertEquals(profile.id, recommended, policy.effective(profile, SpeechTuning(4_000, 180)))
        }
    }

    @Test fun manualWindowsIncludingStandardOverrideTheRecommendation() {
        for (profile in SpeechProfile.entries) {
            val presets = SpeechTuning.PRESETS + SpeechTuning(3_420, 580)
            for (choice in presets) {
                assertEquals(profile.id, choice, policy.effective(profile, choice))
            }
            if (SpeechTuning.offersPatient(profile)) {
                assertEquals(profile.id, SpeechTuning.PATIENT, policy.effective(profile, SpeechTuning.PATIENT))
            }
        }
    }

    @Test fun onlyNativeStreamsAndEligibleParakeetWindowsAdvertiseDrafts() {
        for (profile in SpeechProfile.entries) {
            val windows = listOf(1_200, 1_980, 2_000, 3_980, 4_000, 12_000, policy.recommended(profile).maxUtteranceMs)
            for (window in windows) {
                val expected = when {
                    profile.backend in setOf(SpeechBackend.NEMOTRON_3_5, SpeechBackend.TINYASR,
                        SpeechBackend.VOXTRAL_REALTIME) -> SpeechDeliveryOutput.NATIVE_DRAFTS
                    profile == SpeechProfile.PARAKEET_110M && window >= 2_000 -> SpeechDeliveryOutput.PREVIEWS
                    profile == SpeechProfile.PARAKEET_UNIFIED_EN && window >= 4_000 -> SpeechDeliveryOutput.PREVIEWS
                    else -> SpeechDeliveryOutput.FINALS
                }
                assertEquals("${profile.id} window=$window", expected, policy.output(profile, SpeechTuning(window, 600)))
            }
        }
    }
}
