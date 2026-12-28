package com.sal7one.hearth.core.models

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GgufSpeechCatalogTest {
    @Test fun checkpointsArePinnedAndUnambiguous() {
        val models = GgufSpeechCatalog.all
        assertEquals(3, models.map { it.id }.toSet().size)
        assertEquals(models.size, models.map { it.filename }.distinct().size)
        assertNull(GgufSpeechCatalog.find("cohere-transcribe-2.0-nano"))
        models.forEach { model ->
            assertEquals(model, GgufSpeechCatalog.find(model.id))
            assertTrue(model.publisherUrl.startsWith("https://huggingface.co/handy-computer/"))
            assertTrue(model.revision.matches(Regex("[a-f0-9]{40}")))
            assertTrue(model.sha256.matches(Regex("[a-f0-9]{64}")))
            assertTrue(model.filename.endsWith("-${model.quantization}.gguf"))
            assertTrue(model.bytes > 0 && model.license.isNotBlank())
            assertEquals("${model.publisherUrl}/resolve/${model.revision}/${model.filename}", model.url)
            if (model.id.startsWith("parakeet-")) assertEquals(setOf("en"), model.languages)
        }
    }

    @Test fun referenceResultsStayWithTheTestedPlatformAndLanguage() {
        for (model in GgufSpeechCatalog.all) {
            val phone = ModelPerformanceCatalog.forModel(model.id, PerformancePlatform.ANDROID).single()
            val pc = ModelPerformanceCatalog.forModel(model.id, PerformancePlatform.WINDOWS).single()
            assertTrue(phone.cohort != pc.cohort)
            assertEquals("en", phone.language)
            assertEquals("en", pc.language)
            assertTrue(ModelPerformanceCatalog.forModel(model.id, PerformancePlatform.MACOS).isEmpty())
        }
    }
}
