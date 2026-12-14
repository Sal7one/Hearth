package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.CredentialResolver
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.HearthPipeline
import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.PipelineEngines
import com.sal7one.hearth.core.PipelineInput
import com.sal7one.hearth.core.PipelineRequest
import com.sal7one.hearth.core.PipelineStatus
import com.sal7one.hearth.core.SpeechSegment
import com.sal7one.hearth.desktop.data.DesktopModelLibrary
import com.sal7one.hearth.desktop.runtime.DesktopEngines
import com.sal7one.hearth.desktop.ui.screens.presets.BuiltInPresets
import com.sal7one.hearth.desktop.ui.screens.presets.applyDesktopPreset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Offline, opt-in replay using the pinned preset models and the two FLEURS 1677 fixtures. */
class DesktopCaptionReplayTest {
    @Test fun compareFirstFinalToTranslation() {
        val models = System.getenv("HEARTH_CAPTION_FIXTURES")
        assumeTrue("Set HEARTH_CAPTION_FIXTURES to the model directories", !models.isNullOrBlank())
        val audio = Path.of(requireNotNull(System.getenv("HEARTH_CAPTION_AUDIO")))
        val work = Files.createTempDirectory("caption-replay")
        try {
            runBlocking {
                val library = DesktopModelLibrary(work)
                val presets = BuiltInPresets.forCatalog(library.catalog)
                val verified = mutableMapOf<String, EngineSelection>()
                for (pair in listOf("en-ar", "ar-en")) for (mode in listOf("balanced", "fast")) {
                    val preset = presets.single { it.id == "$mode-$pair" }
                    for (id in preset.stages.values) {
                        if (id in verified) continue
                        val card = library.find(id)
                        val root = Path.of(models, id)
                        val path = if (id == preset.speechId) root.resolve(card.artifacts.single().filename) else root
                        verified[id] = library.verify(id, path)
                    }
                    val wav = audio.resolve(preset.sourceLanguage).resolve("1677.wav")
                    var expected: Pair<String, String>? = null
                    // Alternate the order to reduce the impact of filesystem caching. Each run opens fresh handles.
                    for (early in listOf(false, true, true, false, false, true)) {
                        DesktopEngines(CredentialResolver { error("Offline replay") }, work).use { local ->
                            val config = applyDesktopPreset(PipelineConfig(), preset, local.capabilities(), library.catalog, verified::get)
                            val timed = TimedEngines(local, early)
                            val request = PipelineRequest(PipelineInput.AudioFile(wav.toString()), config)
                            val start = System.nanoTime()
                            val result = withTimeout(90_000) { HearthPipeline(timed, this).start(request).state.first { it.terminal } }
                            assertEquals(PipelineStatus.COMPLETED, result.status, result.error)
                            assertTrue(result.segments.isNotEmpty() && result.segments.all { it.final && !it.translation.isNullOrBlank() })
                            val english = if (pair == "en-ar") result.transcript else result.translatedText
                            val arabic = if (pair == "en-ar") result.translatedText else result.transcript
                            assertTrue(english.contains("insect", ignoreCase = true) && "حشر" in arabic)
                            val actual = result.transcript to result.translatedText
                            if (expected == null) expected = actual else assertEquals(expected, actual)
                            assertTrue(timed.firstFinal >= start && timed.firstTranslation > timed.firstFinal)
                            val gap = (timed.firstTranslation - timed.firstFinal) / 1_000_000
                            val total = (timed.firstTranslation - start) / 1_000_000
                            println("caption-replay $mode-$pair early=$early gapMs=$gap totalMs=$total")
                        }
                    }
                }
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private class TimedEngines(private val local: DesktopEngines, private val early: Boolean) : PipelineEngines by local {
        var firstFinal = 0L
        var firstTranslation = 0L

        override suspend fun prepareCaptionTranslation(selection: EngineSelection, sourceLanguage: String, targetLanguage: String) {
            if (early) local.prepareCaptionTranslation(selection, sourceLanguage, targetLanguage)
        }

        override suspend fun recognize(input: PipelineInput, selection: EngineSelection, sourceLanguage: String, emit: suspend (SpeechSegment) -> Unit) {
            local.recognize(input, selection, sourceLanguage) { segment ->
                if (segment.final && firstFinal == 0L) firstFinal = System.nanoTime()
                emit(segment)
            }
        }

        override suspend fun translate(text: String, selection: EngineSelection, sourceLanguage: String, targetLanguage: String): String =
            local.translate(text, selection, sourceLanguage, targetLanguage).also {
                if (firstTranslation == 0L) firstTranslation = System.nanoTime()
            }
    }
}
