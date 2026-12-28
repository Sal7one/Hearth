package com.sal7one.transiber.models

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.transiber.caption.CaptionEngineChoice
import com.sal7one.transiber.caption.LocalSpeechModel
import com.sal7one.transiber.caption.SpeechAbiPolicy
import com.sal7one.transiber.downloads.DownloadAssets
import com.sal7one.transiber.settings.preferredSpeechVariant
import com.sal7one.transiber.settings.speechCheckpointGroups
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class GgufSpeechInstallTest {
    private val parakeet = listOf(SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN)
    private val profiles = parakeet + SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8

    @Test fun phoneCatalogExposesTheSamePinnedFileForDownloadAndOfflineImport() {
        assertEquals(parakeet.toSet(), SpeechArtifactCatalog.forEngine(CaptionEngineChoice.PARAKEET).map { it.profile }.toSet())
        for (profile in profiles) {
            val pin = checkNotNull(GgufSpeechCatalog.find(profile.id))
            val item = checkNotNull(SpeechArtifactCatalog.find(profile.id))
            val source = checkNotNull(item.publisher)
            val asset = checkNotNull(DownloadAssets.find(profile.id))
            assertEquals(profile, source.profile)
            assertEquals(setOf("arm64-v8a"), item.supportedAbis)
            assertTrue(SpeechAbiPolicy.supports(profile, "arm64-v8a", true))
            assertFalse(SpeechAbiPolicy.supports(profile, "x86_64", true))
            assertFalse(SpeechAbiPolicy.supports(profile, "arm64-v8a", false))
            assertEquals(pin.languages, item.languages)
            assertEquals(pin.license, item.license)
            assertEquals(pin.revision, item.sourceRevision)
            assertEquals(pin.url, asset.url)
            assertEquals(pin.bytes, asset.bytes)
            assertEquals(pin.bytes, asset.installedBytes)
            assertEquals(pin.sha256, asset.sha256)
            assertNull(source.archiveRoot)
            assertEquals(mapOf("model" to pin.filename), source.roles)
            val card = ModelSources.speech(item.engine).single { it.id == item.id }
            assertEquals(asset.url, card.download)
            assertTrue(card.installation.contains(pin.filename))
        }
    }

    @Test fun cohereNanoPrecisionsShareOneCardAndKeepSeparateInstallIdentities() {
        val q4 = SpeechProfile.COHERE_TRANSCRIBE_2_NANO.id
        val q8 = SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8.id
        val variants = speechCheckpointGroups(SpeechArtifactCatalog.all, "cohere-v2", "es", "", false, emptySet())
            .single { group -> group.any { it.id == q4 } }
        assertEquals(setOf(q4, q8), variants.map { it.id }.toSet())
        assertEquals(q4, preferredSpeechVariant(variants, emptySet(), "").id)
        assertEquals(q8, preferredSpeechVariant(variants, setOf(q8), "").id)
        assertEquals(q8, preferredSpeechVariant(variants, emptySet(), "", "Q8_0").id)
    }

    @Test fun forgedSingleFileMetadataCannotReplaceTheSharedPublisherPin() {
        val payload = "GGUFfixture".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val work = Files.createTempDirectory("gguf-rejected").toFile()
        try {
            for (profile in profiles) {
                val source = checkNotNull(SpeechDownloads.find(profile.id))
                val forged = source.copy(bytes = payload.size.toLong(), sha256 = digest)
                val error = assertThrows(IllegalArgumentException::class.java) {
                    PublisherSpeechPackage.stage(payload.inputStream(), forged, work)
                }
                assertTrue(error.message.orEmpty().contains(profile.id))
                assertTrue(work.listFiles().orEmpty().isEmpty())
            }
        } finally { work.deleteRecursively() }
    }

    @Test fun realGgufsStageAndMatchTheCatalogByVerifiedContent() {
        val directory = System.getenv("HEARTH_GGUF_SPEECH_MODELS")
        assumeTrue("Set HEARTH_GGUF_SPEECH_MODELS to the directory of pinned GGUF files", !directory.isNullOrBlank())
        for (profile in profiles) {
            val source = checkNotNull(SpeechDownloads.find(profile.id))
            val work = Files.createTempDirectory("gguf-publisher").toFile()
            try {
                val staged = File(directory, source.fileName).inputStream().use { PublisherSpeechPackage.stage(it, source, work) }
                val model = LocalSpeechModel(staged.name, profile, staged)
                assertTrue(SpeechCatalogInstallations(work).matchesPublisher(model, source, fullIntegrity = true))
            } finally { work.deleteRecursively() }
        }
    }
}
