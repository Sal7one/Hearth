package com.sal7one.transiber.models

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.transiber.caption.CaptionEngineChoice
import com.sal7one.transiber.caption.LocalSpeechModel
import com.sal7one.transiber.downloads.DownloadAssets
import com.sal7one.transiber.settings.SpeechDecodeMode
import com.sal7one.transiber.settings.speechDecodeMode
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class TsttSpeechInstallTest {
    @Test fun experimentalCardsUseTheExactReleaseFilesAndKeepSeparateModelIdentities() {
        val cards = SpeechArtifactCatalog.forEngine(CaptionEngineChoice.TSTT)
        val licenses = mapOf(
            SpeechProfile.TSTT_PARAKEET_110M to "CC-BY-4.0",
            SpeechProfile.TSTT_CONFORMER_SMALL to "CC-BY-4.0",
            SpeechProfile.TSTT_COHERE_NANO_Q8 to "Apache-2.0",
        )
        assertEquals(licenses.keys, cards.map { it.profile }.toSet())
        assertEquals(licenses.size, cards.distinctBy { it.checkpoint }.size)
        for (card in cards) {
            val model = checkNotNull(TsttCatalog.find(card.id))
            val source = checkNotNull(card.publisher)
            val asset = checkNotNull(DownloadAssets.find(card.id))
            val instructions = ModelSources.speech(card.engine).single { it.id == card.id }
            assertTrue(card.advanced)
            assertTrue(card.label.contains("experimental"))
            assertEquals(setOf("arm64-v8a"), card.supportedAbis)
            assertTrue(speechGpuPaths(card).isEmpty())
            assertEquals(SpeechDecodeMode.UTTERANCE_FINALS, speechDecodeMode(card))
            assertEquals(model.languages, card.languages)
            assertEquals(licenses[model.profile], card.license)
            assertEquals("https://github.com/spelabs-ai/tstt/releases/tag/v0.5.0", card.filesUrl)
            assertEquals(model.url, instructions.download)
            assertEquals(model.url, asset.url)
            assertEquals(model.sha256, asset.sha256)
            assertEquals(model.bytes, asset.bytes)
            assertEquals(model.bytes, asset.installedBytes)
            assertNull(source.archiveRoot)
            assertEquals(mapOf("model" to model.filename), source.roles)
            assertTrue(instructions.installation.contains(model.filename))
            assertTrue(model.filename.endsWith(".tstt"))
            // Offline import resolves the original filename. No two profiles can claim it.
            assertEquals(source, SpeechDownloads.all.single { it.fileName == model.filename })
        }
    }

    @Test fun replacementBytesCannotBeInstalledUsingSelfConsistentMetadata() {
        val data = "TSTTfixture".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val work = Files.createTempDirectory("tstt-forged").toFile()
        try {
            for (model in TsttCatalog.models) {
                val source = checkNotNull(SpeechDownloads.find(model.id))
                val forged = source.copy(bytes = data.size.toLong(), sha256 = digest)
                assertThrows(IllegalArgumentException::class.java) {
                    PublisherSpeechPackage.stage(data.inputStream(), forged, work)
                }
                assertTrue(work.listFiles().orEmpty().isEmpty())
            }
        } finally { work.deleteRecursively() }
    }

    @Test fun realReleaseFilesAreRecognizedByTheOfflineInstaller() {
        val paths = System.getenv("HEARTH_TSTT_MODELS").orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }
        assumeTrue("Set HEARTH_TSTT_MODELS to the directories containing the three Q8 exports", paths.isNotEmpty())
        for (model in TsttCatalog.models) {
            val source = checkNotNull(SpeechDownloads.find(model.id))
            val file = paths.map { File(it, source.fileName) }.first { it.isFile }
            val work = Files.createTempDirectory("tstt-install").toFile()
            try {
                val staged = file.inputStream().use { PublisherSpeechPackage.stage(it, source, work) }
                val installed = LocalSpeechModel(staged.name, model.profile, staged)
                val snapshot = SpeechCatalogInstallations(work).scan(
                    SpeechArtifactCatalog.all, emptyList(), listOf(installed), fullIntegrity = true)
                assertEquals(emptyList<String>(), snapshot.issues)
                assertEquals(setOf(model.id), snapshot.installedIds)
            } finally { work.deleteRecursively() }
        }
    }
}
