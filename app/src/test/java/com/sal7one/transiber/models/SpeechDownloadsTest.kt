package com.sal7one.transiber.models

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.transiber.caption.LocalSpeechModels
import com.sal7one.transiber.downloads.DownloadAssets
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class SpeechDownloadsTest {
    @Test fun cohere2BAddsQ5AsItsOwnDownloadIdentityWithoutMovingQ4() {
        val q4 = checkNotNull(SpeechDownloads.find("cohere-transcribe-2.0"))
        val q5 = checkNotNull(SpeechDownloads.find("cohere-transcribe-2.0-q5_k_m"))
        assertNotEquals(q4, q5)
        assertEquals(SpeechProfile.COHERE_TRANSCRIBE_2, q4.profile)
        assertEquals(SpeechProfile.COHERE_TRANSCRIBE_2, q5.profile)
        assertEquals(1_404_711_296L, q4.bytes)
        assertEquals(1_660_023_168L, q5.bytes)
        assertEquals("cohere-transcribe-2.0-Q4_K_M.gguf", q4.roles["model"])
        assertEquals("cohere-transcribe-2.0-Q5_K_M.gguf", q5.roles["model"])
        assertEquals("Q5_K_M", SpeechArtifactCatalog.find(q5.artifactId)!!.quant)
        assertEquals("cohere-transcribe-2.0", SpeechArtifactCatalog.find(q5.artifactId)!!.checkpoint)
        assertEquals(DownloadAssets.find(q5.artifactId)!!.url, q5.url)
        assertNull(SpeechDownloads.find("cohere-transcribe-2.0-q8_0"))
    }

    @Test fun legacyFileNamesResolveToTheirOwnArtifactIds() {
        assertEquals("cohere-transcribe-2.0",
            SpeechDownloads.findByFileName("cohere-transcribe-2.0-Q4_K_M.gguf")?.artifactId)
        assertEquals("cohere-transcribe-2.0-q5_k_m",
            SpeechDownloads.findByFileName("cohere-transcribe-2.0-Q5_K_M.gguf")?.artifactId)
    }

    @Test fun inventoryRetainsTheVerifiedDecoderLabelForRenamedInstalls() {
        val root = Files.createTempDirectory("speech-installed-label").toFile()
        try {
            val store = LocalSpeechModels(root)
            val q4 = checkNotNull(SpeechDownloads.find("cohere-transcribe-2.0"))
            val q5 = checkNotNull(SpeechDownloads.find("cohere-transcribe-2.0-q5_k_m"))
            for ((source, sha256, expected) in listOf(
                Triple(q4, q4.sha256, "Cohere Transcribe 2 · 2B · Q4_K_M"),
                Triple(q5, q5.sha256, "Cohere Transcribe 2 · 2B · Q5_K_M"),
                Triple(q5, "0".repeat(64), "Cohere Transcribe 2 · 2B"),
            )) {
                val dir = root.resolve("speech-${UUID.randomUUID()}").apply { mkdirs() }
                val file = "decoder.gguf"
                // Reproduce the inventory metadata written after a verified install without copying model weights.
                val manifest = dir.resolve(SpeechModelPackage.MANIFEST)
                manifest.writeText(JSONObject().put("schemaVersion", 1)
                    .put("profile", source.profile.id).put("roles", JSONObject().put("model", file))
                    .put("files", JSONArray().put(JSONObject().put("path", file)
                        .put("bytes", source.bytes).put("sha256", sha256))).toString())
                val snapshot = store.inspect()
                assertTrue(snapshot.issues.isEmpty())
                val model = snapshot.models.single { it.id == dir.name }
                assertTrue(dir.deleteRecursively())
                assertEquals(expected, model.installedLabel)
            }
        } finally { root.deleteRecursively() }
    }
}
