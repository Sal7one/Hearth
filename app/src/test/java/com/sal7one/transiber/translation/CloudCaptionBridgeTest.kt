package com.sal7one.transiber.translation

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CaptionTranslationBridge
import com.sal7one.transiber.byok.ByokPolicy
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Real caption queue + cloud adapter, with an in-process HTTP response and no provider charges. */
class CloudCaptionBridgeTest {
    @Test fun targetLookupKeepsOnlyAdvertisedDirectedPairs() {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val provider = TextTranslationProvider.LIBRETRANSLATE
        CloudTextTranslator(
            CloudTranslationConnection(provider, provider.defaultEndpoint, ""),
            CloudTranslationLanguages(mapOf("ru" to "ru", "en" to "en"), mapOf("ar" to "ar", "en" to "en"),
                mapOf("ru" to setOf("en"), "en" to setOf("ar"))),
        ).use { translator ->
            val destination = TranslationDirection("en", "ar")
            assertEquals(setOf(destination), translator.captionDirections("ar"))
            assertFalse(TranslationDirection("ru", "ar") in translator.directions)
            assertEquals(setOf(destination, TranslationDirection("ru", "en")), translator.directions)
        }
    }

    @Test fun russianCaptionUsesCloudTranslatorAndAttachesToItsOriginalId() = runBlocking {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("DeepL-Auth-Key test-key",chain.request().header("Authorization"))
            val buffer=okio.Buffer();chain.request().body!!.writeTo(buffer)
            val body=org.json.JSONObject(buffer.readUtf8())
            assertEquals("RU",body.getString("source_lang"));assertEquals("AR",body.getString("target_lang"))
            assertEquals("Где станция?",body.getJSONArray("text").getString(0))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"translations":[{"text":"أين المحطة؟"}]}""".toResponseBody()).build()
        }.build()
        val output=CompletableDeferred<Pair<Long,String>>()
        val bridge=CaptionTranslationBridge(this,"ar",open={CloudTextTranslator(
            CloudTranslationConnection(TextTranslationProvider.DEEPL,TextTranslationProvider.DEEPL.defaultEndpoint,"test-key"),
            CloudTranslationLanguages(mapOf("ru" to "RU"),mapOf("ar" to "AR")),TranslationHttpTransport(true,client))},
            result={id,text,_->output.complete(id to text)},notice={if(it!=null)output.completeExceptionally(AssertionError(it))})
        try { assertTrue(bridge.offer(91,"Где станция?","ru"));assertEquals(91L to "أين المحطة؟",withTimeout(5000){output.await()}) }
        finally {bridge.close();bridge.awaitClosed()}
    }

    /** The bridge is the layer every caption passes through, so dedupe lives there. */
    @Test fun consecutiveIdenticalFailuresPublishOneNotice() = runBlocking {
        assumeTrue(ByokPolicy.FEATURE_BYOK)
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(429).message("Too Many Requests")
                .body("<html><body>quota exhausted</body></html>".toResponseBody()).build()
        }.build()
        val notices=mutableListOf<String?>()
        val translator=CloudTextTranslator(
            CloudTranslationConnection(TextTranslationProvider.DEEPL,TextTranslationProvider.DEEPL.defaultEndpoint,"test-key"),
            CloudTranslationLanguages(mapOf("ru" to "RU"),mapOf("ar" to "AR")),TranslationHttpTransport(true,client),
            TranslationRateLimitCooldown())
        val bridge=CaptionTranslationBridge(this,"ar",open={translator},
            result={_,_,_->fail("no translation expected")},
            notice={message->synchronized(notices){notices+=message}})
        try {
            assertTrue(bridge.offer(1,"Где станция?","ru"))
            assertTrue(bridge.offer(2,"Где выход?","ru"))
            withTimeout(5_000){while(bridge.hasPendingWork)delay(10)}
            val published=synchronized(notices){notices.filterNotNull()}
            assertEquals("a repeated identical failure must notify once: $published",1,published.size)
            assertTrue("keeps the short status message: $published",published.single().contains("429"))
            assertFalse("never echoes the provider body",published.single().contains("<"))
        } finally {bridge.close();bridge.awaitClosed()}
    }
}
