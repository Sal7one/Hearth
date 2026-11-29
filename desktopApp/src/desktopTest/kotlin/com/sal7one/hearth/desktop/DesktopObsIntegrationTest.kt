package com.sal7one.hearth.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import com.sal7one.hearth.core.PipelineSnapshot
import com.sal7one.hearth.core.PipelineStatus
import com.sal7one.hearth.core.vision.OcrRect
import com.sal7one.hearth.core.vision.RelativeReadingArea
import com.sal7one.hearth.desktop.ui.screens.integrations.*
import com.sal7one.hearth.desktop.ui.screens.reading.ObsCropPreview
import com.sal7one.hearth.desktop.ui.theme.HearthTheme
import org.jetbrains.skia.EncodedImageFormat
import java.nio.file.Files
import java.nio.file.Path
import java.awt.Color
import java.awt.image.BufferedImage
import kotlin.test.*

/** Headless content only: no OBS process, display, provider or audio session is opened. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopObsIntegrationTest {
    @Test fun previewCropUsesTheWholeDragInsideALetterboxedObsFrame() {
        val frame = BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB).apply {
            val canvas = createGraphics()
            try {
                canvas.color = Color(42, 66, 69)
                canvas.fillRect(0, 0, width, height)
                canvas.color = Color(229, 240, 224)
                canvas.drawString("THE NEXT STATION", 270, 280)
            } finally { canvas.dispose() }
        }
        val directory = Path.of("build/reading-visual-qa")
        Files.createDirectories(directory)
        for ((width, height) in listOf(390 to 219, 1440 to 400)) {
            val selected = mutableStateOf<RelativeReadingArea?>(null)
            val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
                HearthTheme {
                    ObsCropPreview(frame, selected.value?.pixels(frame.width, frame.height), selecting = true) {
                        selected.value = it
                    }
                }
            }
            try {
                repeat(3) { scene.render(System.nanoTime()).close() }
                val scale = minOf(width / 640f, height / 360f)
                fun point(x: Float, y: Float) = Offset((width - 640 * scale) / 2 + x * scale,
                    (height - 360 * scale) / 2 + y * scale)
                fun touch(type: PointerEventType, x: Float, y: Float) =
                    scene.sendPointerEvent(type, point(x, y), type = PointerType.Touch)
                touch(PointerEventType.Press, 100.5f, 240.5f)
                touch(PointerEventType.Move, 215.5f, 270.5f)
                touch(PointerEventType.Move, 540.5f, 319.5f)
                touch(PointerEventType.Release, 540.5f, 319.5f)
                assertEquals(OcrRect(100, 240, 441, 80), selected.value?.pixels(frame.width, frame.height))
                scene.render(System.nanoTime()).use { screenshot ->
                    checkNotNull(screenshot.encodeToData(EncodedImageFormat.PNG)).use { png ->
                        Files.write(directory.resolve("obs-crop-$width.png"), png.bytes)
                    }
                }
            } finally { scene.close() }
        }
    }

    @Test fun connectionReadinessNeverPretendsCaptionsOrObsAreConnected() {
        val connected = integrationsState(DesktopUiState(integration = IntegrationView("http://127.0.0.1:12345", "$URL#private", "$URL/regions/#regions")))
        assertTrue(connected.running)
        assertEquals("No active captions", connected.captionStatus)
        assertTrue(connected.captionDetail.contains("Open Captions"))
        assertFalse(connected.captionStatus.contains("shared", ignoreCase = true))
        val audio = integrationsState(DesktopUiState(integration = IntegrationView("http://127.0.0.1:12345", "$URL#private", "$URL/regions/#regions"),
            input = WorkspaceInput.SYSTEM_AUDIO, snapshot = PipelineSnapshot("audio", PipelineStatus.RUNNING)))
        assertEquals("Audio session running", audio.captionStatus)
        val text = integrationsState(DesktopUiState(input = WorkspaceInput.TEXT, snapshot = PipelineSnapshot("text", PipelineStatus.RUNNING)))
        assertEquals("Text session running", text.captionStatus)
        val failed = integrationsState(DesktopUiState(snapshot = PipelineSnapshot("error", PipelineStatus.FAILED, error = "Native speech failed")))
        assertEquals("Last session failed", failed.captionStatus); assertEquals("Native speech failed", failed.captionDetail)
        val retrying = integrationsState(DesktopUiState(starting = true, snapshot = PipelineSnapshot("error", PipelineStatus.FAILED, error = "Old failure")))
        assertEquals("Starting a session…", retrying.captionStatus); assertFalse(retrying.captionDetail.contains("Old failure"))
    }

    @Test fun displayedObsLinkConcealsReadOnlySecretAndNeverOffersStaleStoppedAddress() {
        val active = IntegrationsState(running = true, overlayUrl = "$URL#readonly-private-secret")
        assertEquals("$URL#…", active.overlayUrlDisplay)
        assertFalse(active.overlayUrlDisplay.contains("readonly-private-secret"))
        assertFalse(active.copy(running = false).overlayUrlDisplay.contains("127.0.0.1"))
        assertFalse(active.copy(overlayUrl = "").overlayUrlDisplay.contains("#"))
    }

    @Test fun obsGuideAndGeneratedArtRenderAtCompactAndWideWidthsWithRealStates() {
        val active = IntegrationsState(running = true, baseUrl = "http://127.0.0.1:12345", overlayUrl = "$URL#private",
            captionStatus = "Audio session running", captionDetail = "Captions are being recognized from system audio.")
        val states = listOf("running" to active, "stopped" to IntegrationsState())
        val directory = System.getenv("HEARTH_OBS_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let(Path::of)
        directory?.let(Files::createDirectories)
        for ((name, state) in states) for (width in listOf(700, 1200)) for (dark in listOf(true, false)) {
            val scene = ImageComposeScene(width = width, height = 1500, density = Density(1f)) {
                HearthTheme(dark = dark) { OverlayIntegrationCard(state, IntegrationsActions()) }
            }
            try {
                repeat(3) { scene.render(System.nanoTime()).close() }
                val bytes = scene.render(System.nanoTime()).use { image ->
                    assertEquals(width, image.width); assertEquals(1500, image.height)
                    checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                }
                assertTrue(bytes.size > 10_000, "The actual OBS guide/art produced an empty or implausibly small render")
                directory?.resolve("obs-$name-$width-${if (dark) "dark" else "light"}.png")?.let { Files.write(it, bytes) }
            } finally { scene.close() }
        }
    }
    companion object { private const val URL = "http://127.0.0.1:12345/overlay/" }
}
