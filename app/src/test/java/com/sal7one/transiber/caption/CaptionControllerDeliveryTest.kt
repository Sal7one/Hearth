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

    private class RecordingSpeaker : CaptionSpeaker {
        val spoken = mutableListOf<Pair<String, String>>()
        override fun speak(text: String, languageTag: String): Boolean {
            spoken += text to languageTag
            return true
        }
        override fun stop() = Unit
        override fun release() = Unit
    }

    @Test fun sameLanguageFinalSpeaksOnceWithoutTranslationOrDoublingIntegratedEngines(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val translator = object : CancellableTextTranslator {
            override val id = "ct2-small100-int8"
            override val directions = setOf(TranslationDirection("en", "ar"), TranslationDirection("es", "ar"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                calls.incrementAndGet()
                return "unexpected"
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val controller = CaptionEngineController(RuntimeEnvironment.getApplication(), scope)
        val speaker = RecordingSpeaker()
        try {
            val config = CaptionOverlayConfig(
                mode = CaptionMode.TRANSLATE,
                engine = CaptionEngineChoice.NEMOTRON,
                streamLanguage = "auto",
                target = TranslationTarget.ARABIC,
                localTranslationEnabled = true,
                localTranslationModelId = "ct2-small100-int8",
                textTranslationProviderId = "local",
                speakCaptions = true,
                speakerChoice = CaptionSpeakerChoice.SYSTEM,
            )
            ReflectionHelpers.setField(controller, "currentConfig", config)
            ReflectionHelpers.setField(controller, "resolvedSpokenLanguage", "auto")
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.TEXT_TRANSLATOR)
            ReflectionHelpers.setField(controller, "speaker", speaker)
            ReflectionHelpers.setField(controller, "speakerChoice", CaptionSpeakerChoice.SYSTEM)
            controller.configureLocalTranslation(config) { translator }

            val promoteFinal = controller.javaClass.declaredMethods
                .single { it.name == "promoteFinal" && it.parameterCount == 4 }.apply { isAccessible = true }
            promoteFinal.invoke(controller, "مرحبا بك", "ar", null, 16_000L)
            withTimeout(3000) {
                while (speaker.spoken.isEmpty()) kotlinx.coroutines.delay(10)
            }
            assertEquals(listOf("مرحبا بك" to "ar"), speaker.spoken)
            assertEquals(0, calls.get())

            // Integrated English task (Whisper translate) must speak once, never double.
            val whisperConfig = config.copy(
                engine = CaptionEngineChoice.WHISPER,
                target = TranslationTarget.ENGLISH,
                localTranslationEnabled = false,
                localTranslationModelId = "",
                textTranslationProviderId = "",
            )
            ReflectionHelpers.setField(controller, "currentConfig", whisperConfig)
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.ENGLISH_TASK)
            ReflectionHelpers.setField(controller, "engineTranslatesToTarget", false)
            promoteFinal.invoke(controller, "Hello there", "en", null, 32_000L)
            withTimeout(3000) {
                while (speaker.spoken.size < 2) kotlinx.coroutines.delay(10)
            }
            kotlinx.coroutines.delay(50)
            assertEquals(listOf("مرحبا بك" to "ar", "Hello there" to "en"), speaker.spoken)

            // Integrated OpenAI translate (LIVE_TARGET + engineTranslatesToTarget) must speak once.
            val liveConfig = whisperConfig.copy(engine = CaptionEngineChoice.CLOUD, target = TranslationTarget.of("es"))
            ReflectionHelpers.setField(controller, "currentConfig", liveConfig)
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.LIVE_TARGET)
            ReflectionHelpers.setField(controller, "engineTranslatesToTarget", true)
            promoteFinal.invoke(controller, "Hola mundo", "es", null, 48_000L)
            withTimeout(3000) {
                while (speaker.spoken.size < 3) kotlinx.coroutines.delay(10)
            }
            kotlinx.coroutines.delay(50)
            assertEquals(listOf("مرحبا بك" to "ar", "Hello there" to "en", "Hola mundo" to "es"), speaker.spoken)
        } finally {
            controller.shutdown()
            controller.awaitReleased()
            scope.cancel()
        }
    }

    @Test fun lateBridgeCallbacksAfterClearStopModelSwitchAndTargetChangeDoNotRepaint(): Unit = runBlocking {
        val scheduler = kotlinx.coroutines.test.TestCoroutineScheduler()
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(scheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val translator = object : CancellableTextTranslator {
            override val id = "ct2-quickmt-en-ar"
            override val directions = setOf(TranslationDirection("en", "ar"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                entered.complete(Unit)
                release.await()
                return "ترجمة متأخرة"
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val controller = CaptionEngineController(RuntimeEnvironment.getApplication(), scope)
        val config = CaptionOverlayConfig(
            mode = CaptionMode.TRANSLATE,
            engine = CaptionEngineChoice.PARAKEET,
            streamLanguage = "en",
            target = TranslationTarget.ARABIC,
            localTranslationEnabled = true,
            localTranslationModelId = "ct2-quickmt-en-ar",
            textTranslationProviderId = "local",
        )
        try {
            ReflectionHelpers.setField(controller, "currentConfig", config)
            ReflectionHelpers.setField(controller, "resolvedSpokenLanguage", "en")
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.TEXT_TRANSLATOR)
            controller.configureLocalTranslation(config) { translator }
            val promoteFinal = controller.javaClass.declaredMethods
                .single { it.name == "promoteFinal" && it.parameterCount == 4 }.apply { isAccessible = true }
            promoteFinal.invoke(controller, "Hello world.", "en", null, 16_000L)
            // Bridge starts on Dispatchers.IO and queues progress("Translating en → ar ...") onto `scope` (paused).
            withTimeout(3000) { entered.await() }
            // Clear BEFORE draining the queued pre-clear progress callback on `scope`.
            controller.clearTranscript()
            assertNull(controller.state.value.localTranslationMetrics)
            assertNull(controller.state.value.translationNotice)
            scheduler.runCurrent()
            assertNull("Stale pre-clear progress must not repaint after Clear",
                controller.state.value.localTranslationMetrics)
            assertNull("Stale pre-clear notice must not repaint after Clear",
                controller.state.value.translationNotice)
            assertTrue(controller.state.value.history.isEmpty())

            // Also verify Stop, model switch, and target change suppress queued callbacks.
            release.complete(Unit)
            val entered2 = CompletableDeferred<Unit>()
            val release2 = CompletableDeferred<Unit>()
            val translator2 = object : CancellableTextTranslator {
                override val id = "ct2-small100-int8"
                override val directions = setOf(TranslationDirection("en", "ar"))
                override suspend fun translate(text: String, direction: TranslationDirection): String {
                    entered2.complete(Unit)
                    release2.await()
                    return "ترجمة ثانية"
                }
                override fun cancel() = Unit
                override fun close() = Unit
            }
            controller.configureLocalTranslation(config.copy(localTranslationModelId = "ct2-small100-int8")) { translator2 }
            promoteFinal.invoke(controller, "Second line.", "en", null, 32_000L)
            withTimeout(3000) { entered2.await() }
            // Target change while previous bridge has queued "Translating en → ar" progress callback.
            controller.configureLocalTranslation(config.copy(target = TranslationTarget.of("es"))) { translator2 }
            release2.complete(Unit)
            scheduler.runCurrent()
            assertNull(controller.state.value.history.single().translation)
            assertFalse(
                "Stale pre-switch progress must not repaint after target change",
                controller.state.value.localTranslationMetrics?.contains("en → ar") == true,
            )

            // Stop suppresses queued callbacks too (clear state via reconfigure, queue a decode, then pause before draining).
            val entered3 = CompletableDeferred<Unit>()
            val release3 = CompletableDeferred<Unit>()
            val translator3 = object : CancellableTextTranslator {
                override val id = "ct2-small100-int8"
                override val directions = setOf(TranslationDirection("en", "ar"))
                override suspend fun translate(text: String, direction: TranslationDirection): String {
                    entered3.complete(Unit)
                    release3.await()
                    return "ترجمة ثالثة"
                }
                override fun cancel() = Unit
                override fun close() = Unit
            }
            controller.configureLocalTranslation(config.copy(localTranslationModelId = "ct2-small100-int8")) { translator3 }
            promoteFinal.invoke(controller, "Third line.", "en", null, 48_000L)
            withTimeout(3000) { entered3.await() }
            controller.pauseProcessing()
            release3.complete(Unit)
            scheduler.runCurrent()
            assertNull("Queued progress must not repaint after Stop", controller.state.value.localTranslationMetrics)
            assertNull("Queued notice must not repaint after Stop", controller.state.value.translationNotice)
            assertNull("Late translation must not attach after Stop", controller.state.value.history.last().translation)
        } finally {
            release.complete(Unit)
            controller.shutdown()
            controller.awaitReleased()
            scope.cancel()
        }
    }

    @Test fun finalsOnlyTranslatorJoinsCompletePhraseWithoutSpeculativeDoubleDecode(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val requests = Channel<Pair<String, CompletableDeferred<String>>>(Channel.UNLIMITED)
        val translator = object : CancellableTextTranslator {
            override val id = "hy-mt2-q4"
            override val directions = setOf(TranslationDirection("en", "ar"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                val reply = CompletableDeferred<String>()
                requests.send(text to reply)
                return reply.await()
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val controller = CaptionEngineController(RuntimeEnvironment.getApplication(), scope)
        val speaker = RecordingSpeaker()
        val writes = mutableListOf<CaptionHistoryWrite>()
        val recorder = CaptionHistoryRecorder(scope, { write, permitted ->
            if (permitted()) writes += write
        }, controller::reportHistoryError)
        try {
            val config = CaptionOverlayConfig(
                mode = CaptionMode.TRANSLATE,
                engine = CaptionEngineChoice.NEMOTRON,
                streamLanguage = "en",
                target = TranslationTarget.ARABIC,
                display = CaptionDisplay.BOTH,
                localTranslationEnabled = true,
                localTranslationModelId = "hy-mt2-q4",
                textTranslationProviderId = "local",
                saveCaptionHistory = true,
                showPartial = true,
                useSentenceContext = true,
                speakCaptions = true,
                speakerChoice = CaptionSpeakerChoice.SYSTEM,
            )
            controller.historyRecorder = recorder
            recorder.setEnabled(true)
            ReflectionHelpers.setField(controller, "currentConfig", config)
            ReflectionHelpers.setField(controller, "resolvedSpokenLanguage", "en")
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.TEXT_TRANSLATOR)
            ReflectionHelpers.setField(controller, "speaker", speaker)
            ReflectionHelpers.setField(controller, "speakerChoice", CaptionSpeakerChoice.SYSTEM)
            controller.configureLocalTranslation(config) { translator }

            val localDraft = controller.javaClass.declaredMethods
                .single { it.name == "publishLocalDraft" && it.parameterCount == 4 }.apply { isAccessible = true }
            val promoteFinal = controller.javaClass.declaredMethods
                .single { it.name == "promoteFinal" && it.parameterCount == 4 }.apply { isAccessible = true }

            // 1. Live source preview shows immediately without calling the slow translator.
            localDraft.invoke(controller, "Can you give", "en", null, true)
            assertEquals("Can you give", controller.state.value.partial)
            kotlinx.coroutines.delay(150)
            assertTrue("Finals-only translator must not decode live partial drafts", requests.tryReceive().isFailure)

            // 2. Unfinished final fragment shows original immediately without blocking the translator.
            promoteFinal.invoke(controller, "Can you give me", "en", null, 16_000L)
            assertEquals("Can you give me", controller.state.value.history.single().original)
            kotlinx.coroutines.delay(150)
            assertTrue("Finals-only translator must not speculatively decode unfinished fragments",
                requests.tryReceive().isFailure)

            // 3. Completing fragment joins and triggers exactly ONE decode, ONE history translation, ONE TTS.
            promoteFinal.invoke(controller, "a hand?", "en", null, 32_000L)
            assertEquals("Can you give me a hand?", controller.state.value.history.single().original)
            val (decodedText, reply) = withTimeout(3000) { requests.receive() }
            assertEquals("Can you give me a hand?", decodedText)
            reply.complete("هل يمكنك مساعدتي؟")
            withTimeout(3000) {
                controller.state.first { it.history.singleOrNull()?.translation == "هل يمكنك مساعدتي؟" }
                while (speaker.spoken.isEmpty()) kotlinx.coroutines.delay(10)
            }
            assertTrue("No second decode may occur", requests.tryReceive().isFailure)
            assertEquals(listOf("هل يمكنك مساعدتي؟" to "ar"), speaker.spoken)
            recorder.close()
            recorder.job.join()
            assertEquals(listOf("هل يمكنك مساعدتي؟"), writes.map { it.line.translation }.filter { it.isNotBlank() })
        } finally {
            controller.shutdown()
            recorder.close()
            controller.awaitReleased()
            scope.cancel()
        }
    }

    @Test fun modelSwitchPreservesSettledTranslationsForSameTargetAndDropsMismatchedTarget() = session {
        // Line 1: settled Arabic translation.
        finalText("First sentence.", 16_000)
        request("First sentence.").complete("الجملة الأولى.")
        translated("الجملة الأولى.")

        // Line 2: only has a provisional previewTranslation.
        translatedDraft("Look at", "انظر إلى")
        finalText("Look at me.", 32_000)
        assertEquals("انظر إلى", state.history.last().previewTranslation)

        // Switch local model while keeping the SAME target (ARABIC).
        controller.configureLocalTranslation(
            controller.currentConfig.copy(localTranslationModelId = "ct2-small100-int8"),
        ) { this }
        assertEquals("Settled translation for the same target must be preserved across model switch",
            "الجملة الأولى.", state.history[0].translation)
        assertNull("Provisional previewTranslation must be cleared across model switch",
            state.history[1].previewTranslation)

        // Now change target from ARABIC to SPANISH: mismatched Arabic translation must be dropped.
        val spanishConfig = controller.currentConfig.copy(
            localTranslationModelId = "ct2-small100-int8",
            target = TranslationTarget.of("es"),
        )
        ReflectionHelpers.setField(controller, "currentConfig", spanishConfig)
        controller.configureLocalTranslation(spanishConfig) { this }
        assertNull("Old Arabic translation must not remain under Spanish target", state.history[0].translation)
        assertTrue(CaptionPresentation.line(state.history[0], spanishConfig.copy(display = CaptionDisplay.TRANSLATED)).empty)
    }

    @Test fun stopInternalReleasesOnnxMarianTranslatorInsteadOfRetainingItAcrossStopStart(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = CaptionEngineController(RuntimeEnvironment.getApplication(), scope)
        try {
            val marian = ReflectionHelpers.getField<OnnxMarianTranslator>(controller, "onnxTranslator")
            val ctor = com.sal7one.common_jni.marian.MarianTranslatorEngine::class.java
                .getDeclaredConstructor(Long::class.javaPrimitiveType).apply { isAccessible = true }
            val fakeNativeEngine = ctor.newInstance(0L)
            ReflectionHelpers.setField(marian, "engine", fakeNativeEngine)
            ReflectionHelpers.setField(marian, "engineModelPath", "/fake/marian-en-ar")
            assertNotNull(ReflectionHelpers.getField<Any?>(marian, "engine"))

            controller.pauseProcessing()
            controller.awaitReleased()

            assertNull("stopInternal() must release OnnxMarianTranslator instead of retaining it until shutdown()",
                ReflectionHelpers.getField<Any?>(marian, "engine"))
            assertNull("stopInternal() must clear OnnxMarianTranslator model path",
                ReflectionHelpers.getField<Any?>(marian, "engineModelPath"))
        } finally {
            controller.shutdown()
            controller.awaitReleased()
            scope.cancel()
        }
    }

    private fun fakeProcessor(handler: java.lang.reflect.InvocationHandler): com.sal7one.common_jni.speech.LiveSpeechProcessor {
        val driver = Class.forName("com.sal7one.common_jni.speech.SpeechDriver")
        val proxy = java.lang.reflect.Proxy.newProxyInstance(driver.classLoader, arrayOf(driver), handler)
        val session = com.sal7one.common_jni.speech.SpeechSession::class.java
            .getDeclaredConstructor(driver, Long::class.javaPrimitiveType,
                com.sal7one.common_jni.speech.SpeechProfile::class.java, String::class.java)
            .apply { isAccessible = true }
            .newInstance(proxy, 1L, com.sal7one.common_jni.speech.SpeechProfile.PARAKEET_110M, "CPU")
        return com.sal7one.common_jni.speech.LiveSpeechProcessor(session, maxQueuedSamples = 48_000)
    }

    @Test fun stopFlushesTheLastConfirmedFragmentBeforeTheJoinTimeout() = session {
        val config = controller.currentConfig.copy(localTranslationModelId = "hy-mt2-q4")
        ReflectionHelpers.setField(controller, "currentConfig", config)
        controller.configureLocalTranslation(config) { this }
        val processor = fakeProcessor { _, method, _ ->
            when (method.name) {
                "push", "pushWithoutDraft" -> """{"acceptedSamples":1600,"events":[]}"""
                "finish" -> """{"acceptedSamples":1600,"events":[{"utteranceId":1,"revision":1,
                    "text":"Can you give me","language":"en","final":true,"audioEndSamples":1600}]}"""
                "destroy" -> Unit
                else -> null
            }
        }
        ReflectionHelpers.setField(controller, "localSpeech", processor)
        assertTrue(processor.tryAccept(ShortArray(1_600)))
        controller.javaClass.getDeclaredMethod("startPolling").apply { isAccessible = true }.invoke(controller)
        controller.stop()
        // With no TTS the normal 5s join window would outlast the 3s Stop drain.
        withTimeout(2_000) { request("Can you give me").complete("هل يمكنك أن تعطيني") }
        translated("هل يمكنك أن تعطيني")
        assertEquals(listOf("هل يمكنك أن تعطيني"), saved().map { it.line.translation }.filter { it.isNotBlank() })
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun unchangedPartialRecoversAfterMultiPollAudioBacklogAndStartup(): Unit = runBlocking {
        val scheduler = kotlinx.coroutines.test.TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.test.StandardTestDispatcher(scheduler))
        val requests = Channel<Pair<String, CompletableDeferred<String>>>(Channel.UNLIMITED)
        val translator = object : CancellableTextTranslator {
            override val id = "ct2-quickmt-en-ar"
            override val directions = setOf(TranslationDirection("en", "ar"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                val reply = CompletableDeferred<String>()
                requests.send(text to reply)
                return reply.await()
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val controller = CaptionEngineController(RuntimeEnvironment.getApplication(), scope)
        // Drive the real poller loop with a Proxy SpeechDriver so we exercise checkHeadroom across polls.
        val holdBacklog = java.util.concurrent.CountDownLatch(1)
        val backlogEntered = CompletableDeferred<Unit>()
        var accepted = 0L
        var emittedPartial = false
        val processor = fakeProcessor { _, method, args ->
            when (method.name) {
                "push", "pushWithoutDraft" -> {
                    val byteCount = args[3] as Int
                    val samples = byteCount / 2
                    if (!emittedPartial) {
                        emittedPartial = true
                        accepted += samples
                        val event = org.json.JSONObject().put("utteranceId", 1L).put("revision", 1L)
                            .put("text", "We need more time").put("language", "en").put("final", false)
                            .put("audioEndSamples", accepted)
                        org.json.JSONObject().put("events", org.json.JSONArray().put(event))
                            .put("acceptedSamples", accepted).toString()
                    } else {
                        backlogEntered.complete(Unit)
                        holdBacklog.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        accepted += samples
                        org.json.JSONObject().put("events", org.json.JSONArray())
                            .put("acceptedSamples", accepted).toString()
                    }
                }
                "finish" -> org.json.JSONObject().put("events", org.json.JSONArray()).put("acceptedSamples", accepted).toString()
                "reset" -> { accepted = 0L; Unit }
                "destroy" -> Unit
                "executionInfo" -> "CPU"
                else -> null
            }
        }
        try {
            val config = CaptionOverlayConfig(
                mode = CaptionMode.TRANSLATE,
                engine = CaptionEngineChoice.PARAKEET,
                streamLanguage = "en",
                target = TranslationTarget.ARABIC,
                display = CaptionDisplay.BOTH,
                localTranslationEnabled = true,
                localTranslationModelId = "ct2-quickmt-en-ar",
                textTranslationProviderId = "local",
                showPartial = true,
                useSentenceContext = true,
            )
            ReflectionHelpers.setField(controller, "currentConfig", config)
            ReflectionHelpers.setField(controller, "resolvedSpokenLanguage", "en")
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.TEXT_TRANSLATOR)
            ReflectionHelpers.setField(controller, "localSpeech", processor)
            // Let real IO prepare the worker before timing the poller on the virtual clock.
            controller.configureLocalTranslation(config) { translator }
            withTimeout(3000) {
                while (controller.state.value.localTranslationMetrics?.startsWith("Translator ready") != true) {
                    scheduler.runCurrent()
                    kotlinx.coroutines.delay(5)
                }
            }
            assertTrue(processor.tryAccept(ShortArray(1_600))) // emits partial "We need more time"
            withTimeout(3000) {
                while (processor.snapshot().processedSamples < 1_600L) kotlinx.coroutines.delay(5)
            }
            assertTrue(processor.tryAccept(ShortArray(4_800))) // blocked in driver, pendingSamples = 4800 > 3200!
            withTimeout(3000) { backlogEntered.await() }
            controller.javaClass.declaredMethods.single { it.name == "startPolling" && it.parameterCount == 0 }
                .apply { isAccessible = true }.invoke(controller)

            // Cross one headroom recheck without holding a fake CPU inference open
            // for 120 ms of wall time, which would also affect the rolling RTF.
            scheduler.advanceTimeBy(120)
            assertEquals("We need more time", controller.state.value.partial)
            assertTrue("Must not offer draft while backlog > 3200", requests.tryReceive().isFailure)

            // Release the backlog without emitting a new speech revision.
            holdBacklog.countDown()
            withTimeout(3000) {
                while (processor.snapshot().pendingSamples > 0) kotlinx.coroutines.delay(5)
            }
            scheduler.advanceTimeBy(150) // Includes the 80 ms recheck and 40 ms debounce, excludes the 500 ms poll.
            val (decoded, reply) = withTimeout(3000) { requests.receive() }
            assertEquals("We need more time", decoded)
            reply.complete("نحتاج المزيد من الوقت")
            withTimeout(3000) {
                while (controller.state.value.partialTranslation != "نحتاج المزيد من الوقت") {
                    scheduler.runCurrent()
                    kotlinx.coroutines.delay(5)
                }
            }
        } finally {
            holdBacklog.countDown()
            controller.shutdown()
            controller.awaitReleased()
            processor.close()
            scope.cancel()
        }
    }
}
