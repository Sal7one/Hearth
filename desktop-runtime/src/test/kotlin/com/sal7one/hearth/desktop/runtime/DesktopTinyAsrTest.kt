package com.sal7one.hearth.desktop.runtime

import com.sal7one.hearth.core.CredentialResolver
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineInput
import com.sal7one.hearth.core.SpeechSegment
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopTinyAsrTest {
    @Test fun liveDraftAndWithdrawalHaveOneIdAndOnlyFinalSpeechReachesFiles() {
        fun decode(record: String, live: Boolean = true) =
            DesktopTinyAsr.decode(record.encodeToByteArray(), 7, 160, 1600, "zh-hans", live)
        val draft = assertNotNull(decode("P640\n你好"))
        assertEquals(SpeechSegment("speech-7", "你好", false, 10, 40, "zh-hans"), draft)
        assertEquals(draft.copy(text = "", final = true, endMs = 100), decode("1600\n"))
        assertNull(decode("P640\n你好", false))
        assertNull(decode("1600\n", false))
        assertEquals(draft.copy(final = true), decode("640\n你好", false))
        assertFailsWith<IllegalStateException> { decode("P159\n你好") }
        assertFailsWith<IllegalStateException> { decode("1601\n你好") }
    }

    @Test fun invalidSelectionNeverStartsNativeInference() = runBlocking<Unit> {
        val directory = Files.createTempDirectory("hearth-tinyasr-missing-")
        try {
            val selection = EngineSelection("tinyasr-local", "tinyasr-en-es-it-pt", directory.toString())
            suspend fun run(language: String) = DesktopTinyAsr.recognize(selection, language, 1, false, emptyFlow()) {}
            for (language in listOf("auto", "ru")) {
                assertContains(assertFailsWith<IllegalArgumentException> { run(language) }.message.orEmpty(), "spoken language")
            }
            assertContains(assertFailsWith<IllegalArgumentException> { run("es") }.message.orEmpty(), "en-es-it-pt.tzf.gz")
        } finally { Files.delete(directory) }
    }

    /** Opt-in smoke. The model directory must contain the four pinned packs and their shared Silero VAD. */
    @Test fun nativeFileAndStreamingSpeech() = runBlocking<Unit> {
        val root = System.getenv("HEARTH_TINYASR_MODELS")
        assumeTrue("Set HEARTH_TINYASR_MODELS to run the native smoke", !root.isNullOrBlank())
        val audio = Path.of("../app/src/main/assets/benchmark/audio").toRealPath()
        val directory = Files.createTempDirectory("hearth-tinyasr-smoke-")
        try {
            DesktopEngines(CredentialResolver { error("Unexpected network credentials") }, directory).use { engines ->
                for ((language, pack) in mapOf("en" to "en-es-it-pt", "ru" to "en-ru-uk", "zh-hans" to "zh", "ar" to "ar")) {
                    val path = audio.resolve(language.substringBefore('-')).resolve("1897.wav").toString()
                    val selection = EngineSelection("tinyasr-local", "tinyasr-$pack", requireNotNull(root))
                    val file = mutableListOf<SpeechSegment>()
                    val live = mutableListOf<SpeechSegment>()
                    engines.recognize(PipelineInput.AudioFile(path), selection, language) { file += it }
                    engines.recognize(PipelineInput.AudioStream(DesktopAudioFiles.frames(path)), selection, language) { live += it }
                    val text = file.joinToString(" ") { it.text }
                    println("TINYASR_SMOKE language=$language drafts=" + live.count { !it.final } + " text=$text")
                    assertTrue(file.isNotEmpty() && file.all { it.final && it.language == language && it.text.isNotBlank() })
                    assertEquals(file.size, file.distinctBy { it.id }.size)
                    assertTrue(live.any { !it.final })
                    assertTrue(live.groupBy { it.id }.values.all { it.last().final })
                    assertEquals(file, live.filter { it.final && it.text.isNotBlank() })
                    when (language) {
                        "en" -> assertContains(text.lowercase(), "atlantic ocean")
                        "ru" -> assertTrue(text.any { it in '\u0400'..'\u04ff' })
                        "zh-hans" -> assertTrue(text.any { it in '\u4e00'..'\u9fff' })
                        "ar" -> assertTrue(text.any { it in '\u0600'..'\u06ff' })
                    }
                }
            }
        } finally { directory.toFile().deleteRecursively() }
    }
}
