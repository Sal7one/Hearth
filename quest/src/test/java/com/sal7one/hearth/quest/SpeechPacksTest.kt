package com.sal7one.hearth.quest

import com.sal7one.common_jni.model.ModelIntegrityException
import com.sal7one.common_jni.speech.SpeechBackend
import com.sal7one.common_jni.speech.SpeechModelPackage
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
        assertEquals(3, choices.size)
        for (choice in choices) {
            val profile = checkNotNull(choice.profile)
            assertEquals(profile.id, choice.pack.id)
            assertTrue(profile.acceptsSource("en"))
            assertTrue("en" in choice.pack.languages)
            assertTrue(profile.capabilities.configurableThreads)
            assertEquals(if (choice == HeadsetSpeech.Nano) SpeechBackend.COHERE_V2 else SpeechBackend.PARAKEET,
                profile.backend)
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
        for (choice in choices) {
            val pack = choice.pack
            File(input, pack.filename).inputStream().use { SpeechPacks.install(folder.root, pack, it) {} }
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
}
