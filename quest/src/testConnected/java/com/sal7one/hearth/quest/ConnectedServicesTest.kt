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

    @Test fun tutorPresetsBindTheirOwnKeysAndLimitShortReplies() = runBlocking {
        val requests = mutableListOf<Request>()
        val factory = ConnectedServices { request ->
            requests += request
            val answer = JSONObject().put("text", "Hola").put("english", "Hello")
            val message = JSONObject().put("content", answer.toString())
            JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message))).toString()
        }
        val direct = "https://api.openai.com/v1/chat/completions"
        val router = "https://openrouter.ai/api/v1/chat/completions"
        assertThrows(IllegalArgumentException::class.java) { factory.chat(direct, "gpt-6-luna", "sk-or-wrong") }
        assertThrows(IllegalArgumentException::class.java) { factory.chat(router, "openai/gpt-6-luna", "sk-proj-wrong") }
        val a = factory.chat(direct, "gpt-6-luna", "fixture-direct")
        val b = factory.chat(router, "openai/gpt-6-luna", "fixture-router")
        assertTrue(requests.isEmpty())
        for (session in listOf(a, b)) session.reply("es", listOf(TutorMessage(true, "hello")))
        assertEquals("Bearer fixture-direct", requests.first().header("Authorization"))
        assertEquals("Bearer fixture-router", requests.last().header("Authorization"))
        assertEquals("none", body(requests.first()).getString("reasoning_effort"))
        assertEquals(400, body(requests.first()).getInt("max_completion_tokens"))
        assertEquals("none", body(requests.last()).getJSONObject("reasoning").getString("effort"))
        assertEquals(400, body(requests.last()).getInt("max_tokens"))
    }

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

    @Test fun providerChoicesSharePhoneWireRulesAndKeepKeysSeparate() = runBlocking<Unit> {
        val sent = mutableListOf<Request>()
        val factory = ConnectedServices { request ->
            sent += request
            when (request.url.host) {
                "translation.googleapis.com" -> """{"data":{"translations":[{"translatedText":"A &amp; B"}]}}"""
                "api.cognitive.microsofttranslator.com" -> """[{"translations":[{"text":"杯子"}]}]"""
                "api-free.deepl.com" -> """{"translations":[{"text":"杯子"}]}"""
                else -> error("Unexpected host")
            }
        }
        val choices = factory.translations.associateBy { it.title }
        assertEquals("LibreTranslate", factory.translations.first().title)
        for (choice in choices.values) {
            assertThrows(IllegalArgumentException::class.java) { factory.labels(choice.endpoint, "", choice) }
        }
        val azure = choices.getValue("Azure")
        assertThrows(IllegalArgumentException::class.java) { factory.labels(azure.endpoint, "azure", azure, "x y") }
        fun service(title: String, region: String = "") = choices.getValue(title).let {
            factory.labels(it.endpoint, "fixture-$title", it, region)
        }
        val g = service("Google")
        val a = service("Azure", "eastus")
        val d = service("DeepL")
        assertTrue(sent.isEmpty())
        assertEquals("A & B", g.translate("A and B", "zh"))
        assertEquals("杯子", a.translate("cup", "zh"))
        assertEquals("杯子", d.translate("cup", "zh"))
        assertEquals("fixture-Google", sent[0].header("X-goog-api-key"))
        assertEquals("zh-CN", body(sent[0]).getString("target"))
        assertEquals("fixture-Azure", sent[1].header("Ocp-Apim-Subscription-Key"))
        assertEquals("eastus", sent[1].header("Ocp-Apim-Subscription-Region"))
        assertEquals("zh-Hans", sent[1].url.queryParameter("to"))
        assertEquals("DeepL-Auth-Key fixture-DeepL", sent[2].header("Authorization"))
        assertEquals("ZH-HANS", body(sent[2]).getString("target_lang"))
        sent.forEach { request ->
            assertEquals(1, request.headers.count { it.second.contains("fixture-") })
            assertFalse(request.url.toString().contains("fixture-"))
        }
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
