package com.sal7one.hearth.desktop.runtime

import com.sal7one.hearth.core.CredentialResolver
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.HearthPipeline
import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.PipelineInput
import com.sal7one.hearth.core.PipelineRequest
import com.sal7one.hearth.core.PipelineStatus
import com.sal7one.hearth.core.SpeechSegment
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopCohereTest {
    @Test fun onlySpeakerModeDecodesTheTagAndPreservesUnicode() {
        val record = "16000\n[S8] مرحبا\nhello".toByteArray()
        val event = DesktopCohere.decode(record, true, 0, 8000, 16000, "ar")
        assertEquals(SpeechSegment("speech-0", "مرحبا\nhello", true, 500, 1000, "ar", 8), event)
        assertEquals("[S8] مرحبا\nhello", DesktopCohere.decode(record, false, 0, 0, 16000, "ar")?.text)
        for (invalid in listOf("16001\n[S1] ahead", "50\n[S2] late", "16000\n[S9] invalid", "16000\nuntagged")) {
            assertFailsWith<IllegalStateException> { DesktopCohere.decode(invalid.toByteArray(), true, 1, 8000, 16000, "en") }
        }
    }

    /** Explicit local opt-in. Reads the three pinned GGUFs and a test WAV, with no network or playback. */
    @Test fun realModelsThroughTheDesktopBridge() = runBlocking<Unit> {
        val root = System.getenv("HEARTH_COHERE_ROOT")
        assumeTrue("Provide HEARTH_COHERE_ROOT and HEARTH_COHERE_WAV for the local model smoke test", !root.isNullOrBlank())
        val input = PipelineInput.AudioFile(requireNotNull(System.getenv("HEARTH_COHERE_WAV")))
        val output = Files.createTempDirectory("cohere-test")
        try {
            DesktopEngines(CredentialResolver { error("Local speech requested a credential") }, output).use { engines ->
                val descriptor = engines.capabilities().single { it.id == DesktopCohere.ENGINE_ID }
                assertTrue(descriptor.available, descriptor.unavailableReason)
                for (id in listOf(DesktopCohere.NANO, DesktopCohere.FULL, DesktopCohere.SPEAKERS)) {
                    val path = if (id == DesktopCohere.SPEAKERS) Path.of(root) else Path.of(root, "$id-Q4_K_M.gguf")
                    val selection = EngineSelection(DesktopCohere.ENGINE_ID, id, path.toString())
                    val events = mutableListOf<SpeechSegment>()
                    engines.recognize(input, selection, "en") { events.add(it) }
                    assertTrue(events.isNotEmpty())
                    assertTrue(events.all { it.final && it.text.isNotBlank() && it.language == "en" })
                    assertTrue(events.all { (it.speaker != null) == (id == DesktopCohere.SPEAKERS) })
                    assertTrue(events.zipWithNext().all { (a, b) -> a.endMs <= b.startMs && a.id != b.id })
                }
                // Optional upstream 92-second mix. Check what a desktop user actually sees.
                System.getenv("HEARTH_COHERE_MIX")?.let { mix ->
                    val route = EngineSelection(DesktopCohere.ENGINE_ID, DesktopCohere.SPEAKERS, root)
                    val config = PipelineConfig(speech = route, sourceLanguage = "en")
                    val job = HearthPipeline(engines, this).start(PipelineRequest(PipelineInput.AudioFile(mix), config))
                    val state = job.state.first { it.terminal }
                    assertEquals(PipelineStatus.COMPLETED, state.status, state.error)
                    assertTrue(state.segments.all { it.final && it.original.startsWith("[S") })
                    assertEquals((1..8).map { "[S$it]" }.toSet(), state.segments.map { it.original.take(4) }.toSet())
                    assertEquals(state.segments.size, state.segments.distinctBy { it.id }.size)
                }
            }
        } finally {
            output.toFile().deleteRecursively()
        }
    }
}
