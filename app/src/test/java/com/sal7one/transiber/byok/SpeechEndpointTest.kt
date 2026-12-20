package com.sal7one.transiber.byok

import com.sal7one.transiber.byok.CloudConfigStore.Provider
import org.junit.Assert.*
import org.junit.Test

class SpeechEndpointTest {
    @Test fun credentialsAreScopedByProviderAndCanonicalServerRoot() {
        fun custom(base: String) = SpeechEndpoint.parse(Provider.CUSTOM, base)
        val saved = custom("https://voice.example/v1")
        assertEquals(saved.keyField, custom("https://VOICE.example:443/v1/audio/transcriptions/").keyField)
        assertNotEquals(saved.keyField, custom("https://voice.example/v2").keyField)
        assertNotEquals(saved.keyField, custom("https://voice.example:444/v1").keyField)
        assertNotEquals(saved.keyField, custom("https://other.example/v1").keyField)
        assertNotEquals(SpeechEndpoint.openAi.keyField, custom(Provider.OPENAI.baseUrl).keyField)
        assertThrows(IllegalArgumentException::class.java) {
            SpeechEndpoint.parse(Provider.OPENAI, Provider.OPENROUTER.baseUrl)
        }
    }

    @Test fun invalidRootsAndTranscriptionOnlyRoutesFailBeforeDispatch() {
        listOf("http://voice.example", "https://voice.example/v1?query", "https://voice.example/#fragment",
            "https://name@voice.example", "https://voice.example:65536").forEach {
            assertThrows(IllegalArgumentException::class.java) { SpeechEndpoint.parse(Provider.CUSTOM, it) }
        }
        val router = SpeechEndpoint.parse(Provider.OPENROUTER, "https://openrouter.ai")
        assertEquals(Provider.OPENROUTER.baseUrl, router.root)
        assertThrows(IllegalArgumentException::class.java) {
            BatchSpeech(router, Provider.OPENROUTER.sttModel).requireAudioTranslation()
        }
        val ming = SpeechEndpoint.parse(Provider.CUSTOM, "https://voice.example/v1")
        assertThrows(IllegalArgumentException::class.java) {
            BatchSpeech(ming, "inclusionAI/Ming-3.0-asr-tiny").requireAudioTranslation()
        }
        BatchSpeech(SpeechEndpoint.openAi, "whisper-1").requireAudioTranslation()
    }
}
