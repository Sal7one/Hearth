package com.sal7one.hearth.quest

import com.sal7one.common_jni.model.ModelIntegrityException
import com.sal7one.common_jni.speech.SpeechBackend
import com.sal7one.common_jni.speech.SpeechAcceleration
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import java.io.File
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpeechPacksTest {
    @get:Rule val folder = TemporaryFolder()
    private val choices = HeadsetSpeech.entries.filter { it.profile != null }

    @Test fun eachChoiceHasAnEnglishAdapterAndPublisherPin() {
        assertEquals(4, choices.size)
        for (choice in choices) {
            val profile = checkNotNull(choice.profile)
            assertEquals(profile.id, choice.pack.id)
            assertTrue(profile.acceptsSource("en"))
            assertTrue("en" in choice.pack.languages)
            assertEquals("en", choice.options.sourceLanguage)
            assertEquals(SpeechAcceleration.CPU, choice.options.acceleration)
            assertEquals(when (choice) {
                HeadsetSpeech.Nano -> SpeechBackend.COHERE_V2
                HeadsetSpeech.Nemotron -> SpeechBackend.NEMOTRON_3_5
                else -> SpeechBackend.PARAKEET
            }, profile.backend)
            if (choice == HeadsetSpeech.Nemotron) {
                assertTrue(profile.capabilities.partialResults)
                assertNull(choice.options.numThreads)
                assertEquals(profile.capabilities.sourceLanguages, choice.pack.languages)
                assertNull(GgufSpeechCatalog.find(profile.id))
                assertEquals(741548352L, choice.pack.bytes)
                assertEquals("a5c435f294eea8f88ce68dd27b8c3bfea7f777cb2fbba04fcd30eaa555f429ae", choice.pack.sha256)
                assertEquals("nemotron-3.5-asr-streaming-0.6b.q8_0.gguf", choice.pack.filename)
            } else {
                assertTrue(profile.capabilities.configurableThreads)
                assertEquals(4, checkNotNull(choice.options.numThreads))
            }
        }
    }

    @Test fun invalidOrInterruptedImportsLeaveNoPublishedModelOrPartialFiles() {
        val model = HeadsetSpeech.Small.pack
        assertThrows(ModelIntegrityException::class.java) {
            SpeechPacks.install(folder.root, model, "GGUF".byteInputStream()) {}
        }
        assertNull(SpeechPacks.installed(folder.root, model))
        assertTrue(folder.root.listFiles()!!.isEmpty())
        assertThrows(ModelIntegrityException::class.java) {
            SpeechPacks.install(folder.root, model, "GGUF".byteInputStream()) { throw CancellationException() }
        }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun locallySuppliedPublisherFilesRoundTripThroughTheQuestInstaller() {
        val input = System.getenv("HEARTH_GGUF_SPEECH_MODELS")
        org.junit.Assume.assumeTrue("Set HEARTH_GGUF_SPEECH_MODELS to run real GGUF imports.", !input.isNullOrBlank())
        for (choice in choices.filterNot { it == HeadsetSpeech.Nemotron }) {
            verifyImport(choice, File(input, choice.pack.filename))
        }
    }

    @Test fun nemotronPublisherFileRoundTripsThroughTheQuestInstaller() {
        val input = System.getenv("HEARTH_NEMOTRON_GGUF")
        org.junit.Assume.assumeTrue("Set HEARTH_NEMOTRON_GGUF to the NVIDIA Q8 file.", !input.isNullOrBlank())
        verifyImport(HeadsetSpeech.Nemotron, File(checkNotNull(input)))
    }

    private fun verifyImport(choice: HeadsetSpeech, file: File) {
        val pack = choice.pack
        file.inputStream().use { SpeechPacks.install(folder.root, pack, it) {} }
        val installed = checkNotNull(SpeechPacks.installed(folder.root, pack))
        assertEquals(choice.profile, SpeechModelPackage.verify(installed).profile)
        val manifest = File(installed, SpeechModelPackage.MANIFEST)
        assertTrue(manifest.readText().contains(pack.sha256))
        assertTrue(manifest.readText().contains(pack.id))
        manifest.writeText("{}")
        assertNull(SpeechPacks.installed(folder.root, pack))
        SpeechPacks.remove(folder.root, pack)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}
