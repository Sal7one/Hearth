package com.sal7one.hearth.quest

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
class ElevenVoicesTest {
    @Test fun explicitVoiceUsesOnlyItsOwnCredentialAndReleasesAudio() = runBlocking<Unit> {
        val requests = mutableListOf<Request>()
        val bytes = byteArrayOf(1, 2, 3)
        val factory = ElevenVoices({ requests += it; bytes }, { _, audio -> assertArrayEquals(byteArrayOf(1, 2, 3), audio) })
        val id = factory.choices.getValue("Talia")
        val connection = factory.connect(factory.defaultModel, id, "fixture-tts")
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
            assertThrows(IllegalArgumentException::class.java) { factory.connect(factory.defaultModel, id, key) }
        }
        assertThrows(IllegalArgumentException::class.java) { factory.connect(factory.defaultModel, "../other", "fixture") }
    }

    @Test fun rejectsInvalidOversizedAndErrorResponsesWithoutEchoingPrivateData() {
        fun reply(code: Int, type: String, bytes: ByteArray) = Response.Builder()
            .request(Request.Builder().url("https://example.invalid/").build())
            .protocol(Protocol.HTTP_1_1).code(code).message("private")
            .body(bytes.toResponseBody(type.toMediaType())).build()
        val mp3 = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 1, 2)
        assertArrayEquals(mp3, readVoice(reply(200, "audio/mpeg", mp3)))
        for (bad in listOf(reply(403, "audio/mpeg", mp3), reply(200, "text/html", mp3),
            reply(200, "audio/mpeg", "private".encodeToByteArray()), reply(200, "audio/mpeg", ByteArray(2097153)))) {
            val failure = assertThrows(ServiceFailure::class.java) { readVoice(bad) }
            assertFalse(failure.message.orEmpty().contains("private"))
        }
    }

    @Test fun switchingToLocalStopsAnActiveRequestAndDropsTheConnection() {
        var interrupted = false
        val voice = Pronunciation(RuntimeEnvironment.getApplication()) {}
        try {
            voice.useNetwork(VoiceConnection("model", "id") { _, _, _ ->
                try { awaitCancellation() } finally { interrupted = true }
            })
            voice.speak("Hola", "es")
            assertTrue(voice.playing.value)
            voice.useNetwork(null)
            assertTrue(interrupted)
            assertFalse(voice.playing.value)
            assertNull(voice.network)
        } finally {
            voice.close()
        }
    }
}
