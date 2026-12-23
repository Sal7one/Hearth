package com.sal7one.transiber.models

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.transiber.caption.CaptionEngineChoice
import com.sal7one.transiber.caption.speechBackend
import com.sal7one.transiber.downloads.DownloadSpec
import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class ModelSourcesTest {
    @Test fun everySupportedNativeProfileHasSourcesAndAnHonestInstallPath() {
        val sources = CaptionEngineChoice.entries.filter { it.speechBackend != null }.flatMap(ModelSources::speech)
        assertEquals(SpeechProfile.entries.map { it.id }.toSet(), sources.map { SpeechArtifactCatalog.find(it.id)?.profile?.id ?: it.id }.toSet())
        sources.forEach { source ->
            assertEquals("https", URI(source.publisher).scheme)
            assertEquals("https", URI(source.files).scheme)
            source.download?.let { url ->
                DownloadSpec.parse(url, url.substringAfterLast('/'))
                assertTrue(source.installation.contains("automatically"))
                assertFalse(source.installation.contains("hearth-speech.json"))
                val artifact = SpeechDownloads.find(source.id)!!
                assertEquals(url, artifact.url)
                assertEquals(artifact.bytes, source.downloadBytes)
                assertEquals(SpeechArtifactCatalog.find(source.id)!!.filesUrl, source.files)
                assertTrue(artifact.bytes > 0)
                assertTrue(artifact.sha256.matches(Regex("[0-9a-f]{64}")))
            }
        }
    }
    @Test fun cohereV2GuidanceNamesDefaultCpuAndVulkan() {
        val sources = ModelSources.speech(CaptionEngineChoice.COHERE_V2)
        assertTrue(sources.isNotEmpty())
        assertTrue(sources.all { "CPU (default)" in it.installation && "Vulkan" in it.installation })
    }

    @Test fun cohereV2ExposesBothQ5Artifacts() {
        val sources = ModelSources.speech(CaptionEngineChoice.COHERE_V2)
        assertTrue(sources.isNotEmpty())
        val q5 = sources.single { it.id == "cohere-transcribe-2.0-q5_k_m" }
        assertTrue(q5.label.endsWith("Q5_K_M"))
        assertEquals(1_660_023_168L, q5.downloadBytes)
        assertEquals("cohere-transcribe-2.0-q5_k_m", SpeechArtifactCatalog.find(q5.id)!!.id)
        assertEquals(SpeechProfile.COHERE_TRANSCRIBE_2, SpeechDownloads.find(q5.id)!!.profile)
    }

    @Test fun audarSourceNamesTheCompleteSetWithoutPretendingItIsOneDownload() {
        val source = ModelSources.speech(CaptionEngineChoice.AUDAR).single()
        val artifact = checkNotNull(SpeechArtifactCatalog.find(source.id))
        assertEquals(SpeechArtifactKind.COMPONENTS, artifact.kind)
        assertNull(source.download)
        assertNull(source.downloadBytes)
        assertTrue(source.installation.contains("both required"))
        assertTrue(source.files.endsWith(artifact.sourceRevision))
        assertEquals(2, artifact.components!!.parts.size)
    }
    @Test fun unverifiedQwen17AndCloudNeverPretendToBeReadyDownloads() {
        assertNull(ModelSources.speech(CaptionEngineChoice.QWEN).single { it.id == "qwen3-asr-1.7b" }.download)
        assertTrue(ModelSources.speech(CaptionEngineChoice.CLOUD).isEmpty())
        assertTrue(ModelSources.speech(CaptionEngineChoice.WHISPER).single().installation.contains(".bin"))
        assertTrue(ModelSources.marian.installation.contains("English → Arabic"))
    }

    @Test fun phonon25HasItsOwnActualCoverageAndPinnedSourceWithoutReplacingEnglishPhonon2() {
        val sources = ModelSources.speech(CaptionEngineChoice.PHONON)
        val old = sources.single { it.id == SpeechProfile.PHONON_2.id }
        val modern = sources.single { it.id == SpeechProfile.PHONON_2_5.id }
        assertTrue(old.installation.contains("English utterance windows"))
        assertTrue(modern.installation.contains("25 European languages"))
        assertTrue(modern.installation.contains("Arabic and Chinese speech are not supported"))
        assertEquals("https://huggingface.co/FermionResearch/Phonon-2.5", modern.publisher)
        if (SpeechArtifactCatalog.find(modern.id) == null) {
            assertNull("Until a runtime export is pinned, the source card must remain import-only", modern.download)
            assertNull(modern.downloadBytes)
            assertTrue(modern.files.endsWith("96dad4f3b5b784b1aa595213ea7481bf8a7addcd"))
        } else {
            val artifact = checkNotNull(SpeechArtifactCatalog.find(modern.id))
            assertEquals(SpeechProfile.PHONON_2_5.capabilities.sourceLanguages, artifact.languages)
            assertEquals("96dad4f3b5b784b1aa595213ea7481bf8a7addcd", artifact.sourceRevision)
            assertEquals("CC-BY-4.0", artifact.license)
        }
    }

    @Test fun voskSourcesSeparatePinnedAutomaticInstallsFromCustomFolderImports() {
        val sources = ModelSources.speech(CaptionEngineChoice.VOSK)
        val downloadable = sources.filter { it.download != null }
        assertEquals(VoskDownloads.all.map { it.id }.toSet(), downloadable.map { it.id }.toSet())
        downloadable.forEach { source ->
            val artifact = checkNotNull(VoskDownloads.find(source.id)).artifact
            assertEquals(artifact.url, source.download)
            assertEquals(artifact.bytes, source.downloadBytes)
            assertTrue(source.installation.contains("automatically"))
        }
        val custom = sources.single { it.id == "vosk" }
        assertNull(custom.download)
        assertTrue(custom.installation.contains("extracted folders"))
    }

    @Test fun whisperArtifactsArePinnedAndGroupedByCheckpointAndQuant() {
        val artifacts = SpeechArtifactCatalog.all.filter { it.kind == SpeechArtifactKind.WHISPER }
        assertEquals(27, artifacts.size)
        assertEquals(27, artifacts.map { it.id }.distinct().size)
        assertEquals(setOf("tiny", "tiny.en", "base", "base.en", "small", "small.en", "medium", "medium.en", "large-v3-turbo"),
            artifacts.map { it.checkpoint }.toSet())
        artifacts.forEach {
            assertTrue(it.url.contains("/${WhisperDownloads.REVISION}/"))
            assertTrue(it.bytes > 0)
            assertTrue(it.sha256.matches(Regex("[a-f0-9]{64}")))
            assertTrue(it.publisherUrl.startsWith("https://"))
        }
        assertTrue(artifacts.filter { it.checkpoint.endsWith(".en") }.all { it.languages == setOf("en") })
    }
}
