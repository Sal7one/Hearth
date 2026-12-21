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
    private val speech = EngineSelection(DesktopElevenLabs.STT, credentialId = "stt-elevenlabs-stt")
    private val voice = EngineSelection(DesktopElevenLabs.TTS, credentialId = "tts-elevenlabs-tts")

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
        )) {
            assertFailsWith<IllegalArgumentException> { cloud.recognize(ByteArray(3200), invalid, "en") }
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
