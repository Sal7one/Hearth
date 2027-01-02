package com.sal7one.transiber.benchmark

import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.transiber.caption.LocalSpeechModels
import com.sal7one.transiber.models.SpeechDownloads
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class BenchmarkInstalledSpeechLabelTest {
    @Test fun installedSpeechCandidateUsesVerifiedDecoderLabel() {
        val root = Files.createTempDirectory("benchmark-speech-label").toFile()
        try {
            val q5 = checkNotNull(SpeechDownloads.find("cohere-transcribe-2.0-q5_k_m"))
            val id = "speech-${UUID.randomUUID()}"
            val directory = File(root, id).apply { check(mkdirs()) }
            File(directory, SpeechModelPackage.MANIFEST).writeText(JSONObject()
                .put("schemaVersion", 1).put("profile", q5.profile.id)
                .put("roles", JSONObject().put("model", q5.roles.getValue("model")))
                .put("files", JSONArray().put(JSONObject().put("path", q5.roles.getValue("model"))
                    .put("bytes", q5.bytes).put("sha256", q5.sha256))).toString())

            val candidate = installedSpeechCandidates(LocalSpeechModels(root).inspect()).single()

            assertEquals(id, candidate.id)
            assertEquals("Cohere Transcribe 2 · 2B · Q5_K_M · ${id.takeLast(6)}", candidate.label)
        } finally { root.deleteRecursively() }
    }
}
