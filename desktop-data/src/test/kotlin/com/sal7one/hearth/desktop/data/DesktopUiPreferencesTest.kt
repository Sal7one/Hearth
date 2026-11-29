package com.sal7one.hearth.desktop.data

import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.vision.OcrRect
import com.sal7one.hearth.core.vision.RelativeReadingArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopUiPreferencesTest {
    @Test fun refusingAnOverCapacityCropPreservesExistingInputs() {
        val crop = assertNotNull(RelativeReadingArea.fromFractions(.1f, .5f, .8f, .9f))
        var crops = DesktopObsCrops.decode(null)
        repeat(13) { index -> crops = crops.withArea(4455, "Video $index", crop) }
        assertEquals(crop, DesktopObsCrops.decode(crops.encode()).area(4455, "Video 0"))

        val longInput = "Main " + "a".repeat(2200)
        val existing = crops.withArea(4455, longInput, crop)
        assertFailsWith<IllegalArgumentException> { existing.withArea(4455, "New " + "b".repeat(2200), crop) }
        assertEquals(crop, DesktopObsCrops.decode(existing.encode()).area(4455, longInput))
    }

    @Test fun obsCropsStayScopedToThePortAndInputAcrossReopen() = runBlocking<Unit> {
        val directory = Files.createTempDirectory("hearth-obs-crops-")
        val left = assertNotNull(RelativeReadingArea.fromPixels(OcrRect(100, 300, 280, 80), 640, 400))
        val right = assertNotNull(RelativeReadingArea.fromPixels(OcrRect(330, 200, 280, 170), 640, 400))
        val input = "Capture ｜字幕 \"Main\""
        val initial = DesktopObsCrops.decode(null).withArea(4455, input, left)
            .withArea(4456, input, right).withArea(4455, "Game window", right)
        try {
            DesktopSettingsStore(directory).let { store ->
                try {
                    store.saveUi(mapOf(DesktopObsCrops.KEY to initial.encode(), "screen" to "reading"))
                } finally { store.closeAndJoin() }
            }
            DesktopSettingsStore(directory).let { store ->
                try {
                    store.load()
                    val restored = DesktopObsCrops.decode(store.ui.value[DesktopObsCrops.KEY])
                    assertEquals(left, restored.area(4455, input))
                    assertEquals(right, restored.area(4456, input))
                    val cleared = restored.withArea(4455, input, null)
                    assertNull(cleared.area(4455, input))
                    assertEquals(right, cleared.area(4455, "Game window"))
                    assertEquals("reading", store.ui.value["screen"])
                } finally { store.closeAndJoin() }
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun speechWindowUsesTheRuntimeBoundsAndSurvivesPortableSetup() = runBlocking<Unit> {
        val directory = Files.createTempDirectory("hearth-speech-window-")
        val store = DesktopSettingsStore(directory)
        try {
            for (window in listOf(1_000, 2_000, 4_000, 12_000, 30_000)) {
                val config = PipelineConfig(speech = EngineSelection("whisper-local", options = mapOf("windowMs" to "$window")))
                store.save(config)
                assertEquals("$window", store.load().speech?.options?.get("windowMs"))
                assertEquals("$window", SetupCodec.decode(SetupCodec.encode(config), portable = true).speech?.options?.get("windowMs"))
            }
            for (window in listOf("999", "30001", "invalid", "2147483648")) {
                assertFailsWith<IllegalArgumentException> {
                    SetupCodec.encode(PipelineConfig(speech = EngineSelection("whisper-local", options = mapOf("windowMs" to window))))
                }
            }
        } finally { store.closeAndJoin(); directory.toFile().deleteRecursively() }
    }

    @Test fun independentUiPatchesSurviveNavigationAndReopening() = runBlocking<Unit> {
        val directory = Files.createTempDirectory("hearth-ui-patches-")
        try {
            DesktopSettingsStore(directory).let { store ->
                try {
                    store.saveUi(mapOf("overlay-pending" to "false", "overlay-visible" to "true"))
                    store.saveUi(mapOf("palette" to "INK", "model-stage" to "STT", "model-hardware" to "available-gpu"))
                    store.saveUi(mapOf("screen" to "captions"))
                    // An explicit empty selection resets that preference, preserving all others.
                    store.saveUi(mapOf("model-stage" to ""))
                } finally { store.closeAndJoin() }
            }
            DesktopSettingsStore(directory).let { store ->
                try {
                    store.load()
                    assertEquals(mapOf("overlay-pending" to "false", "overlay-visible" to "true",
                        "palette" to "INK", "model-stage" to "", "model-hardware" to "available-gpu", "screen" to "captions"), store.ui.value)
                } finally { store.closeAndJoin() }
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun concurrentPatchesMergeAndCombinedLimitRemainsAtomic() = runBlocking<Unit> {
        val directory = Files.createTempDirectory("hearth-ui-concurrent-")
        val store = DesktopSettingsStore(directory)
        try {
            coroutineScope {
                repeat(64) { index -> launch(Dispatchers.Default) { store.saveUi(mapOf("setting-$index" to "$index")) } }
            }
            assertFailsWith<IllegalArgumentException> { store.saveUi(mapOf("overflow" to "value")) }
            store.load()
            assertEquals((0 until 64).associate { "setting-$it" to "$it" }, store.ui.value)
        } finally { store.closeAndJoin(); directory.toFile().deleteRecursively() }
    }
}
