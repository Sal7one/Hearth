package com.sal7one.hearth.quest

import com.sal7one.hearth.core.providers.CloudProvider
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudVoicesTest {
    @Test fun explicitVoiceUsesOnlyItsOwnCredentialAndReleasesAudio() = runBlocking<Unit> {
        val requests = mutableListOf<Request>()
        val bytes = byteArrayOf(1, 2, 3)
        val factory = CloudVoices({ request, _ -> requests += request; bytes }, { _, audio -> assertArrayEquals(byteArrayOf(1, 2, 3), audio) })
        val provider = CloudProvider.ELEVENLABS
        val model = provider.ttsModels.first()
        val id = provider.voiceOptions(model).getValue("Talia")
        val connection = factory.connect(provider, model, id, "fixture-tts")
        assertTrue(requests.isEmpty())
        connection.play(RuntimeEnvironment.getApplication(), "¿Dónde está la taza?", "es")
        val request = requests.single()
        assertEquals("https://api.elevenlabs.io/v1/text-to-speech/$id?output_format=mp3_44100_128", request.url.toString())
        assertTrue(request.body!!.isOneShot())
        assertEquals("fixture-tts", request.header("xi-api-key"))
        assertNull(request.header("Authorization"))
        val json = JSONObject(Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
        assertEquals("es", json.getString("language_code"))
        assertEquals("¿Dónde está la taza?", json.getString("text"))
        assertFalse(json.toString().contains("fixture-tts"))
        assertArrayEquals(ByteArray(3), bytes)
        for (key in listOf("", "a\nb", "sk-or-wrong", "sk-proj-wrong")) {
            assertThrows(IllegalArgumentException::class.java) { factory.connect(provider, model, id, key) }
        }
        assertThrows(IllegalArgumentException::class.java) { factory.connect(provider, model, "../other", "fixture") }
    }

    @Test fun cloudVoiceRoutesAreExplicitAndCredentialsNeverCrossProviders() = runBlocking<Unit> {
        for (provider in listOf(CloudProvider.OPENAI, CloudProvider.OPENROUTER)) {
            val router = provider == CloudProvider.OPENROUTER
            val key = if (router) "sk-or-fixture" else "sk-proj-fixture"
            val otherKey = if (router) "sk-proj-fixture" else "sk-or-fixture"
            val model = provider.ttsModels.first()
            val voice = provider.defaultVoice
            val requests = mutableListOf<Request>()
            val bytes = byteArrayOf(1, 2, 3)
            val factory = CloudVoices({ request, route ->
                assertEquals(provider, route)
                requests += request
                bytes
            }, { _, audio -> assertSame(bytes, audio) })
            assertThrows(IllegalArgumentException::class.java) { factory.connect(provider, model, voice, otherKey) }
            assertThrows(IllegalArgumentException::class.java) { factory.connect(provider, "eleven_v4", voice, key) }
            assertThrows(IllegalArgumentException::class.java) { factory.connect(provider, model, "../bad", key) }
            val connection = factory.connect(provider, model, voice, key)
            assertThrows(IllegalArgumentException::class.java) { connection.reselect("eleven_v4", "voice-id") }
            assertTrue(requests.isEmpty())
            connection.play(RuntimeEnvironment.getApplication(), "你好", "zh")
            val request = requests.single()
            assertEquals(if (router) "https://openrouter.ai/api/v1/audio/speech" else "https://api.openai.com/v1/audio/speech",
                request.url.toString())
            assertTrue(request.body!!.isOneShot())
            assertEquals("Bearer $key", request.header("Authorization"))
            assertNull(request.header("xi-api-key"))
            assertEquals(if (router) "audio/wav" else "audio/mpeg", request.header("Accept"))
            val json = JSONObject(Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
            assertEquals(model, json.getString("model"))
            assertEquals(voice, json.getString("voice"))
            assertEquals("你好", json.getString("input"))
            assertEquals(if (router) "wav" else "mp3", json.getString("response_format"))
            assertFalse(json.toString().contains(key))
            assertArrayEquals(ByteArray(3), bytes)
        }
    }

    @Test fun rejectsInvalidOversizedAndErrorResponsesWithoutEchoingPrivateData() {
        fun reply(code: Int, type: String, bytes: ByteArray) = Response.Builder()
            .request(Request.Builder().url("https://example.invalid/").build())
            .protocol(Protocol.HTTP_1_1).code(code).message("private")
            .body(bytes.toResponseBody(type.toMediaType())).build()
        val mp3 = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 1, 2)
        val wav = "RIFF1234WAVE".encodeToByteArray() + ByteArray(64)
        assertArrayEquals(mp3, readVoice(reply(200, "audio/mpeg", mp3), CloudProvider.ELEVENLABS))
        assertArrayEquals(mp3, readVoice(reply(200, "application/octet-stream", mp3), CloudProvider.OPENAI))
        assertArrayEquals(wav, readVoice(reply(200, "audio/wav", wav), CloudProvider.OPENROUTER))
        assertThrows(ServiceFailure::class.java) { readVoice(reply(200, "audio/wav", mp3), CloudProvider.OPENROUTER) }
        assertThrows(ServiceFailure::class.java) { readVoice(reply(200, "audio/mpeg", wav), CloudProvider.OPENAI) }
        for (bad in listOf(reply(403, "audio/mpeg", mp3), reply(200, "text/html", mp3),
            reply(200, "audio/mpeg", "private".encodeToByteArray()), reply(200, "audio/mpeg", ByteArray(2097153)))) {
            val failure = assertThrows(ServiceFailure::class.java) { readVoice(bad, CloudProvider.ELEVENLABS) }
            assertFalse(failure.message.orEmpty().contains("private"))
        }
    }

    @Test fun switchingToLocalStopsAnActiveRequestAndDropsTheConnection() {
        var interrupted = false
        val voice = Pronunciation(RuntimeEnvironment.getApplication()) {}
        val bytes = byteArrayOf(1, 2, 3)
        val factory = CloudVoices({ _, _ -> bytes }, { _, _ ->
            try { awaitCancellation() } finally { interrupted = true }
        })
        val provider = CloudProvider.OPENROUTER
        try {
            voice.useNetwork(factory.connect(provider, provider.ttsModels.first(), provider.defaultVoice, "sk-or-fixture"))
            voice.speak("Hola", "es")
            assertTrue(voice.playing.value)
            voice.useNetwork(null)
            assertTrue(interrupted)
            assertArrayEquals(ByteArray(3), bytes)
            assertFalse(voice.playing.value)
            assertNull(voice.network)
        } finally {
            voice.close()
        }
    }
}
