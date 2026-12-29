package com.sal7one.transiber.caption

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.sal7one.common_jni.speech.SpeechBackend
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.transiber.byok.CloudConfigStore.SttMode
import com.sal7one.transiber.downloads.DownloadAssets
import com.sal7one.transiber.downloads.DownloadSpec
import com.sal7one.transiber.models.SpeechArtifactCatalog
import com.sal7one.transiber.settings.SpeechDecodeMode
import com.sal7one.transiber.settings.speechCheckpointGroups
import com.sal7one.transiber.settings.speechDecodeMode
import com.sal7one.transiber.setup.LocalBundlePresets
import org.junit.Assert.*
import org.junit.Test

class TsttCaptionTest {
    @Test fun installedProfileDeterminesTheLanguageAndDoesNotReplaceTheTranslator() {
        val previous = CaptionOverlayConfig(streamLanguage = "ar", mode = CaptionMode.TRANSLATE,
            localTranslationEnabled = true, textTranslationProviderId = "local",
            localTranslationModelId = "ct2-small100-int8")
        val switched = previous.selectCaptionEngine(CaptionEngineChoice.TSTT, SttMode.BATCH)
        assertEquals("ar", switched.streamLanguage)
        assertNull(switched.requiredSpokenLanguage())
        for (model in TsttCatalog.models) {
            val active = activateSpeechModel(switched, model.profile, "private-install")
            assertEquals(CaptionEngineChoice.TSTT, active.engine)
            assertEquals(SpeechBackend.TSTT, active.engine.speechBackend)
            assertEquals(previous.localTranslationModelId, active.localTranslationModelId)
            assertEquals(CaptionTranslationRoute.TEXT_TRANSLATOR, captionTranslationRoute(active, SttMode.BATCH))
            val info = CaptionLanguageModel(model.id, model.profile.label)
            val choices = CaptionLanguages.source(active, SttMode.BATCH, info)
            if (model.profile == SpeechProfile.TSTT_COHERE_NANO_Q8) {
                assertEquals(14, choices.codes.size)
                assertEquals("ar", active.streamLanguage)
                assertFalse("auto" in choices.codes)
                for (code in choices.codes) {
                    val selected = active.selectSpokenLanguage(code)
                    assertEquals(code, CaptionLanguages.translationSource(selected, SttMode.BATCH, info))
                    assertEquals(selected, selected.selectSpokenLanguage("auto"))
                }
            } else {
                assertEquals(setOf("en"), choices.codes)
                assertFalse(choices.allowsSelection)
                assertFalse(choices.languages.single().canForce)
                assertEquals("en", active.streamLanguage)
                assertEquals("en", CaptionLanguages.effectiveSource(active.copy(streamLanguage = "ar"), SttMode.BATCH, info))
            }
            val prefs = mutablePreferencesOf()
            CaptionConfigStore.writeInto(prefs, active)
            val restored = CaptionConfigStore.readFrom(prefs, OverlayOrientation.PORTRAIT)
            assertEquals(active.streamLanguage, restored.streamLanguage)
            assertEquals(active.engine, restored.engine)
            assertEquals(active.modelId, restored.modelId)
        }
    }

    @Test fun originalSingleFileImportsAndPlayDownloadsResolveTheSamePin() {
        for (model in TsttCatalog.models) {
            val candidate = checkNotNull(publisherSpeechForImport(SpeechBackend.TSTT, model.filename))
            val asset = checkNotNull(DownloadAssets.find(model.id))
            val spec = DownloadSpec.parse(model.url, model.filename)
            assertEquals(model.profile, candidate.profile)
            assertEquals(model.bytes, asset.bytes)
            assertEquals(model.sha256, asset.sha256)
            assertEquals(model.sha256, candidate.sha256)
            assertEquals(asset.url, spec.url)
            assertEquals(model.filename, spec.fileName)
        }
        assertNull(publisherSpeechForImport(SpeechBackend.TSTT, "renamed.tstt"))
        assertNull(publisherSpeechForImport(SpeechBackend.TSTT, "cohere-transcribe-2.0-nano-Q4_K_M.gguf"))
    }

    @Test fun onlyAdvancedOffersTsttAndThePickerDoesNotAdvertisePartialsOrGpu() {
        val groups = speechCheckpointGroups(SpeechArtifactCatalog.all, "tstt", "en", "SPE Labs", false, emptySet())
        assertEquals(3, groups.size)
        assertTrue(groups.all { it.single().advanced && speechDecodeMode(it.single()) == SpeechDecodeMode.UTTERANCE_FINALS })
        assertEquals(listOf("cpu"), SpeechAccelerationStore.choices(CaptionEngineChoice.TSTT))
        for (source in listOf("en", "es", "ar", "zh", "ru")) {
            for (translates in listOf(true, false)) {
                val options = LocalBundlePresets.choices(translates, source, if (source == "en") "es" else "en",
                    translationOnly = false, supportsCt2 = true, supportsArm64Speech = true)
                assertTrue(options.none { it.speech?.engine == CaptionEngineChoice.TSTT })
            }
        }
    }
}
