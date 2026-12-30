package com.sal7one.transiber.benchmark

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.hearth.core.models.AndroidGgufSpeechCatalog
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.transiber.models.SpeechArtifactCatalog
import com.sal7one.transiber.translation.MarianPackage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BenchmarkCatalogAlignmentTest {
    @Test fun builtInBenchmarkCatalogueCoversEveryNewSpeechAndTranslationModel() {
        val context = RuntimeEnvironment.getApplication()
        val speechEntries = BenchmarkModelCatalogue.entries(context, "Speech")
        val speechIds = speechEntries.map { it.model.id }.toSet()

        assertEquals(SpeechArtifactCatalog.all.map { it.id }.toSet(), speechIds)
        for (model in TsttCatalog.models) {
            assertTrue("Missing tstt model in built-in benchmark: ${model.id}", model.id in speechIds)
        }
        for (model in GgufSpeechCatalog.all) {
            assertTrue("Missing GGUF speech model in built-in benchmark: ${model.id}", model.id in speechIds)
        }
        val nemotron = checkNotNull(AndroidGgufSpeechCatalog.find(SpeechProfile.NEMOTRON_3_5_ASR_0_6B.id))
        assertTrue("Missing Nemotron in built-in benchmark", nemotron.id in speechIds)
        assertTrue("Missing Cohere 2B in built-in benchmark", SpeechProfile.COHERE_TRANSCRIBE_2.id in speechIds)
        assertTrue("Missing Cohere speakers in built-in benchmark", SpeechProfile.COHERE_NEMOTRON_SPEAKERS.id in speechIds)

        val translationEntries = BenchmarkModelCatalogue.entries(context, "Translation")
        val translationById = translationEntries.associateBy { it.model.id }
        for (spec in TranslationCatalog.models) {
            assertTrue("Missing GGUF translator in built-in benchmark: ${spec.id}", spec.id in translationById)
        }
        for (spec in Ct2Catalog.models) {
            assertTrue("Missing CT2 translator in built-in benchmark: ${spec.id}", spec.id in translationById)
        }
        for (pair in MarianPackage.pairs) {
            assertTrue("Missing Marian pair in built-in benchmark: ${pair.id}", pair.id in translationById)
        }

        // Melser v67 EN->ES is registered with exact direction filtering.
        val melser = checkNotNull(translationById["ct2-melser-v67-en-es"])
        assertEquals("CTranslate2", melser.family)
        assertTrue(melser.supports("en", "es"))
        assertFalse(melser.supports("es", "en"))
        assertFalse(melser.supports("en", "ar"))
    }
}
