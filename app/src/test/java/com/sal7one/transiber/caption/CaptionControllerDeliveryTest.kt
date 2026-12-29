package com.sal7one.transiber.caption

import android.app.Application
import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CancellableTextTranslator
import com.sal7one.transiber.byok.CloudConfigStore
import com.sal7one.transiber.caption.history.CaptionHistoryRecorder
import com.sal7one.transiber.caption.history.CaptionHistoryWrite
import com.sal7one.transiber.caption.history.merge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Exercise the production controller, bridge, context and history writer. Only inference is gated. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class CaptionControllerDeliveryTest {
    private class Session(scope: CoroutineScope, mode: CaptionMode) : CancellableTextTranslator {
        override val id = "ct2-quickmt-en-ar"
        override val directions = setOf(TranslationDirection("en", "ar"))
        private val requests = Channel<Pair<String, CompletableDeferred<String>>>(Channel.UNLIMITED)
        override suspend fun translate(text: String, direction: TranslationDirection): String {
            val response = CompletableDeferred<String>()
            requests.send(text to response)
            return response.await()
        }
        override fun cancel() = Unit
        override fun close() = Unit

        val controller = CaptionEngineController(RuntimeEnvironment.getApplication(), scope)
        val state get() = controller.state.value
        private val writes = mutableListOf<CaptionHistoryWrite>()
        val recorder = CaptionHistoryRecorder(scope, { write, permitted ->
            if (permitted()) writes += write
        }, controller::reportHistoryError)

        init {
            val config = CaptionOverlayConfig(
                mode = mode, engine = CaptionEngineChoice.PARAKEET, streamLanguage = "en",
                target = TranslationTarget.ARABIC, localTranslationEnabled = true,
                localTranslationModelId = "ct2-quickmt-en-ar", textTranslationProviderId = "local",
                saveCaptionHistory = true, showPartial = true, useSentenceContext = true,
            )
            controller.historyRecorder = recorder
            recorder.setEnabled(true)
            ReflectionHelpers.setField(controller, "currentConfig", config)
            ReflectionHelpers.setField(controller, "resolvedSpokenLanguage", "en")
            ReflectionHelpers.setField(controller, "activeRoute",
                captionTranslationRoute(config, CloudConfigStore.SttMode.BATCH))
            controller.configureLocalTranslation(config) { this }
        }

        // Enter at the same publication boundary as CaptionControllerProvenanceTest.
        private fun publish(name: String, vararg args: Any?) {
            controller.javaClass.declaredMethods.single { it.name == name && it.parameterCount == args.size }
                .apply { isAccessible = true }.invoke(controller, *args)
        }

        fun finalText(text: String, end: Long, speaker: Int? = null) =
            publish("promoteFinal", text, "en", speaker, end)

        fun draft(text: String) = publish("publishPartial", text, controller.currentConfig)

        fun localDraft(text: String, language: String = "en", headroom: Boolean = true) =
            publish("publishLocalDraft", text, language, null, headroom)

        suspend fun translatedDraft(text: String, translation: String) {
            localDraft(text)
            request(text).complete(translation)
            controller.state.first { it.partialTranslation == translation }
        }

        suspend fun request(expected: String): CompletableDeferred<String> {
            val (text, response) = requests.receive()
            assertEquals(expected, text)
            return response
        }

        suspend fun translated(expected: String) {
            controller.state.first { it.history.lastOrNull()?.translation == expected }
        }

        suspend fun saved(): List<CaptionHistoryWrite> {
            recorder.close()
            recorder.job.join()
            assertNull(recorder.error)
            assertTrue("Unexpected translation request", requests.tryReceive().isFailure)
            return writes
        }
    }

    private fun session(mode: CaptionMode = CaptionMode.TRANSLATE, test: suspend Session.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = Session(scope, mode)
        try {
            withTimeout(10_000) { session.test() }
        } finally {
            session.controller.shutdown()
            session.recorder.close()
            session.controller.awaitReleased()
            scope.cancel()
        }
    }

    @Test fun originalCaptionsIgnoreSavedTranslationAndContextSettings() = session(CaptionMode.CAPTIONS) {
        finalText("Can you give me", 16_000)
        assertEquals("Can you give me", state.history.single().original)
        finalText("a hand?", 32_000)
        assertEquals(listOf("Can you give me", "a hand?"), state.history.map { it.original })
        assertEquals(state.history.map { it.original }, saved().map { it.line.original })
        assertNull(state.translationNotice)
    }

    @Test fun growingDraftAndFinalKeepTheCompatibleTargetOnlyUntilCorrected() = session {
        localDraft("Can you.")
        val first = request("Can you.")
        localDraft("Can you see")
        first.complete("هل تستطيع؟")
        controller.state.first { it.partialTranslation == "هل تستطيع؟" }
        assertTrue(state.history.isEmpty())
        localDraft("Can you tell", headroom = false)
        assertEquals("هل تستطيع؟", state.partialTranslation)
        finalText("Can you tell me more?", 16_000)
        val answer = request("Can you tell me more?")
        assertNull(state.partialTranslation)
        assertNull(state.partialLanguage)
        val line = state.history.single()
        assertEquals("en", line.sourceLanguage)
        assertNull(line.translation)
        assertEquals("هل تستطيع؟", line.previewTranslation)
        assertEquals("هل تستطيع؟", CaptionPresentation.line(line, controller.currentConfig).translation)
        answer.complete("هل تستطيع إخباري بالمزيد؟")
        translated("هل تستطيع إخباري بالمزيد؟")
        assertNull(state.history.single().previewTranslation)
        assertEquals(listOf("هل تستطيع إخباري بالمزيد؟"), saved().map { it.line.translation }.filter { it.isNotBlank() })
    }

    @Test fun changingOnlyTheEndRestoresAnEarlierTranslationOfTheIntactBeginning() = session {
        translatedDraft("The city is in", "تقع المدينة في")
        translatedDraft("The city is in Spain", "تقع المدينة في إسبانيا")
        localDraft("The city is in Italy", headroom = false)
        assertEquals("تقع المدينة في", state.partialTranslation)
        finalText("The city is in Italy.", 16_000)
        assertEquals("تقع المدينة في", state.history.single().previewTranslation)
        request("The city is in Italy.").complete("تقع المدينة في إيطاليا.")
        translated("تقع المدينة في إيطاليا.")
        assertTrue(state.translatedPrefixes.isEmpty())
        assertEquals(listOf("تقع المدينة في إيطاليا."), saved().map { it.line.translation }.filter { it.isNotBlank() })
    }

    @Test fun rewriteSpeakerChangeAndLanguageSwitchDropWrongPreviews() = session {
        translatedDraft("We can", "نستطيع")
        localDraft("We can't", headroom = false)
        assertNull(state.partialTranslation)
        translatedDraft("Can I", "هل يمكنني")
        finalText("Can I help?", 16_000, 2)
        assertNull(state.history.single().previewTranslation)
        request("Can I help?").complete("هل يمكنني المساعدة؟")
        translated("هل يمكنني المساعدة؟")
        ReflectionHelpers.setField(controller, "resolvedSpokenLanguage", "auto")
        translatedDraft("Come here", "تعال هنا")
        localDraft("Come here", "es-ES", headroom = false)
        assertEquals("es", state.partialLanguage)
        assertNull(state.partialTranslation)
        localDraft("Come here", "mul", headroom = false)
        assertNull(state.partialLanguage)
        val writes = saved()
        assertEquals(listOf("هل يمكنني المساعدة؟"), writes.map { it.line.translation }.filter { it.isNotBlank() })
    }

    @Test fun failedFinalRemovesProvisionalTargetWithoutWritingIt() = session {
        translatedDraft("Look at", "انظر إلى")
        finalText("Look at me.", 16_000)
        assertEquals("انظر إلى", state.history.single().previewTranslation)
        request("Look at me.").completeExceptionally(IllegalStateException("Final failed"))
        controller.state.first { it.translationNotice == "Final failed" && it.history.single().previewTranslation == null }
        assertTrue(saved().all { it.line.translation.isEmpty() })
    }

    @Test fun failedContextPreviewAndDisabledDraftsDiscardSpeechPreviews() = session {
        translatedDraft("Please open", "افتح رجاء")
        finalText("Please open the", 16_000)
        assertEquals("افتح رجاء", state.history.single().previewTranslation)
        request("Please open the").completeExceptionally(IllegalStateException("Context failed"))
        controller.state.first { it.translationNotice == "Context failed" && it.history.single().previewTranslation == null }
        translatedDraft("Next sentence", "جملة أخرى")
        controller.updateRuntimeConfig(controller.currentConfig.copy(showPartial = false))
        assertNull(state.partialTranslation)
        assertNull(state.partialLanguage)
        assertTrue(saved().all { it.line.translation.isEmpty() })
    }

    @Test fun blockedTranslationDoesNotHoldDraftsOrTheNextOriginal() = session {
        finalText("First sentence.", 16_000)
        val held = request("First sentence.")
        repeat(3) { draft("A new") }
        draft("A new sentence")
        val snapshot = CaptionReading.snapshot(state, showPartial = true)
        assertEquals("A new sentence", CaptionPresentation.partial(snapshot, controller.currentConfig).original)
        assertEquals(1, state.history.size)
        finalText("A new sentence.", 32_000)
        assertEquals(listOf("First sentence.", "A new sentence."), state.history.map { it.original })
        assertTrue(state.history.all { it.translation == null })
        held.complete("الأولى.")
        request("A new sentence.").complete("جملة جديدة.")
        translated("جملة جديدة.")
        assertEquals(listOf("الأولى.", "جملة جديدة."), state.history.map { it.translation })
        assertEquals(2, saved().count { it.line.original.isNotEmpty() })
    }

    @Test fun extensionKeepsVisibleTranslationUntilReplacementAndSavesOnlyTheCorrection() = session {
        finalText("Can you give me", 16_000)
        val line = state.history.single().id
        request("Can you give me").complete("هل يمكنك أن تعطيني")
        translated("هل يمكنك أن تعطيني")
        finalText("a hand?", 32_000)
        val replacement = request("Can you give me a hand?")
        assertEquals(line, state.history.single().id)
        assertEquals("Can you give me a hand?", state.history.single().original)
        assertEquals("هل يمكنك أن تعطيني", state.history.single().translation)
        replacement.complete("هل يمكنك مساعدتي؟")
        translated("هل يمكنك مساعدتي؟")
        val records = saved()
        assertEquals(listOf(line), records.map { it.line.id }.distinct())
        assertEquals(listOf("هل يمكنك مساعدتي؟"), records.map { it.line.translation }.filter { it.isNotBlank() })
        val merged = records.map { it.line }.reduce { old, patch -> old.merge(patch) }
        assertEquals("Can you give me a hand?", merged.original)
        assertEquals("هل يمكنك مساعدتي؟", merged.translation)
    }

    @Test fun failedRevisionLeavesTheFullSourceAndNeverSavesAStaleTranslation() = session {
        finalText("We decided to", 16_000)
        request("We decided to").complete("قررنا أن")
        translated("قررنا أن")
        finalText("stay home.", 32_000)
        request("We decided to stay home.").completeExceptionally(IllegalStateException("Translator unavailable"))
        val failed = controller.state.first {
            it.translationNotice == "Translator unavailable" && it.history.singleOrNull()?.translation == null
        }
        assertEquals("We decided to stay home.", failed.history.single().original)
        assertTrue(saved().all { it.line.translation.isEmpty() })
    }

    @Test fun changingSpeakerSeparatesFragmentsAndClearDropsAnInFlightResult() = session {
        finalText("Can you give me", 16_000, 1)
        val held = request("Can you give me")
        finalText("a hand?", 32_000, 2)
        assertEquals(listOf(1, 2), state.history.map { it.speaker })
        val oldIds = state.history.map { it.id }
        controller.clearTranscript()
        assertTrue(state.history.isEmpty())
        finalText("After clear.", 16_000, 1)
        held.complete("ترجمة قديمة")
        request("After clear.").complete("بعد المسح.")
        translated("بعد المسح.")
        val current = state.history.single()
        assertFalse(current.id in oldIds)
        assertEquals("After clear.", current.original)
        val records = saved()
        assertEquals(listOf("بعد المسح."), records.map { it.line.translation }.filter { it.isNotBlank() })
        assertNotEquals(records.first().sessionId, records.last().sessionId)
    }
}
