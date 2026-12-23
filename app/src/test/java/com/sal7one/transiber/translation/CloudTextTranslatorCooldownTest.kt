package com.sal7one.transiber.translation

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.transiber.byok.ByokPolicy
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CloudTextTranslatorCooldownTest {
    private val direction = TranslationDirection("fr", "en")

    @Test fun backoffDoublesToFiveMinutesAndIsScopedPerProvider() {
        var now = 0L
        val cooldown = TranslationRateLimitCooldown { now }
        assertEquals(60_000L, cooldown.rateLimited(TextTranslationProvider.GOOGLE, 302))
        assertEquals(120_000L, cooldown.rateLimited(TextTranslationProvider.GOOGLE, 429))
        assertEquals(240_000L, cooldown.rateLimited(TextTranslationProvider.GOOGLE, 302))
        assertEquals(300_000L, cooldown.rateLimited(TextTranslationProvider.GOOGLE, 302))
        assertEquals(300_000L, cooldown.rateLimited(TextTranslationProvider.GOOGLE, 302))
        now += 30_000
        assertEquals(270_000L, cooldown.remainingMs(TextTranslationProvider.GOOGLE))
        assertEquals(0L, cooldown.remainingMs(TextTranslationProvider.DEEPL))
        cooldown.success(TextTranslationProvider.GOOGLE)
        assertEquals(0L, cooldown.remainingMs(TextTranslationProvider.GOOGLE))
    }

    @Test fun cooldownStopsNetworkThenResumesAndDoublesTheNextBlock() = runBlocking {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val harness = Harness()
        try {
            val first = harness.failure()
            assertTrue("names the status: $first", first.contains("302"))
            assertFalse("no HTML: $first", first.contains("<"))
            assertEquals(1, harness.requests.get())

            val second = harness.failure()
            assertEquals("the same fixed sentence is repeated", first, second)
            assertEquals("no network during the cooldown", 1, harness.requests.get())
            assertEquals(60_000L, harness.cooldown.remainingMs(TextTranslationProvider.DEEPL))

            harness.now += 60_000
            assertEquals(0L, harness.cooldown.remainingMs(TextTranslationProvider.DEEPL))
            harness.failure()
            assertEquals("the next episode probes the provider again", 2, harness.requests.get())
            assertEquals("consecutive episodes back off to 2 minutes",
                120_000L, harness.cooldown.remainingMs(TextTranslationProvider.DEEPL))
        } finally { harness.translator.close() }
    }

    @Test fun anySuccessfulTranslationClearsTheCooldown() = runBlocking {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val harness = Harness()
        try {
            harness.failure()
            assertEquals(1, harness.requests.get())
            harness.now += 60_000
            harness.status = 200
            assertEquals("Hello", harness.translator.translate("Bonjour", direction))
            assertEquals(0L, harness.cooldown.remainingMs(TextTranslationProvider.DEEPL))

            val before = harness.requests.get()
            assertEquals("Hello", harness.translator.translate("Salut", direction))
            assertEquals("a cleared cooldown never blocks the next request", before + 1, harness.requests.get())
        } finally { harness.translator.close() }
    }

    private inner class Harness {
        var now = 1_000_000L
        @Volatile var status = 302
        val requests = AtomicInteger()
        val cooldown = TranslationRateLimitCooldown { now }
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .addInterceptor { chain ->
                requests.incrementAndGet()
                val body = if (status == 200)
                    """{"translations":[{"text":"Hello"}]}"""
                else "<html><head><title>$status</title></head><body>quota</body></html>"
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(status).message("x").body(body.toResponseBody()).build()
            }.build()
        val translator = CloudTextTranslator(
            CloudTranslationConnection(TextTranslationProvider.DEEPL,
                TextTranslationProvider.DEEPL.defaultEndpoint, "test-key"),
            CloudTranslationLanguages(mapOf("fr" to "FR"), mapOf("en" to "EN")),
            TranslationHttpTransport(true, client),
            cooldown,
        )

        suspend fun failure(): String =
            runCatching { translator.translate("Bonjour", direction) }.exceptionOrNull()?.message.orEmpty()
    }
}
