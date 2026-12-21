package com.sal7one.hearth.desktop.runtime

import com.sal7one.hearth.core.CredentialResolver
import com.sal7one.hearth.core.EngineSelection
import kotlinx.coroutines.runBlocking
import java.io.InputStream
import java.lang.reflect.Proxy
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Flow
import kotlin.test.*

class DesktopElevenLabsTest {
    private val speech = EngineSelection("elevenlabs-stt", credentialId = "stt-elevenlabs-stt")
    private val voice = EngineSelection("elevenlabs-tts", credentialId = "tts-elevenlabs-tts")

    private val routerSpeech = EngineSelection("openrouter-stt", credentialId = "stt-openrouter-stt")
    private val routerTranslation = EngineSelection("openrouter-translation", credentialId = "env:OPENROUTER_API_KEY")
    private val routerVoice = EngineSelection("openrouter-tts", credentialId = "tts-openrouter-tts")

    @Test fun importedRoutesCannotRedirectOrReuseAnotherProvidersKey() = runBlocking {
        val cloud = DesktopCloud(CredentialResolver { error("Credential read before validation") }, Path.of(".")) {
            error("Unexpected request")
        }
        for (invalid in listOf(
            speech.copy(endpoint = "https://example.invalid"),
            speech.copy(credentialId = "env:OPENAI_API_KEY"),
            speech.copy(credentialId = voice.credentialId),
            speech.copy(modelId = "scribe_v2_realtime"),
            speech.copy(engineId = "openai-stt"),
            routerSpeech.copy(endpoint = "https://example.invalid"),
            routerSpeech.copy(credentialId = speech.credentialId),
            routerSpeech.copy(credentialId = routerVoice.credentialId),
            routerSpeech.copy(modelId = "scribe_v3"),
            routerSpeech.copy(engineId = "openai-stt"),
            routerSpeech.copy(engineId = "openai-stt", endpoint = "https://example.invalid", credentialId = "env:OPENAI_API_KEY"),
            routerSpeech.copy(engineId = "openai-stt", credentialId = "env:OPENROUTER_API_KEY"),
        )) {
            assertFailsWith<IllegalArgumentException> { cloud.recognize(ByteArray(3200), invalid, "en") }
        }
        assertFailsWith<IllegalArgumentException> { cloud.synthesize("hello", routerVoice, "alloy") }
        assertFailsWith<IllegalArgumentException> { cloud.synthesize("hello", routerVoice.copy(modelId = "openai/tts-1"), "Kore") }
        assertFailsWith<IllegalArgumentException> { cloud.translate("hello", routerSpeech, "en", "es") }
        assertFailsWith<IllegalArgumentException> {
            cloud.translate("hello", routerTranslation.copy(credentialId = "env:ELEVENLABS_API_KEY"), "en", "es")
        }
        for (id in listOf("", "../redirect", "id?other=1")) {
            assertFailsWith<IllegalArgumentException> { cloud.synthesize("hello", voice, id) }
        }
    }

