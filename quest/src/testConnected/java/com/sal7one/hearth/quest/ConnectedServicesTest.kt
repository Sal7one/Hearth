package com.sal7one.hearth.quest

import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectedServicesTest {
    private fun body(request: Request) =
        JSONObject(Buffer().apply { request.body!!.writeTo(this) }.readUtf8())

    @Test fun explicitTextOnlyAndSeparateCredentials() = runBlocking {
        val requests = mutableListOf<Request>()
        val factory = ConnectedServices { request ->
            requests += request
            if (request.url.host == "words.invalid") JSONObject().put("translatedText", "taza").toString()
            else {
                val reply = JSONObject().put("text", "¿Y tú?").put("english", "And you?")
                val message = JSONObject().put("content", reply.toString())
                JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message))).toString()
            }
        }
        val chat = factory.chat("https://tutor.invalid/v1/chat/completions", "practice", "test-tutor")
        val labels = factory.labels("https://words.invalid/api", "test-words")
        assertTrue(requests.isEmpty())
        assertEquals("taza", labels.translate("cup", "es"))
        assertEquals("https://words.invalid/api/translate", requests.first().url.toString())
        assertNull(requests.first().header("Authorization"))
        assertEquals("test-words", body(requests.first()).getString("api_key"))
        val history = List(15) { TutorMessage(it % 2 == 0, "message $it") }
        assertEquals("¿Y tú?", chat.reply("es", history).text)
        assertEquals(2, requests.size)
        assertEquals("Bearer test-tutor", requests.last().header("Authorization"))
        val messages = body(requests.last()).getJSONArray("messages")
        assertEquals(12, messages.length())
        assertEquals("message 4", messages.getJSONObject(1).getString("content"))
        assertEquals("message 14", messages.getJSONObject(11).getString("content"))
        assertFalse(messages.toString().contains("test-words"))
    }

    @Test fun rejectUnsafeConfigurationAndBadReplies() {
        val factory = ConnectedServices { "invalid reply with private details" }
        for (endpoint in listOf("http://tutor.invalid", "https://user:pw@tutor.invalid", "https://tutor.invalid/?key=x")) {
            assertThrows(Exception::class.java) { factory.chat("$endpoint/chat/completions", "model", "") }
            assertThrows(Exception::class.java) { factory.labels(endpoint, "") }
        }
        val chat = factory.chat("https://host.invalid/chat/completions", "model", "")
        val problem = assertThrows(ServiceFailure::class.java) {
            runBlocking { chat.reply("zh", listOf(TutorMessage(true, "你好"))) }
        }
        assertFalse(problem.message.orEmpty().contains("private details"))
    }
}
