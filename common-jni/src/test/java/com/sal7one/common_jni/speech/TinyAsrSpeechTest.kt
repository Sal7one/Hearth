package com.sal7one.common_jni.speech

import org.junit.Assert.*
import org.junit.Test

class TinyAsrSpeechTest {
    @Test fun explicitSourceReachesRuntimeIntact() {
        val profile = SpeechProfile.TINYASR_ZH
        assertEquals("zh-hant", profile.runtimeSourceLanguage("ZH_HANT"))
        assertEquals("ar-levantine", SpeechProfile.TINYASR_AR.runtimeSourceLanguage("ar-Levantine"))
        assertFalse(SpeechProfile.TINYASR_AR.acceptsSource("ar-unsupported"))
        SpeechOptions(sourceLanguage = "zh-hant", numThreads = 2).validate(profile)
        for (source in listOf("auto", "zh", "ru", "zh-unknown")) {
            assertTrue(runCatching { SpeechOptions(sourceLanguage = source).validate(profile) }.isFailure)
        }
        assertTrue(runCatching {
            SpeechOptions(sourceLanguage = "zh-hans", acceleration = SpeechAcceleration.VULKAN).validate(profile)
        }.isFailure)
    }

    @Test fun autoOnASingleLanguageResolvesToTheOnlyValidTag() {
        val profile = SpeechProfile.TINYASR_AM
        SpeechOptions().validate(profile)
        assertEquals("am", profile.runtimeSourceLanguage("auto"))
        assertFalse(profile.acceptsSource("en"))
        assertTrue(profile.capabilities.partialResults)
        assertEquals(SpeechStreamingKind.CACHE_AWARE, profile.capabilities.streaming)
    }
}
