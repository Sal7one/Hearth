package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CaptionTranslationBridge
import com.sal7one.common_jni.translation.CancellableTextTranslator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CaptionDraftTranslationTest {
    private val local = CaptionOverlayConfig(
        engine = CaptionEngineChoice.PARAKEET,
        mode = CaptionMode.TRANSLATE,
        display = CaptionDisplay.BOTH,
        streamLanguage = "en",
        target = TranslationTarget.of("es"),
        localTranslationEnabled = true,
        localTranslationModelId = "ct2-small100-int8",
        textTranslationProviderId = "local",
    )

    @Test fun sourceOnlyCloudSlowAndHiddenModesCannotSpeculate() {
        fun allowed(cfg: CaptionOverlayConfig, source: String? = "en", text: String = "another example") =
            CaptionDraftTranslation.eligible(text, source, cfg)
        assertTrue(allowed(local))
        assertTrue(allowed(local, "zh", "我想回家"))
        assertFalse(allowed(local, "en", "Wait"))
        assertFalse(allowed(local, "en", " Wait "))
        assertFalse(allowed(local, "en", "1234 5678"))
        assertFalse(allowed(local, "es"))
        assertFalse(allowed(local, null))
        assertFalse(allowed(local, "mul"))
        for (config in listOf(
            local.copy(showPartial = false), local.copy(paused = true), local.copy(useSentenceContext = false),
            local.copy(localTranslationEnabled = false), local.copy(display = CaptionDisplay.ORIGINAL),
            local.copy(mode = CaptionMode.CAPTIONS), local.copy(textTranslationProviderId = "cloud"),
            local.copy(localTranslationModelId = "another-model")
        )) assertFalse(allowed(config))
    }

    @Test fun onlyMultilingualNemotronCanShowLocalDraftsBeforeTheSourceTagArrives() {
        val auto = local.copy(engine = CaptionEngineChoice.NEMOTRON, streamLanguage = "auto")
        for (text in listOf("Where are you", "我想回家", "أين المطعم", "Где ресторан", "Dónde está")) {
            assertTrue(CaptionDraftTranslation.eligible(text, null, auto))
            assertFalse(CaptionDraftTranslation.eligible(text, "mul", auto))
            assertFalse(CaptionDraftTranslation.eligible(text, null, auto.copy(streamLanguage = "en")))
            assertFalse(CaptionDraftTranslation.eligible(text, null, auto.copy(textTranslationProviderId = "openai")))
            assertFalse(CaptionDraftTranslation.eligible(text, null, auto.copy(localTranslationModelId = "ct2-quickmt-en-ar",
                target = TranslationTarget.ARABIC)))
        }
    }

    @Test fun multilingualAndQuickMtUseOnlyCatalogDirections() {
        val phrases = mapOf("ar" to "أين المطعم", "ru" to "Где ресторан", "zh" to "餐厅在哪里",
            "es" to "Dónde está", "en" to "Where is it")
        for ((source, text) in phrases) for (target in phrases.keys) {
            val config = local.copy(engine = CaptionEngineChoice.NEMOTRON, streamLanguage = "auto",
                target = TranslationTarget.of(target))
            assertEquals(source != target, CaptionDraftTranslation.eligible(text, source, config))
            for ((from, to) in listOf("en" to "ar", "ar" to "en")) {
                val quick = config.copy(localTranslationModelId = "ct2-quickmt-$from-$to")
                assertEquals(source == from && target == to, CaptionDraftTranslation.eligible(text, source, quick))
            }
        }
    }

    @Test fun prefixesRespectWordBoundariesAndPunctuationRevisions() {
        assertTrue(CaptionDraftTranslation.compatible("We need.", "we need more time"))
        assertTrue(CaptionDraftTranslation.compatible("Где ресторан", "Где ресторан?"))
        assertTrue(CaptionDraftTranslation.compatible("我想回家。", "我想回家吃饭"))
        assertTrue(CaptionDraftTranslation.compatible("أين المطعم؟", "أين المطعم الجديد؟"))
        assertFalse(CaptionDraftTranslation.compatible("I can.", "I can't decide"))
        assertFalse(CaptionDraftTranslation.compatible("The cat", "The catch"))
        assertFalse(CaptionDraftTranslation.compatible("Where are you", "Where were you"))
        assertFalse(CaptionDraftTranslation.compatible("...", "anything else"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun openingWorkerRetriesAndContinuousDraftsSampleTheNewestText() = runBlocking {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(coroutineContext + StandardTestDispatcher(scheduler))
        val open = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<Unit>()
        val calls = Channel<Pair<String, CompletableDeferred<String>>>(Channel.UNLIMITED)
        val displayed = mutableListOf<String>()
        val translator = object : CancellableTextTranslator {
            override val id = local.localTranslationModelId
            override val directions = setOf(TranslationDirection("en", "es"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                val reply = CompletableDeferred<String>()
                calls.send(text to reply)
                return reply.await()
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val bridge = CaptionTranslationBridge(this, "es", { open.await(); translator }, { _, _, _ ->
            fail("A preview must never be committed")
        }, {}, progress = { if (it.startsWith("Translator ready")) ready.complete(Unit) })
        val preview = CaptionDraftTranslation(scope) { _, target -> displayed += target }
        val config = local.copy(engine = CaptionEngineChoice.NEMOTRON, streamLanguage = "auto")
        fun update(text: String) = preview.update(text, "en", config, bridge, headroom = true)
        try {
            withTimeout(4_000) {
                update("We have")
                scheduler.advanceTimeBy(150) // The first attempt saw an opening translator.
                open.complete(Unit)
                ready.await()
                scheduler.advanceTimeBy(100)
                val first = calls.receive()
                assertEquals("We have", first.first)
                update("We have a")
                first.second.complete("Tenemos")
                // The bridge dispatches replies from IO to the sampler's dispatcher.
                while (displayed.isEmpty()) {
                    scheduler.runCurrent()
                    kotlinx.coroutines.yield()
                }
                assertEquals(listOf("Tenemos"), displayed)
                for (extra in 1..5) {
                    update("We have a table for $extra")
                    scheduler.advanceTimeBy(80)
                }
                assertTrue(calls.tryReceive().isFailure)
                update("We have a table for two")
                scheduler.advanceTimeBy(90)
                val second = calls.receive()
                assertEquals("We have a table for two", second.first)
                update("We had a table for two")
                second.second.complete("Tenemos una mesa para dos")
            }
        } finally {
            open.complete(Unit)
            bridge.close()
            bridge.awaitClosed()
            scheduler.runCurrent()
            preview.reset()
            scheduler.advanceUntilIdle()
        }
        assertEquals(listOf("Tenemos"), displayed)
    }

    @Test fun debounceSkipsRewritesAndClearInvalidatesAnInFlightResult() = runBlocking {
        val ready = CompletableDeferred<Unit>()
        val calls = Channel<Pair<String, CompletableDeferred<String>>>(Channel.UNLIMITED)
        val displayed = Channel<String>(Channel.UNLIMITED)
        val translator = object : CancellableTextTranslator {
            override val id = local.localTranslationModelId
            override val directions = setOf(TranslationDirection("en", "es"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                val reply = CompletableDeferred<String>()
                calls.send(text to reply)
                return reply.await()
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val bridge = CaptionTranslationBridge(this, "es", { translator }, { _, _, _ ->
            fail("A preview must never be sent to the normal result callback")
        }, {}, progress = { if (it.startsWith("Translator ready")) ready.complete(Unit) })
        val preview = CaptionDraftTranslation(this) { _, target -> displayed.trySend(target) }
        try {
            withTimeout(4_000) {
                ready.await()
                preview.update("Too busy", "en", local, bridge, headroom = false)
                preview.update("We like", "en", local, bridge, headroom = true)
                preview.update("We like games", "en", local, bridge, headroom = true)
                val (text, reply) = calls.receive()
                assertEquals("We like games", text)
                reply.complete("Nos gustan los juegos")
                assertEquals("Nos gustan los juegos", displayed.receive())
                preview.update("A new draft", "en", local, bridge, headroom = true)
                val pending = calls.receive()
                assertEquals("A new draft", pending.first)
                preview.reset()
                pending.second.complete("Un nuevo borrador")
            }
        } finally {
            bridge.close()
            bridge.awaitClosed()
        }
        assertTrue(displayed.tryReceive().isFailure)
    }
}
