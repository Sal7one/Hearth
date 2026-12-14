package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.CredentialResolver
import com.sal7one.hearth.core.HearthPipeline
import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.PipelineRequest
import com.sal7one.hearth.core.PipelineService
import com.sal7one.hearth.core.PipelineSession
import com.sal7one.hearth.desktop.data.DesktopModelLibrary
import com.sal7one.hearth.desktop.runtime.DesktopEngines
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Generated subtitle crops only. No display capture, download or provider access. */
class DesktopLiveCaptionReplayTest {
    private fun frame(text: String, tone: Int) = BufferedImage(960, 112, BufferedImage.TYPE_INT_RGB).apply {
        val graphics = createGraphics()
        try {
            graphics.color = Color(tone, tone, tone)
            graphics.fillRect(0, 0, width, height)
            graphics.font = Font(Font.SANS_SERIF, Font.BOLD, 44)
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            graphics.color = Color.WHITE
            graphics.drawString(text, (width - graphics.fontMetrics.stringWidth(text)) / 2, 72)
        } finally {
            graphics.dispose()
        }
    }

    @Test fun translateChangingSubtitlesOverMotionAndReuseTheRepeatedLine() {
        val models = System.getenv("HEARTH_SCREEN_FIXTURES")
        assumeTrue("Set HEARTH_SCREEN_FIXTURES for the local Paddle and CT2 models", !models.isNullOrBlank())
        val work = Files.createTempDirectory("hearth-screen-replay")
        val frames = listOf("Wait for the signal.", "Tickets are available.", "Check the time.").map { text ->
            listOf(frame(text, 55), frame(text, 105))
        }
        try {
            runBlocking {
                val library = DesktopModelLibrary(work)
                for (id in listOf("ct2-quickmt-en-ar", "ct2-jisr-50m-en-ar-int8")) {
                    val route = library.verify(id, Path.of(models, id))
                    val config = PipelineConfig(translation = route, sourceLanguage = "en", targetLanguage = "ar")
                    DesktopEngines(CredentialResolver { error("Offline replay") }, work).use { engines ->
                        val local = HearthPipeline(engines, this)
                        assertTrue(local.capabilities().any { it.id == route.engineId && it.available })
                        var calls = 0
                        val pipeline = object : PipelineService by local {
                            override fun start(request: PipelineRequest): PipelineSession {
                                calls++
                                return local.start(request)
                            }
                        }
                        val reader = DesktopReadingController(pipeline, MutableStateFlow(config), this,
                            prepareLiveTranslation = engines::prepareCaptionTranslation)
                        val watcher = DesktopScreenReadingController(reader, this, { error("No screen access") })
                        var current = 0
                        var sample = 0
                        try {
                            val start = System.nanoTime()
                            watcher.startSource("Generated subtitles", Path.of(models, "paddle-latin"), true,
                                "paddle-latin", "en", { frames[current][sample++ % 2] }, {})
                            val seen = mutableListOf<String>()
                            for ((step, index) in listOf(0, 1, 2, 0).withIndex()) {
                                val began = if (step == 0) start else System.nanoTime()
                                current = index
                                val expected = listOf("signal", "tickets", "time")[index]
                                val shown = withTimeout(30_000) {
                                    watcher.state.first { state ->
                                        state.error != null || state.overlayReady &&
                                            state.presented?.text?.singleOrNull()?.text?.contains(expected, ignoreCase = true) == true
                                    }
                                }
                                check(shown.error == null) { shown.error.orEmpty() }
                                val output = checkNotNull(shown.presented).translations.values.single()
                                assertTrue(output.any { it in 'ا'..'ي' })
                                seen += output
                                val elapsed = (System.nanoTime() - began) / 1_000_000
                                println("screen-replay $id step=$step visibleMs=$elapsed calls=$calls")
                            }
                            assertEquals(3, calls)
                            assertEquals(3, seen.distinct().size)
                            assertEquals(seen.first(), seen.last())
                        } finally {
                            watcher.close()
                            reader.close()
                        }
                    }
                }
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }
}
