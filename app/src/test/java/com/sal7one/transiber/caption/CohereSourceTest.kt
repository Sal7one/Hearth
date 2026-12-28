package com.sal7one.transiber.caption

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.transiber.byok.CloudConfigStore.SttMode
import org.junit.Assert.*
import org.junit.Test

class CohereSourceTest {
    private val profiles = listOf(
        SpeechProfile.COHERE_ARABIC_07_2026, SpeechProfile.COHERE_TRANSCRIBE_2,
        SpeechProfile.COHERE_TRANSCRIBE_2_NANO, SpeechProfile.COHERE_NEMOTRON_SPEAKERS,
        SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8,
    )
    private val auto = CaptionOverlayConfig(
        mode = CaptionMode.TRANSLATE, target = TranslationTarget.ARABIC,
        textTranslationProviderId = "local", localTranslationModelId = "ct2-quickmt-en-ar",
    )

    @Test fun engineSwitchAndModelActivationUseTheSameExplicitSource() {
        for (profile in profiles) {
            val engine = profile.captionEngine
            val switched = auto.selectCaptionEngine(engine, SttMode.BATCH)
            assertEquals(profile.id, "en", switched.streamLanguage)
            val chosen = activateSpeechModel(auto, profile, "installed")
            assertEquals(profile.id, "en", chosen.streamLanguage)
            assertEquals("installed", chosen.modelId)
            assertEquals(auto.localTranslationModelId, chosen.localTranslationModelId)
            val reverse = auto.copy(target = TranslationTarget.ENGLISH, localTranslationModelId = "ct2-quickmt-ar-en")
            assertEquals("ar", reverse.selectCaptionEngine(engine, SttMode.BATCH).streamLanguage)
            assertEquals("ar", activateSpeechModel(reverse, profile, "installed").streamLanguage)
        }
    }

    @Test fun staleAutoNeverReachesPickerOrSessionEvenBeforeTheModelLoads() {
        for (profile in profiles) {
            for (stale in listOf("auto", "", "und", "model", "xx")) {
                val config = auto.copy(engine = profile.captionEngine, streamLanguage = stale)
                val choices = CaptionLanguages.source(config, SttMode.BATCH)
                assertFalse(choices.accepts("auto"))
                assertFalse("auto" in choices.pickerCodes(stale))
                val effective = CaptionLanguages.effectiveSource(config, SttMode.BATCH)
                assertEquals("en", effective)
                assertTrue(profile.acceptsSource(effective))
                assertEquals(setOf("ar"), CaptionLanguages.target(config, SttMode.BATCH).codes)
            }
        }
    }

    @Test fun oldPreferencesAreRepairedAndDoNotSaveAutoAgain() {
        val key = stringPreferencesKey("stream_language")
        for (profile in profiles) {
            val prefs = mutablePreferencesOf()
            val config = auto.copy(engine = profile.captionEngine, modelId = "installed")
            CaptionConfigStore.writeInto(prefs, config)
            assertEquals("en", prefs[key])
            prefs[key] = "auto"
            val restored = CaptionConfigStore.readFrom(prefs)
            assertEquals("en", restored.streamLanguage)
            assertEquals("installed", restored.modelId)
            assertEquals(TranslationTarget.ARABIC, restored.target)
            prefs.remove(key)
            assertEquals("en", CaptionConfigStore.readFrom(prefs).streamLanguage)
        }
    }

    @Test fun preserveExplicitLanguageAcrossModelsEvenWithADifferentSavedTranslator() {
        for (profile in profiles) {
            for (lang in profile.capabilities.sourceLanguages) {
                val previous = auto.copy(streamLanguage = lang)
                assertEquals(lang, previous.selectCaptionEngine(profile.captionEngine, SttMode.BATCH).streamLanguage)
                assertEquals(lang, activateSpeechModel(previous, profile, "new").streamLanguage)
            }
        }
        val french = auto.copy(streamLanguage = "fr-FR")
        assertEquals("fr", french.selectCaptionEngine(CaptionEngineChoice.COHERE_V2, SttMode.BATCH).streamLanguage)
    }

    @Test fun aSingleSupportedTranslationDirectionBeatsTheGenericDefault() {
        val japanese = auto.copy(target = TranslationTarget.ENGLISH, localTranslationModelId = "ct2-quickmt-ja-en-v2")
        assertEquals("ja", japanese.selectCaptionEngine(CaptionEngineChoice.COHERE_V2, SttMode.BATCH).streamLanguage)
        val cloud = japanese.copy(textTranslationProviderId = "deepl")
        assertNotEquals("ja", cloud.selectCaptionEngine(CaptionEngineChoice.COHERE_V2, SttMode.BATCH).streamLanguage)
    }

    @Test fun stalePickerCannotOverwriteAnExplicitChoiceWithAuto() {
        val cfg = auto.copy(engine = CaptionEngineChoice.COHERE_V2, streamLanguage = "fr")
        assertSame(cfg, cfg.selectSpokenLanguage("auto"))
        assertSame(cfg, cfg.selectSpokenLanguage("model"))
        assertSame(cfg, cfg.selectSpokenLanguage("ru"))
        assertEquals("ar", cfg.selectSpokenLanguage("ar").streamLanguage)
        assertEquals("auto", cfg.copy(engine = CaptionEngineChoice.QWEN).selectSpokenLanguage("auto").streamLanguage)
    }

    @Test fun captionsOnlyUsesModelDefaultAndDetectingModelsKeepAuto() {
        val cc = auto.copy(mode = CaptionMode.CAPTIONS)
        for (profile in profiles) {
            val source = cc.selectCaptionEngine(profile.captionEngine, SttMode.BATCH).streamLanguage
            assertTrue(profile.acceptsSource(source))
            assertNotEquals("auto", source)
        }
        val qwen = cc.selectCaptionEngine(CaptionEngineChoice.QWEN, SttMode.BATCH)
        assertEquals("auto", qwen.streamLanguage)
        assertTrue(CaptionLanguages.source(qwen, SttMode.BATCH).accepts("auto"))
        val integrated = cc.selectCaptionEngine(CaptionEngineChoice.CLOUD, SttMode.STREAMING_OPENAI)
        assertEquals("auto", integrated.streamLanguage)
    }
}
