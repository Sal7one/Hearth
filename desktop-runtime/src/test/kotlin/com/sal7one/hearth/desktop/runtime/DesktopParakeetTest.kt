package com.sal7one.hearth.desktop.runtime

import com.sal7one.hearth.core.CredentialResolver
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineInput
import com.sal7one.hearth.core.SpeechSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.*

class DesktopParakeetTest {
    private val small = EngineSelection("parakeet-local", "parakeet-tdt-ctc-110m")

    @Test fun routesRejectUnrelatedWeightsLanguageAndGpuOptions() = runBlocking<Unit> {
        assertEquals("en", DesktopParakeet.language(small, "auto"))
        assertEquals("en", DesktopParakeet.language(small, "en"))
        assertFailsWith<IllegalArgumentException> { DesktopParakeet.language(small, "es") }
        assertFailsWith<IllegalArgumentException> {
            DesktopParakeet.acceleration(small.copy(options = mapOf("acceleration" to "cuda")))
        }
        assertFailsWith<IllegalArgumentException> {
            DesktopParakeet.verifiedModel(small.copy(modelId = DesktopCohere.NANO_Q8))
        }
        assertFailsWith<IllegalArgumentException> {
            DesktopParakeet.verifiedModel(small.copy(engineId = DesktopCohere.ENGINE_ID))
        }
        val wrong = small.copy(options = mapOf("sha256" to "0".repeat(64)))
        assertContains(assertFailsWith<IllegalArgumentException> {
            DesktopParakeet.verifiedModel(wrong)
        }.message.orEmpty(), "checksum")
        val tiny = Files.createTempFile("parakeet-test", ".gguf")
        try {
            val selection = small.copy(modelPath = tiny.toString())
            assertContains(assertFailsWith<IllegalArgumentException> {
                DesktopParakeet.session(selection, "en", 4)
            }.message.orEmpty(), "110m")
        } finally { Files.delete(tiny) }
    }

    @Test fun vulkanFailureReplaysOnlyTheCurrentWindowAndKeepsCpuLoaded() = runBlocking<Unit> {
        val calls = mutableListOf<String>()
        val session = DesktopParakeet.Session("vulkan") { device ->
            calls += "open $device"
            object : DesktopWindowedDecoder {
                override val executionInfo = device
                override fun transcribe(pcm: FloatArray): String {
                    calls += "$device ${pcm.single()}"
                    if (device == "vulkan") error("device lost")
                    return "text"
                }
                override fun close() { calls += "close $device" }
                override fun cancel() { error("Unexpected cancellation") }
            }
        }
        session.use {
            it.prepare()
            assertEquals("text", it.transcribe(floatArrayOf(0.5f)))
            assertEquals("device lost", it.fallbackReason)
            assertEquals("cpu", it.executionInfo)
            assertEquals("text", it.transcribe(floatArrayOf(0.25f)))
        }
        assertEquals(listOf("open vulkan", "vulkan 0.5", "close vulkan", "open cpu", "cpu 0.5", "cpu 0.25", "close cpu"), calls)
    }

    @Test fun noRetryOnCancellationAndBothErrorsSurviveWhenCpuAlsoFails() = runBlocking<Unit> {
        val cancelled = mutableListOf<String>()
        assertFailsWith<CancellationException> {
            DesktopParakeet.Session("vulkan") { cancelled += it; throw CancellationException("stop") }.prepare()
        }
        assertEquals(listOf("vulkan"), cancelled)
        val error = assertFailsWith<IllegalStateException> {
            DesktopParakeet.Session("vulkan") {
                if (it == "vulkan") throw UnsatisfiedLinkError("driver missing")
                error("CPU failed")
            }.prepare()
        }
        assertEquals("CPU failed", error.message)
        // Coroutine stack trace recovery can wrap the original exception in debug builds.
        val suppressed = generateSequence<Throwable>(error) { it.cause }
            .flatMap { it.suppressed.asSequence() }.filterIsInstance<UnsatisfiedLinkError>()
        assertEquals(listOf("driver missing"), suppressed.map { it.message }.toList())
    }

    /** Optional local model test. No downloads, audio devices, or credentials. */
    @Test fun realSpeechThroughDesktopRuntime() = runBlocking<Unit> {
        val models = mapOf(
            small.modelId to "HEARTH_PARAKEET_110M",
            "parakeet-unified-en-0.6b" to "HEARTH_PARAKEET_UNIFIED",
            DesktopCohere.NANO_Q8 to "HEARTH_COHERE_NANO_Q8",
        ).mapValues { System.getenv(it.value) }.filterValues { !it.isNullOrBlank() }
        assumeTrue("Set a Parakeet or Cohere Q8 model and HEARTH_SMOKE_WAV", models.isNotEmpty())
        val wav = requireNotNull(System.getenv("HEARTH_SMOKE_WAV"))
        val requireVulkan = System.getenv("HEARTH_PARAKEET_VULKAN") == "1"
        val root = Files.createTempDirectory("hearth-parakeet-smoke")
        try {
            DesktopEngines(CredentialResolver { error("Local speech requested credentials") }, root).use { engines ->
                val descriptors = engines.capabilities()
                for ((id, path) in models) {
                    val route = if (id == DesktopCohere.NANO_Q8) DesktopCohere.ENGINE_ID else small.engineId
                    val descriptor = descriptors.single { it.id == route }
                    assertTrue(descriptor.available, descriptor.unavailableReason)
                    val selection = EngineSelection(route, id, requireNotNull(path), options = mapOf("threads" to "4"))
                    val segments = mutableListOf<SpeechSegment>()
                    engines.recognize(PipelineInput.AudioFile(wav), selection, "en") { segments += it }
                    assertTrue(segments.isNotEmpty() && segments.all { it.language == "en" && it.final && it.text.isNotBlank() })
                    assertEquals(segments.size, segments.distinctBy { it.id }.size)
                    println("PARAKEET_SMOKE model=$id device=cpu finals=${segments.size}")
                    if (requireVulkan) {
                        assertContains(descriptor.acceleration, "vulkan")
                        val gpu = selection.copy(options = selection.options + ("acceleration" to "vulkan"))
                        DesktopParakeet.session(gpu, "en", 4).use { session ->
                            session.prepare()
                            val windows = DesktopSpeechWindows(false, 15000)
                            val texts = mutableListOf<String>()
                            suspend fun recognize(window: DesktopSpeechWindow) {
                                val buffer = ByteBuffer.wrap(window.bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                val text = session.transcribe(FloatArray(buffer.remaining()) { buffer.get() / 32768f })
                                if (text.isNotBlank()) texts += text
                            }
                            DesktopAudioFiles.frames(wav).collect { windows.push(it, ::recognize) }
                            windows.finish(::recognize)
                            assertNull(session.fallbackReason)
                            assertContains(session.executionInfo, "vulkan")
                            assertTrue(texts.isNotEmpty())
                            println("PARAKEET_SMOKE model=$id execution=${session.executionInfo} sameAsCpu=${texts == segments.map { it.text }}")
                        }
                    }
                }
            }
        } finally { root.toFile().deleteRecursively() }
    }
}
