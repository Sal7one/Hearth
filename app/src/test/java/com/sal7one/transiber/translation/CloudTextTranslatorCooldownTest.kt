package com.sal7one.transiber.translation

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.transiber.byok.ByokPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CloudTextTranslatorCooldownTest {
    private val direction = TranslationDirection("fr", "en")

    @Test fun backoffDoublesToFiveMinutesAndResetsAfterSuccess() = runBlocking {
        var now = 0L
        val cooldown = TranslationRateLimitCooldown { now }
        val scope = TranslationRateLimitCooldown.Scope(
            TextTranslationProvider.LIBRETRANSLATE, "https://a.example/".toHttpUrl(), null,
        )
        for (delay in listOf(60_000L, 120_000L, 240_000L, 300_000L, 300_000L)) {
            assertRateLimited { cooldown.execute(scope) { throw TranslationHttpTransport.HttpFailure(429) } }
            now += delay - 1
            assertRateLimited { cooldown.execute(scope) { error("request began before the deadline") } }
            assertEquals(listOf("Hello"), cooldown.execute(scope.copy(provider = TextTranslationProvider.DEEPL)) { listOf("Hello") })
            now++
        }
        assertEquals(listOf("Hello"), cooldown.execute(scope) { listOf("Hello") })
        assertRateLimited { cooldown.execute(scope) { throw TranslationHttpTransport.HttpFailure(429) } }
        now += 60_000
        assertEquals(listOf("Hello"), cooldown.execute(scope) { listOf("Hello") })
    }

    @Test fun cooldownStopsNetworkThenResumesAndDoublesTheNextBlock() = runBlocking {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val harness = Harness()
        harness.open().use { translator ->
            assertRateLimited { translator.translate("Bonjour", direction) }
            assertRateLimited { translator.translate("Salut", direction) }
            assertEquals(1, harness.requests.get())

            harness.now += 60_000
            assertRateLimited { translator.translate("Bonjour", direction) }
            assertEquals(2, harness.requests.get())
            harness.now += 119_999
            assertRateLimited { translator.translate("Salut", direction) }
            assertEquals(2, harness.requests.get())

            harness.now++
            harness.status = 200
            assertEquals("Hello", translator.translate("Bonjour", direction))
            assertEquals(3, harness.requests.get())
        }
    }

    @Test fun independentLibreTranslateEndpointsAndConnectionGenerationsHaveSeparateCooldowns() = runBlocking {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val harness = Harness { request, _ -> if (request.url.host == "a.example") 429 else 200 }
        harness.open("https://a.example/api", "first").use { serverA ->
            assertRateLimited { serverA.translate("Bonjour", direction) }
        }
        harness.open("https://b.example/api", "first").use { serverB ->
            assertEquals("Hello", serverB.translate("Bonjour", direction))
        }
        harness.open("https://A.example:443/api/", "first").use { sameServerA ->
            assertRateLimited { sameServerA.translate("Bonjour", direction) }
        }
        assertEquals(2, harness.requests.get())

        harness.open("https://a.example/other-api", "first").use { otherApi ->
            assertRateLimited { otherApi.translate("Bonjour", direction) }
        }
        assertEquals("a different API root on the same host tried the network", 3, harness.requests.get())

        harness.open("https://a.example/api", "second").use { newConnection ->
            assertRateLimited { newConnection.translate("Bonjour", direction) }
        }
        assertEquals("the new connection tried the network", 4, harness.requests.get())
    }

    @Test fun lateSuccessFromExpiredEpisodeCannotClearNewBlock() = runBlocking {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val oldRequestStarted = CompletableDeferred<Unit>()
        val releaseOldRequest = CountDownLatch(1)
        val harness = Harness { _, ordinal ->
            if (ordinal == 2) {
                oldRequestStarted.complete(Unit)
                check(releaseOldRequest.await(10, TimeUnit.SECONDS))
                200
            } else 429
        }
        harness.open().use { first ->
            harness.open().use { second ->
                assertRateLimited { first.translate("Bonjour", direction) }
                harness.now += 60_000
                val old = async { first.translate("Bonjour", direction) }
                try {
                    withTimeout(5_000) { oldRequestStarted.await() }
                    assertRateLimited { second.translate("Salut", direction) }
                } finally {
                    releaseOldRequest.countDown()
                }
                assertEquals("Hello", old.await())
                assertRateLimited { first.translate("Bonjour", direction) }
                assertEquals(3, harness.requests.get())
            }
        }
    }

    @Test fun normalRedirectWithRetryAfterDoesNotOpenCooldown() = runBlocking {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val harness = Harness()
        harness.status = 302
        harness.open().use { translator ->
            assertEquals("HTTP 302 redirect refused", httpFailure { translator.translate("Bonjour", direction) }.message)
            harness.status = 200
            assertEquals("Hello", translator.translate("Bonjour", direction))
            assertEquals(2, harness.requests.get())
        }
    }

    @Test fun overlappingRateLimitsCountAsOneEpisode() = runBlocking {
        var now = 0L
        val cooldown = TranslationRateLimitCooldown { now }
        val scope = TranslationRateLimitCooldown.Scope(
            TextTranslationProvider.LIBRETRANSLATE, "https://a.example/".toHttpUrl(), null,
        )
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = async {
            assertRateLimited {
                cooldown.execute(scope) {
                    entered.complete(Unit)
                    release.await()
                    throw TranslationHttpTransport.HttpFailure(429)
                }
            }
        }
        withTimeout(5_000) { entered.await() }
        try {
            assertRateLimited { cooldown.execute(scope) { throw TranslationHttpTransport.HttpFailure(429) } }
            now += 1_000
        } finally {
            release.complete(Unit)
        }
        old.await()
        now += 59_000
        assertEquals(listOf("Hello"), cooldown.execute(scope) { listOf("Hello") })
    }

    private suspend fun assertRateLimited(block: suspend () -> Unit) {
        val failure = httpFailure(block)
        assertEquals(429, failure.status)
        assertEquals("HTTP 429 rate limit or quota exceeded", failure.message)
    }

    private suspend fun httpFailure(block: suspend () -> Unit): TranslationHttpTransport.HttpFailure {
        try {
            block()
        } catch (e: TranslationHttpTransport.HttpFailure) {
            return e
        }
        error("expected an HTTP failure")
    }

    private class Harness(responseCode: ((Request, Int) -> Int)? = null) {
        var now = 1_000_000L
        @Volatile var status = 429
        val requests = AtomicInteger()
        private val cooldown = TranslationRateLimitCooldown { now }
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .addInterceptor { chain ->
                val request = chain.request()
                val ordinal = requests.incrementAndGet()
                val code = responseCode?.invoke(request, ordinal) ?: status
                val body = if (code == 200) """{"translatedText":"Hello"}""" else "<html>request rejected</html>"
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Test response")
                    .apply {
                        if (code == 302) {
                            header("Location", "/login")
                            header("Retry-After", "120")
                        }
                    }
                    .body(body.toResponseBody()).build()
            }.build()

        fun open(endpoint: String = "https://a.example", generation: String? = null) = CloudTextTranslator(
            CloudTranslationConnection(TextTranslationProvider.LIBRETRANSLATE, endpoint, ""),
            CloudTranslationLanguages(mapOf("fr" to "fr"), mapOf("en" to "en")),
            TranslationHttpTransport(true, client),
            cooldown,
            connectionGeneration = generation,
        )
    }
}
