package com.sal7one.hearth.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class EngineRegistryTest {
    private val words = EngineDescriptor("words", "Room glossary", PipelineStage.TRANSLATION, EngineKind.LOCAL)
    private val remote = words.copy(id = "remote", name = "Remote translator", kind = EngineKind.CLOUD)

    // Copy this example into a fork. The glossary needs no audio, native library, or credential.
    @Test fun addOneStageAndRunItThroughTheRealPipeline() = runTest {
        val engines = engineRegistry {
            translate(words) { text, _, source, target ->
                require(source == "en")
                val table = mapOf("es" to "mesa", "zh" to "桌子", "ru" to "стол")
                require(text == "table")
                table.getValue(target)
            }
        }
        val pipeline = HearthPipeline(engines, this)
        for ((target, expected) in mapOf("es" to "mesa", "zh" to "桌子", "ru" to "стол")) {
            val config = PipelineConfig(translation = EngineSelection("words"), sourceLanguage = "en", targetLanguage = target)
            val session = pipeline.start(PipelineRequest(PipelineInput.Text("table"), config))
            val end = session.state.first { it.terminal }
            assertEquals(PipelineStatus.COMPLETED, end.status)
            assertEquals(expected, end.translatedText)
        }
    }

    @Test fun combineStagesWithoutSendingSpeakerLabelsToTheRemoteTranslator() = runTest {
        val mic = EngineDescriptor("mic", "Mic", PipelineStage.STT, EngineKind.LOCAL)
        val voice = EngineDescriptor("reader", "Reader", PipelineStage.TTS, EngineKind.SYSTEM)
        val platform = engineRegistry {
            recognize(mic) { input, _, _, emit ->
                assertIs<PipelineInput.AudioStream>(input)
                emit(SpeechSegment("line", "hello", true, language = "en", speaker = 2))
            }
            synthesize(voice) { text, _, language, _ -> GeneratedAudio("$language/$text.wav") }
        }
        val engines = engineRegistry(allowCloud = true) {
            include(platform)
            translate(remote) { text, selection, source, target ->
                assertEquals("slot", selection.credentialId)
                assertEquals("hello", text)
                assertEquals("en", source)
                assertEquals("es", target)
                "hola"
            }
        }
        val config = PipelineConfig(EngineSelection("mic"), EngineSelection("remote", credentialId = "slot"),
            EngineSelection("reader"), targetLanguage = "es")
        val audio = PipelineInput.AudioStream(flowOf(PcmFrame(byteArrayOf(0, 0))))
        val session = HearthPipeline(engines, this).start(PipelineRequest(audio, config))
        val end = session.state.first { it.terminal }
        assertEquals(PipelineStatus.COMPLETED, end.status, end.error)
        assertEquals(2, end.segments.single().speaker)
        assertEquals("es/hola.wav", end.audio.single().path)
    }

    @Test fun disabledOrWrongRoutesCannotFallBackOrEvenWarmUp() = runTest {
        var calls = 0
        val adapters = engineRegistry(allowCloud = true) {
            translate(remote, object : TextTranslator {
                override suspend fun prepare(selection: EngineSelection, sourceLanguage: String, targetLanguage: String) { calls++ }
                override suspend fun translate(text: String, selection: EngineSelection, sourceLanguage: String, targetLanguage: String): String {
                    calls++
                    return text
                }
            })
            translate(words.copy(available = false, unavailableReason = "Install the pack")) { _, _, _, _ -> calls++; "wrong" }
        }
        val restricted = engineRegistry { include(adapters) }
        assertTrue(restricted.capabilities().none { it.available })
        for (id in listOf("remote", "words", "unknown")) {
            val route = EngineSelection(id)
            assertFailsWith<IllegalArgumentException> { restricted.prepareCaptionTranslation(route, "en", "es") }
            assertFailsWith<IllegalArgumentException> { restricted.translate("private", route, "en", "es") }
            assertFailsWith<IllegalArgumentException> { restricted.synthesize("private", route, "es", "") }
        }
        assertEquals(0, calls)
        assertFailsWith<IllegalArgumentException> { engineRegistry { include(adapters); include(adapters) } }
        assertFailsWith<IllegalArgumentException> { engineRegistry { recognize(words) { _, _, _, _ -> } } }
    }

    @Test fun cancellationJoinsTheSelectedAdapter() = runTest {
        val started = CompletableDeferred<Unit>()
        var released = false
        val engines = engineRegistry(allowCloud = true) {
            translate(remote) { _, _, _, _ ->
                started.complete(Unit)
                try { awaitCancellation() } finally { released = true }
            }
        }
        val session = HearthPipeline(engines, this).start(PipelineRequest(PipelineInput.Text("hello"),
            PipelineConfig(translation = EngineSelection(remote.id))))
        started.await()
        session.cancel()
        assertTrue(released)
        assertEquals(PipelineStatus.CANCELLED, session.state.value.status)
    }
}
