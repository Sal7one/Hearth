package com.sal7one.hearth.quest

import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class CloudTranscriptionTest {
    private val clip = "RIFF".toByteArray() + byteArrayOf(0, 1, -1, -128, 64)
    private fun payload(request: Request) = Buffer().apply { request.body!!.writeTo(this) }.readByteArray()

    @Test fun openAiUsesMultipartAndTheRightLanguageFieldPerModel() = runBlocking {
        for ((model, language) in listOf("gpt-transcribe" to "languages[]", "whisper-1" to "language")) {
            val speech = CloudTranscription(SpeechProvider.OpenAI, model, "test-direct") { request ->
                assertEquals("POST", request.method)
                assertEquals("https://api.openai.com/v1/audio/transcriptions", request.url.toString())
                assertEquals("Bearer test-direct", request.header("Authorization"))
                assertTrue(request.body!!.isOneShot())
                assertEquals("multipart", request.body!!.contentType()!!.type)
                val body = payload(request).toString(Charsets.ISO_8859_1)
                assertTrue(body.contains("name=\"file\"; filename=\"utterance.wav\""))
                assertTrue(body.contains("Content-Type: audio/wav"))
                assertTrue(body.contains(clip.toString(Charsets.ISO_8859_1)))
                assertTrue(body.contains("name=\"model\""))
                assertTrue(body.contains("\r\n\r\n$model\r\n"))
                assertEquals(model == "gpt-transcribe", body.contains("name=\"languages[]\""))
                assertEquals(model == "whisper-1", body.contains("name=\"language\""))
                assertTrue(body.substringAfter("name=\"$language\"").substringBefore("\r\n--").endsWith("\r\n\r\nen"))
                assertFalse(body.contains("test-direct"))
                """{"text":" Where are the keys? ","languages":[{"code":"en"}]}"""
            }
            assertEquals("Where are the keys?", speech.transcribe(clip))
        }
    }

    @Test fun routerSendsRawBase64ToItsOwnTranscriptionEndpoint() = runBlocking {
        val models = listOf(SpeechProvider.OpenRouter.defaultModel, "openai/whisper-1", "other-vendor/asr-2")
        for (model in models) {
            val speech = CloudTranscription(SpeechProvider.OpenRouter, model, "test-router") { request ->
                assertEquals("POST", request.method)
                assertEquals("https://openrouter.ai/api/v1/audio/transcriptions", request.url.toString())
                assertEquals("Bearer test-router", request.header("Authorization"))
                assertTrue(request.body!!.isOneShot())
                assertEquals("json", request.body!!.contentType()!!.subtype)
                val json = Json.parseToJsonElement(payload(request).decodeToString()).jsonObject
                assertEquals(setOf("model", "language", "input_audio"), json.keys)
                assertEquals(model, json.getValue("model").jsonPrimitive.content)
                assertEquals("en", json.getValue("language").jsonPrimitive.content)
                val audio = json.getValue("input_audio").jsonObject
                assertEquals("wav", audio.getValue("format").jsonPrimitive.content)
                assertArrayEquals(clip, Base64.getDecoder().decode(audio.getValue("data").jsonPrimitive.content))
                assertFalse(json.toString().contains("test-router"))
                """{"text":"Hello","usage":{"seconds":1}}"""
            }
            assertEquals("Hello", speech.transcribe(clip))
        }
    }

    @Test fun rejectsMismatchedProviderCredentialsAndModelsBeforeDispatch() {
        for ((provider, model, key) in listOf(
            Triple(SpeechProvider.ElevenLabs, "scribe_v3_live", "test"),
            Triple(SpeechProvider.OpenAI, "gpt-transcribe", "sk_example"),
            Triple(SpeechProvider.OpenRouter, "openai/whisper-1", "sk_example"),
            Triple(SpeechProvider.OpenAI, "openai/whisper-1", "test"),
            Triple(SpeechProvider.OpenAI, "gpt-transcribe", "sk-or-example"),
            Triple(SpeechProvider.OpenRouter, "openai/whisper-1", "sk-proj-example"),
            Triple(SpeechProvider.OpenRouter, "https://example.invalid/asr", "test"),
            Triple(SpeechProvider.OpenRouter, "openai/whisper-1", "x\nprivate"),
            Triple(SpeechProvider.OpenAI, "gpt-transcribe", ""),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                CloudTranscription(provider, model, key) { error("Unexpected request") }
            }
        }
        val speech = CloudTranscription(SpeechProvider.OpenRouter, "openai/whisper-1", "test") { error("Unexpected request") }
        for (invalid in listOf(ByteArray(0), ByteArray(2 * 1024 * 1024 + 1))) {
            assertThrows(ServiceFailure::class.java) { runBlocking { speech.transcribe(invalid) } }
        }
    }

    @Test fun scribeRequiresExplicitStreamingModelAndItsOwnKey() {
        val services = ConnectedServices { error("Never post WAV to Scribe") }
        val provider = SpeechProvider.ElevenLabs
        for (model in listOf("scribe_v3_live", "scribe_v2_realtime")) {
            assertEquals(model, services.speech(provider, model, "sk_fixture").model)
        }
        for (key in listOf("sk-or-example", "sk-proj-example", "", "bad\nkey")) {
            assertThrows(IllegalArgumentException::class.java) { services.speech(provider, provider.defaultModel, key) }
        }
        assertThrows(IllegalArgumentException::class.java) { services.speech(provider, "scribe_v3", "fixture") }
    }

    @Test fun errorsAndInvalidRepliesCannotBecomeCaptionsOrDiscloseRawBodies() {
        val replies = listOf(
            """{"error":{"message":"private","code":429},"text":"private"}""",
            "private", "[]", "{}", """{"text":null}""", """{"text":4}""", """{"text":{"raw":"private"}}""",
        )
        for (reply in replies) {
            val speech = CloudTranscription(SpeechProvider.OpenAI, "gpt-transcribe", "test") { reply }
            val problem = assertThrows(ServiceFailure::class.java) { runBlocking { speech.transcribe(clip) } }
            assertFalse(problem.message.orEmpty().contains("private"))
            if ("429" in reply) assertTrue(problem.message.orEmpty().contains("429"))
        }
        for (failure in listOf(ServiceFailure("Service returned HTTP 401."), CancellationException())) {
            val speech = CloudTranscription(SpeechProvider.OpenRouter, "openai/whisper-1", "test") { throw failure }
            val result = runCatching { runBlocking { speech.transcribe(clip) } }
            assertSame(failure, result.exceptionOrNull())
        }
    }
}
