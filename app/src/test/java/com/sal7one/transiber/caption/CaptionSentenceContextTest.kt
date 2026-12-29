package com.sal7one.transiber.caption

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CancellableTextTranslator
import com.sal7one.common_jni.translation.CaptionTranslationBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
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
        assertFalse(fragment.joins("Can you give me a hand?", "en", 2, 65_000, 1300))
        assertFalse(CaptionFragment(13, "We are done!", "en", 2, 1, 0)
            .joins("One more.", "en", 2, 65_000, 1300))
        assertFalse(fragment.joins("I saw أحمد", "en", 2, 65_000, 1300))
        assertFalse(fragment.joins("a".repeat(320), "en", 2, 65_000, 1300))
        assertTrue(CaptionFragment(13, "وصلنا إلى", "ar", null, 1, 0)
            .joins("المطار.", "ar", null, 16_001, 1000))
    }

    @Test fun supportsExplicitAndDetectedSpokenLanguagesWithoutCrossingScriptsOrTargets() {
        for ((tag, phrase, full) in listOf(
            Triple("es-ES", "Necesito un", "Necesito un billete."),
            Triple("ru-RU", "Можно пройти на", "Можно пройти на вокзал?"),
            Triple("zh-CN", "请把", "请把门打开。"),
        )) {
            val language = tag.substringBefore('-')
            assertTrue(local.canUseSentenceContext(tag))
            assertEquals(language, sentenceLanguage(tag, language, "ar"))
            assertNull(sentenceLanguage(tag, "en", "ar"))
            assertNull(sentenceLanguage(tag, language, language))
            assertTrue(CaptionFragment.unfinished(phrase, language))
            assertFalse(CaptionFragment.unfinished(full, language))
            val fragment = CaptionFragment(1, phrase, language, null, 0, 0)
            val next = full.removePrefix(phrase).trimStart()
            assertTrue(fragment.joins(next, language, null, 1, 1))
            assertEquals(full, fragment.combinedWith(next))
            assertFalse(fragment.joins("مرحبا", language, null, 1, 1))
        }
        assertFalse(CaptionFragment(1, "请把", "zh", null, 0, 0).joins("你好", "zh", null, 1, 1))
    }

    @Test fun rollingRevisionsCannotResetTheAudioOrWallClockDeadline() {
        val head = CaptionFragment(1, "I want to", "en", 3, 10_000, 1_000)
        val middle = head.extend("go to the", 60_000)
        assertTrue(middle.joins("airport", "en", 3, 90_000, 6_000))
        assertFalse(middle.joins("airport", "en", 3, 90_001, 5_000))
        assertFalse(middle.joins("airport", "en", 3, 80_000, 6_001))
        assertFalse(middle.joins("go to the", "en", 3, 80_000, 5_000))
        assertFalse(middle.joins("airport", "en", 3, 60_000, 5_000))
        assertFalse(middle.joins("airport", "en", 4, 80_000, 5_000))
    }

    private class Translator(private val response: (String) -> String = { "MT $it" }) : CancellableTextTranslator {
        override val id = "context-fixture"
        override val directions = setOf(TranslationDirection("en", "ar"))
        val calls = Channel<String>(Channel.UNLIMITED)
        override suspend fun translate(text: String, direction: TranslationDirection): String {
            calls.send(text)
            return response(text)
        }
        override fun cancel() = Unit
        override fun close() = Unit
    }

    @Test fun fourFragmentsDuringStartupUseOneSlotAndOneSettledTranslation() = runBlocking {
        val fake = Translator()
        val load = CompletableDeferred<Unit>()
        val final = Channel<Pair<Long, String>>(Channel.UNLIMITED)
        val bridge = CaptionTranslationBridge(this, "ar", { load.await(); fake },
            { id, text, _ -> final.trySend(id to text) }, {}, capacity = 1)
        val context = CaptionSentenceContext(this, bridge, { _, _, _, _ -> fail("Obsolete preview") }) { _, _, _ ->
            fail("Only the completed translation should settle")
        }
        try {
            context.preview(7, "I want to", "en", 1, 16_000, false)
            for ((index, part) in listOf("go to the", "store with", "my sister and").withIndex()) {
                assertEquals(7L, context.continueWith(part, "en", 1, (index + 2) * 16_000L)?.id)
            }
            assertNull(context.continueWith("friends", "en", 1, 80_000))
            load.complete(Unit)
            val all = "I want to go to the store with my sister and"
            assertEquals(7L to "MT $all", withTimeout(3000) { final.receive() })
            assertEquals(all, fake.calls.receive())
            assertTrue(fake.calls.tryReceive().isFailure)
        } finally {
            load.complete(Unit)
            context.finish()
            bridge.close()
            bridge.awaitClosed()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun previewsAppearBeforeTheSpeechDeadlineAndOnlyTheLastRevisionIsRead() = runBlocking {
        val clock = TestCoroutineScheduler()
        val main = CoroutineScope(StandardTestDispatcher(clock))
        val visible = mutableListOf<String>()
        val settled = mutableListOf<Pair<String, Boolean>>()
        val bridge = CaptionTranslationBridge(this, "ar", { Translator() }, { _, _, _ -> fail() }, {})
        val context = CaptionSentenceContext(main, bridge, { _, text, _, preview ->
            assertTrue(preview)
            visible.add(text)
        }, now = { clock.currentTime }) { _, text, speak -> settled.add(text to speak) }
        suspend fun deliver() {
            withTimeout(3000) { while (bridge.hasPendingWork) yield() }
            clock.runCurrent()
        }
        try {
            context.preview(2, "I want to", "en", null, 16_000, true)
            deliver()
            assertEquals(listOf("MT I want to"), visible)
            clock.advanceTimeBy(900)
            assertNotNull(context.continueWith("go to the", "en", null, 30_400))
            deliver()
            assertEquals("MT I want to go to the", visible.last())
            assertTrue(settled.isEmpty())
            clock.advanceTimeBy(300)
            clock.runCurrent()
            context.finish()
            assertEquals(listOf("MT I want to go to the" to true), settled)
        } finally {
            context.finish()
            bridge.close()
            bridge.awaitClosed()
        }
    }

    @Test fun aLateResultAfterMutedFinishCannotRestartSpeech() = runBlocking {
        val load = CompletableDeferred<Unit>()
        val commits = Channel<Pair<String, Boolean>>(Channel.UNLIMITED)
        val bridge = CaptionTranslationBridge(this, "ar", { load.await(); Translator() }, { _, _, _ -> fail() }, {})
        val context = CaptionSentenceContext(this, bridge, { _, _, _, preview -> assertTrue(preview) }) {
            _, text, speak -> commits.trySend(text to speak)
        }
        try {
            context.preview(5, "Go to the", "en", null, 16_000, true)
            context.finish(readAloud = false)
            load.complete(Unit)
            assertEquals("MT Go to the" to false, withTimeout(3000) { commits.receive() })
            context.finish()
            assertTrue(commits.tryReceive().isFailure)
        } finally {
            load.complete(Unit)
            bridge.close()
            bridge.awaitClosed()
        }
    }

    @Test fun rejectedCorrectionRetainsThePreviousResultAndLeavesTheNewCaptionToItsCaller() = runBlocking {
        val displayed = CompletableDeferred<Unit>()
        val committed = mutableListOf<String>()
        val bridge = CaptionTranslationBridge(this, "ar", { Translator() }, { _, _, _ -> fail() }, {})
        val context = CaptionSentenceContext(this, bridge, { _, _, _, _ -> displayed.complete(Unit) }) {
            _, text, _ -> committed.add(text)
        }
        try {
            context.preview(4, "Pass me the", "en", null, 16_000, false)
            withTimeout(3000) { displayed.await() }
            bridge.close()
            assertNull(context.continueWith("keys", "en", null, 28_000))
            context.finish()
            assertEquals(listOf("MT Pass me the"), committed)
        } finally {
            context.finish()
            bridge.close()
            bridge.awaitClosed()
        }
    }

    @Test fun failedReplacementClearsTheOldVisibleTranslationWithoutCommittingIt() = runBlocking {
        val fake = Translator { if (it.endsWith("?")) error("unavailable") else "MT $it" }
        val displayed = CompletableDeferred<Unit>()
        val failed = CompletableDeferred<Long>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake }, { _, _, _ -> fail() }, {})
        val context = CaptionSentenceContext(this, bridge, { _, _, _, _ -> displayed.complete(Unit) },
            onFailedRevision = { failed.complete(it) }) { _, _, _ -> fail("Obsolete commit") }
        try {
            context.preview(6, "Can you give me", "en", 1, 16_000, false)
            withTimeout(3000) { displayed.await() }
            assertNotNull(context.continueWith("a hand?", "en", 1, 30_000))
            assertEquals(6L, withTimeout(3000) { failed.await() })
        } finally {
            context.finish()
            bridge.close()
            bridge.awaitClosed()
        }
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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun finalsOnlyModePreservesFirstFragmentTimeoutWithoutEarlyDecode() = runBlocking {
        val clock = TestCoroutineScheduler()
        val main = CoroutineScope(StandardTestDispatcher(clock))
        val fake = Translator()
        val finals = Channel<Pair<Long, String>>(Channel.UNLIMITED)
        val bridge = CaptionTranslationBridge(this, "ar", { fake },
            { id, text, _ -> finals.trySend(id to text) }, {})
        val context = CaptionSentenceContext(
            main, bridge,
            display = { _, _, _, _ -> fail("Finals-only mode must not emit speculative previews") },
            now = { clock.currentTime },
            speculativePreview = false,
        ) { _, _, _ -> fail("Timed-out lone fragment delivers via final bridge callback") }
        try {
            context.preview(9, "I want to", "en", null, 16_000, readAloud = true)
            clock.advanceTimeBy(1_100)
            assertTrue("Must not decode before first-fragment timeout", fake.calls.tryReceive().isFailure)
            // First-fragment readAloud timeout is 1200 ms: advancing past it flushes the lone fragment once.
            clock.advanceTimeBy(200)
            assertEquals("I want to", withTimeout(3000) { fake.calls.receive() })
            assertEquals(9L to "MT I want to", withTimeout(3000) { finals.receive() })
            assertTrue(fake.calls.tryReceive().isFailure)
        } finally {
            context.finish(readAloud = false, flushUnoffered = false)
            bridge.close()
            bridge.awaitClosed()
        }
    }
}