    @Test fun scribeAndSpeechUseProviderFieldsAndOnlyTheSelectedKey() = runBlocking {
        val root = Files.createTempDirectory("hearth-elevenlabs-test")
        try {
            val audio = WaveWriter(root.resolve("sample.wav"), 24000).use {
                it.append(FloatArray(4800) { .1f })
                Files.readAllBytes(it.publish())
            }
            val calls = mutableListOf<HttpRequest>()
            val cloud = DesktopCloud(CredentialResolver { "test-$it" }, root) { request ->
                calls.add(request)
                respond(if (request.uri().path.endsWith("speech-to-text")) """{"text":"hello"}""".toByteArray() else audio)
            }
            assertEquals("hello", cloud.recognize(ByteArray(32), speech, "en"))
            cloud.recognize(ByteArray(6400), speech.copy(modelId = "scribe_v2"), "auto")
            val spoken = cloud.synthesize("Hola", voice.copy(modelId = "eleven_v4"), "accountVoice", "es")
            assertContentEquals(audio, Files.readAllBytes(Path.of(spoken.path)))
            cloud.synthesize("Hola", voice.copy(modelId = "eleven_multilingual_v2"), "accountVoice", "es")
            assertEquals(4, calls.size)
            for ((index, call) in calls.withIndex()) {
                assertEquals("api.elevenlabs.io", call.uri().host)
                val ref = if (index < 2) speech.credentialId else voice.credentialId
                assertEquals("test-$ref", call.headers().firstValue("xi-api-key").get())
                assertTrue(call.headers().firstValue("Authorization").isEmpty)
            }
            assertEquals("/v1/speech-to-text", calls[0].uri().path)
            val first = body(calls[0])
            assertContains(first, "name=\"model_id\"\r\n\r\nscribe_v3")
            assertContains(first, "name=\"language_code\"\r\n\r\nen")
            assertContains(first, "RIFF")
            assertFalse(body(calls[1]).contains("language_code"))
            assertEquals("/v1/text-to-speech/accountVoice?output_format=wav_24000", calls[2].uri().rawSchemeSpecificPart.removePrefix("//api.elevenlabs.io"))
            assertContains(body(calls[2]), "\"model_id\":\"eleven_v4\"")
            assertContains(body(calls[2]), "\"language_code\":\"es\"")
            assertFalse(body(calls[3]).contains("language_code"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test fun missingOrWrongRouterKeyStopsBeforeNetworkAndNeverFallsBack() = runBlocking {
        for (key in listOf(null, "sk-test-wrong-provider", "sk_test-wrong-provider")) {
            val reads = mutableListOf<String>()
            val cloud = DesktopCloud(CredentialResolver { reads += it; key }, Path.of(".")) {
                error("Invalid credentials reached the network")
            }
            val failure = assertFailsWith<IllegalArgumentException> {
                cloud.translate("hello", routerTranslation, "en", "es")
            }
            assertContains(failure.message.orEmpty(), "OpenRouter")
            assertEquals(listOf(routerTranslation.credentialId), reads)
        }
    }

    @Test fun openRouterUsesDedicatedMultipartChatAndWavRequests() = runBlocking {
        val root = Files.createTempDirectory("hearth-router-test")
        try {
            val audio = WaveWriter(root.resolve("sample.wav"), 24000).use {
                it.append(FloatArray(4800) { .1f })
                Files.readAllBytes(it.publish())
            }
            val calls = mutableListOf<HttpRequest>()
            val cloud = DesktopCloud(CredentialResolver { "test-$it" }, root) { request ->
                calls.add(request)
                assertEquals("https", request.uri().scheme)
                assertEquals("openrouter.ai", request.uri().host)
                assertTrue(request.headers().firstValue("xi-api-key").isEmpty)
                respond(when (request.uri().path) {
                    "/api/v1/audio/transcriptions" -> """{"text":"hello"}""".toByteArray()
                    "/api/v1/chat/completions" -> """{"choices":[{"message":{"content":"hola"},"finish_reason":"stop"}]}""".toByteArray()
                    "/api/v1/audio/speech" -> audio
                    else -> error("Unexpected route")
                })
            }
            assertEquals("hello", cloud.recognize(ByteArray(3200), routerSpeech, "en"))
            assertEquals("hola", cloud.translate("hello", routerTranslation, "en", "es"))
            val spoken = cloud.synthesize("hola", routerVoice, "", "es")
            assertContentEquals(audio, Files.readAllBytes(Path.of(spoken.path)))
            assertEquals(3, calls.size)
            listOf(routerSpeech, routerTranslation, routerVoice).forEachIndexed { index, selection ->
                assertEquals("Bearer test-${selection.credentialId}", calls[index].headers().firstValue("Authorization").get())
            }
            assertContains(body(calls[0]), "name=\"model\"\r\n\r\nopenai/whisper-large-v3-turbo")
            assertContains(body(calls[0]), "name=\"language\"\r\n\r\nen")
            assertContains(body(calls[0]), "RIFF")
            assertContains(body(calls[1]), "\"model\":\"openai/gpt-6-luna\"")
            assertContains(body(calls[1]), "\"content\":\"hello\"")
            assertContains(body(calls[2]), "\"model\":\"google/gemini-3.8-flash-lite-tts\"")
            assertContains(body(calls[2]), "\"response_format\":\"wav\"")
            assertContains(body(calls[2]), "\"voice\":\"Kore\"")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test fun routerRejectsProviderErrorsInSuccessfulHttpResponses() = runBlocking {
        for (json in listOf(
            """{"error":{"message":"private"},"choices":[{"message":{"content":"ignore"}}]}""",
            """{"choices":[{"message":{"content":"partial"},"finish_reason":"error"}]}""",
            """{"choices":[{"message":{"content":null}}]}""",
        )) {
            val cloud = DesktopCloud(CredentialResolver { "test" }, Path.of(".")) { respond(json.toByteArray()) }
            val failure = assertFailsWith<IllegalStateException> { cloud.translate("hello", routerTranslation, "en", "es") }
            assertFalse(failure.message.orEmpty().contains("private"))
        }
    }

    private fun body(request: HttpRequest): String {
        val sink = HttpResponse.BodySubscribers.ofByteArray()
        request.bodyPublisher().get().subscribe(object : Flow.Subscriber<ByteBuffer> {
            override fun onSubscribe(subscription: Flow.Subscription) = sink.onSubscribe(subscription)
            override fun onNext(item: ByteBuffer) = sink.onNext(listOf(item))
            override fun onError(error: Throwable) = sink.onError(error)
            override fun onComplete() = sink.onComplete()
        })
        return sink.body.toCompletableFuture().join().decodeToString()
    }

    @Suppress("UNCHECKED_CAST")
    private fun respond(bytes: ByteArray): CompletableFuture<HttpResponse<InputStream>> {
        val input = bytes.inputStream()
        val type = HttpResponse::class.java
        val response = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            when (method.name) {
                "body" -> input
                "statusCode" -> 200
                else -> error("Unexpected method ${method.name}")
            }
        }
        return CompletableFuture.completedFuture(response as HttpResponse<InputStream>)
    }
}
