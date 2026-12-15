package com.sal7one.transiber.caption

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CancellableTextTranslator
import com.sal7one.common_jni.translation.CaptionTranslationBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class CaptionSentenceContextTest {
    private val local = CaptionOverlayConfig(
        engine = CaptionEngineChoice.COHERE_V2, mode = CaptionMode.TRANSLATE,
        localTranslationEnabled = true, localTranslationModelId = "ct2-quickmt-en-ar",
        textTranslationProviderId = "local", target = TranslationTarget.ARABIC, streamLanguage = "en",
    )

    @Test fun existingInstallsStartEnabledAndRememberOptOutAcrossModes() {
        val prefs = mutablePreferencesOf()
        assertTrue(local.useSentenceContext)
        assertTrue(CaptionConfigStore.readFrom(prefs).useSentenceContext)
        CaptionConfigStore.writeInto(prefs, local.copy(useSentenceContext = false))
        val saved = CaptionConfigStore.readFrom(prefs)
        assertFalse(saved.withCaptionMode(CaptionMode.CAPTIONS).withCaptionMode(CaptionMode.TRANSLATE).useSentenceContext)
        assertTrue(saved.canUseSentenceContext("en"))
        assertFalse(saved.canUseSentenceContext("ar"))
        assertFalse(saved.canUseSentenceContext("fr"))
        assertFalse(saved.copy(textTranslationProviderId = "deepl").canUseSentenceContext("en"))
        assertFalse(saved.copy(engine = CaptionEngineChoice.CLOUD).canUseSentenceContext("en"))
        assertFalse(saved.withCaptionMode(CaptionMode.CAPTIONS).canUseSentenceContext("en"))
    }

    @Test fun agreesOnLanguageAndRequiresAnUnfinishedPhrase() {
        assertEquals("en", sentenceLanguage("en-US", "en", "ar"))
        assertNull(sentenceLanguage("en", "ar", "ar"))
        assertNull(sentenceLanguage("en", "mul", "ar"))
        assertNull(sentenceLanguage(null, null, "en"))
        assertNull(sentenceLanguage("ar", "ar", "ar"))
        for (line in listOf("Can you give me", "I didn't say she", "Waiting for the", "We decided to")) {
            assertTrue(line, CaptionFragment.unfinished(line, "en"))
        }
        assertTrue(CaptionFragment.unfinished("أريد أن أذهب إلى", "ar"))
        assertTrue(CaptionFragment.unfinished("وصلنا،", "ar"))
        assertFalse(CaptionFragment.unfinished("هل وصلنا؟", "ar"))
        assertFalse(CaptionFragment.unfinished("All done.", "en"))
        assertFalse(CaptionFragment.unfinished("Thanks for the help", "en"))
        assertFalse(CaptionFragment.unfinished("I saw أحمد in", "en"))
    }

    @Test fun rejectsSpeakerSwitchesBreaksReplaysAndOversizedInput() {
        val fragment = CaptionFragment(12, "Can you give me", "en", 2, 64_000, 1000)
        val text = "a hand with these boxes?"
        assertTrue(fragment.joins(text, "en", 2, 128_000, 5000))
        assertFalse(fragment.joins(text, "en", 3, 128_000, 5000))
        assertFalse(fragment.joins(text, "en", null, 128_000, 5000))
        assertFalse(fragment.joins(text, "ar", 2, 128_000, 5000))
        assertFalse(fragment.joins(text, "en", 2, 64_000, 5000))
        assertFalse(fragment.joins(text, "en", 2, 150_000, 1300))
        assertFalse(fragment.joins(text, "en", 2, 65_000, 6600))
        assertFalse(fragment.joins("Yes, fine.", "en", 2, 65_000, 1300))
        assertFalse(fragment.joins("I saw أحمد", "en", 2, 65_000, 1300))
        assertFalse(fragment.joins("a".repeat(320), "en", 2, 65_000, 1300))
        assertTrue(CaptionFragment(13, "وصلنا إلى", "ar", null, 1, 0)
            .joins("المطار.", "ar", null, 16_001, 1000))
    }

    private class Translator : CancellableTextTranslator {
        override val id = "context-fixture"
        override val directions = setOf(TranslationDirection("en", "ar"))
        val calls = Channel<String>(Channel.UNLIMITED)
        override suspend fun translate(text: String, direction: TranslationDirection): String {
            calls.send(text)
            return "MT $text"
        }
        override fun cancel() = Unit
        override fun close() = Unit
    }

    @Test fun visiblePreviewIsReplacedOnceAndTheNextStandaloneLineSettlesOnce() = runBlocking {
        val fake = Translator()
        val finals = Channel<Pair<Long, String>>(Channel.UNLIMITED)
        val previews = Channel<String>(Channel.UNLIMITED)
        val commits = mutableListOf<String>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake },
            { id, text, _ -> finals.trySend(id to text) }, {})
        val context = CaptionSentenceContext(this, bridge, { _, text, _, preview ->
            assertTrue(preview)
            previews.trySend(text)
        }, now = { 10L }) { _, text, _ -> commits.add(text) }
        try {
            context.preview(7, "Can you give me", "en", 1, 16_000, false)
            assertEquals("MT Can you give me", withTimeout(3000) { previews.receive() })
            assertTrue(commits.isEmpty())
            assertEquals(7L, context.continueWith("a hand?", "en", 1, 40_000)?.id)
            assertEquals(7L to "MT Can you give me a hand?", withTimeout(3000) { finals.receive() })
            context.preview(8, "I'll go to", "en", 2, 50_000, false)
            withTimeout(3000) { previews.receive() }
            assertNull(context.continueWith("another speaker", "en", 3, 60_000))
            context.finish()
            assertEquals(listOf("MT I'll go to"), commits)
        } finally {
            context.finish()
            bridge.close()
            bridge.awaitClosed()
        }
    }

    @Test fun obsoleteQueuedPreviewDoesNotDecodeOrBlockStop() = runBlocking {
        val fake = Translator()
        val load = CompletableDeferred<Unit>()
        val final = CompletableDeferred<String>()
        val bridge = CaptionTranslationBridge(this, "ar", { load.await(); fake },
            { _, text, _ -> final.complete(text) }, {})
        val context = CaptionSentenceContext(this, bridge, { _, _, _, _ -> fail("Stale preview") }) { _, _, _ ->
            fail("Stale speech or history")
        }
        try {
            context.preview(3, "The meeting has been", "en", null, 16_000, false)
            assertNotNull(context.continueWith("called off.", "en", null, 32_000))
            load.complete(Unit)
            withTimeout(3000) {
                assertEquals("MT The meeting has been called off.", final.await())
                while (bridge.hasPendingWork) yield()
            }
            assertEquals("The meeting has been called off.", fake.calls.receive())
            assertTrue(fake.calls.tryReceive().isFailure)
        } finally {
            load.complete(Unit)
            context.finish()
            bridge.close()
            bridge.awaitClosed()
        }
    }
}
