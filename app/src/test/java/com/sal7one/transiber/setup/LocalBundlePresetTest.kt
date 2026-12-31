package com.sal7one.transiber.setup

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.hearth.core.models.TinyAsrEnglishArabic
import com.sal7one.transiber.caption.SpeechTuning
import com.sal7one.transiber.caption.CaptionDisplay
import com.sal7one.transiber.caption.CaptionEngineChoice
import com.sal7one.transiber.caption.CaptionMode
import com.sal7one.transiber.caption.CaptionOverlayConfig
import com.sal7one.transiber.models.SpeechArtifactCatalog
import com.sal7one.transiber.translation.MarianPackage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LocalBundlePresetTest {
    @Test fun samePairCoversFiveSpokenLanguagesAndAllTwentyTranslationDirections() {
        val codes = setOf("ar", "en", "es", "zh", "ru")
        val streaming = SpeechProfile.NEMOTRON_3_5_ASR_0_6B
        for (source in codes + "auto") {
            val captions = LocalBundlePresets.choices(false, source, "es", false, false, true)
                .single { it.kind == LocalBundleKind.STREAMING_CAPTIONS }
            assertEquals(streaming, captions.speech?.profile)
            assertNull(captions.setup.translation)
            for (target in codes - source) {
                val choices = LocalBundlePresets.choices(true, source, target, false, true, true)
                val live = choices.single { it.speech?.profile == streaming && it.translatorId == "ct2-small100-int8" }
                assertEquals(LocalBundleKind.STREAMING_TRANSLATION, live.kind)
                assertEquals(captions.setup.speech, live.setup.speech)
                assertEquals(source, live.setup.speech?.sourceLanguage)
                assertEquals(target, live.setup.translation?.targetLanguage)
                PortableSetupCatalog.validateSpeech(checkNotNull(live.setup.speech))
                assertTrue(PortableSetupCatalog.supportsLocalTranslation(live.setup.speech, checkNotNull(live.setup.translation)))
                assertEquals(live.setup, PortableSetup.parse(live.setup.toJson()))
                if (source == "auto") assertEquals(listOf(live), choices)
                else assertTrue(choices.any { it.translatorId == "hy-mt2-q4" })
                if (source == "en") assertTrue(choices.any { it.speech?.profile == SpeechProfile.PARAKEET_110M &&
                    it.kind.live && it.translatorId == live.translatorId })
            }
        }
    }

    @Test fun autoRequiresDetectedSpeechAndAMultilingualRuntime() {
        val speech = LocalBundlePresets.choices(false, "auto", "ar", false, false).single().setup.speech!!
        val stage = PortableTranslationStage("ct2-small100-int8", "auto", "ar")
        assertFalse(PortableSetupCatalog.supportsLocalTranslation(null, stage))
        assertFalse(PortableSetupCatalog.supportsLocalTranslation(speech.copy(sourceLanguage = "en"), stage))
        assertFalse(PortableSetupCatalog.supportsLocalTranslation(speech, stage.copy(modelId = "ct2-quickmt-en-ar")))
        assertFalse(PortableSetupCatalog.supportsLocalTranslation(speech, stage.copy(targetLanguage = "zz")))
        assertTrue(LocalBundlePresets.choices(true, "auto", "ar", false, false, true).isEmpty())
        assertTrue(LocalBundlePresets.choices(true, "auto", "ar", true, true, true).isEmpty())
    }

    @Test fun liveBundlesEnableBothTracksOnlyOnDeliberateApplication() {
        val previous = CaptionOverlayConfig(display = CaptionDisplay.TRANSLATED, showPartial = false,
            useSentenceContext = false, speakCaptions = true)
        val ready = PortableSetupPreview(emptyList(), speechModelId = "installed", speechEngine = CaptionEngineChoice.NEMOTRON)
        for (translated in listOf(false, true)) {
            val setup = LocalBundlePresets.choices(translated, "auto", "es", false, true).single().setup
            val restored = PortableSetupPlan.apply(previous, setup, ready)
            assertEquals(previous.display, restored.display)
            assertFalse(restored.showPartial)
            assertFalse(restored.useSentenceContext)
            val live = PortableSetupPlan.apply(previous, setup, ready, liveOverlay = true)
            assertEquals("auto", live.streamLanguage)
            assertEquals(if (translated) CaptionMode.TRANSLATE else CaptionMode.CAPTIONS, live.mode)
            assertEquals(if (translated) CaptionDisplay.BOTH else previous.display, live.display)
            assertTrue(live.showPartial && live.speakCaptions)
            assertEquals(translated, live.useSentenceContext)
        }
    }

    @Test fun englishRecommendationAndFasterCaptionsShareWeightsButApplyDifferentTiming() = runBlocking {
        val profile = SpeechProfile.PARAKEET_110M
        for (target in listOf("es", "ar", "zh", "ru", null)) {
            val choices = LocalBundlePresets.choices(target != null, "en", target ?: "es", false, true, true)
            val auto = choices.first()
            val fast = choices[1]
            assertEquals(profile, auto.speech?.profile)
            assertEquals(auto.speechDownloadIds, fast.speechDownloadIds)
            assertEquals(auto.downloadBytes, fast.downloadBytes)
            assertEquals(auto.translatorId, fast.translatorId)
            assertEquals(target, auto.setup.translation?.targetLanguage)
            assertEquals(LocalBundleTiming.AUTO, auto.kind.timing)
            assertEquals(LocalBundleTiming.FASTER, fast.kind.timing)
            assertEquals(auto, LocalBundlePresets.selected(choices, null, null, null, null))
            assertEquals(auto, LocalBundlePresets.selected(choices, null, profile, null, auto.translatorId))
            assertEquals(fast, LocalBundlePresets.selected(choices, null, profile, SpeechTuning.STANDARD, fast.translatorId))
            assertEquals(fast, LocalBundlePresets.selected(choices, fast.kind, profile, SpeechTuning.PATIENT, null))
            assertEquals(auto, LocalBundlePresets.selected(choices, auto.kind, profile, SpeechTuning.STANDARD, null))
            val calls = mutableListOf<Pair<String, SpeechTuning?>>()
            for (preset in listOf(auto, fast)) {
                var applied = false
                preset.apply(preset.kind, { setup -> applied = setup == preset.setup }) { id, value ->
                    assertTrue(applied)
                    calls += id to value
                }
            }
            assertEquals(listOf(profile.id to null, profile.id to SpeechTuning.STANDARD), calls)
            val result = runCatching { fast.apply(fast.kind, { error("Missing speech model") }) { id, value -> calls += id to value } }
            assertTrue(result.isFailure)
            assertEquals(2, calls.size)
        }
    }

    @Test fun applyingAnImplicitRecommendationKeepsTheModelAndItsManualWindow() = runBlocking {
        for (translation in listOf(false, true)) {
            val choices = LocalBundlePresets.choices(translation, "en", "es", false, true, true)
            for (profile in listOf(SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN)) {
                for (manual in listOf(SpeechTuning.PATIENT, SpeechTuning.EAGER, SpeechTuning(2800, 500))) {
                    val preset = checkNotNull(LocalBundlePresets.selected(choices, null, profile, manual, null))
                    assertEquals(profile, preset.speech?.profile)
                    var applied = false
                    preset.apply(null, { applied = true }) { _, _ -> fail("Implicit choice overwrote saved timing") }
                    assertTrue(applied)
                    preset.apply(preset.kind, {}) { id, value ->
                        assertEquals(profile.id, id)
                        assertNull(value)
                    }
                }
            }
        }
    }

    @Test fun existingEnglishModelWinsUntilTheUserPicksAnotherPreset() {
        val options = LocalBundlePresets.choices(true, "en", "ar", false, true, true)
        val current = options.single { it.kind == LocalBundleKind.BALANCED_TRANSLATION }
        assertEquals(current, LocalBundlePresets.selected(options, null, current.speech?.profile,
            SpeechTuning.STANDARD, current.translatorId))
        assertEquals(options.first(), LocalBundlePresets.selected(options, options.first().kind,
            current.speech?.profile, SpeechTuning.STANDARD, current.translatorId))
        assertTrue(LocalBundlePresets.choices(true, "en", "es", true, true, true).none { it.kind.timing != null })
        assertTrue(LocalBundlePresets.choices(false, "en", "es", false, false, false).none { it.kind.timing != null })
    }

    @Test fun arm64OffersEnglishSpeedAndAccuracyWithOptionalLocalTranslation() {
        val english = LocalBundlePresets.choices(false, "en", "es", false, false, supportsArm64Speech = true)
        assertEquals(SpeechProfile.PARAKEET_110M, english.first().speech?.profile)
        val profiles = setOf(SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN,
            SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8)
        for (profile in profiles) {
            val preset = english.first { it.speech?.profile == profile }
            assertEquals(listOf(profile.id), preset.speechDownloadIds)
            assertNull(preset.setup.translation)
            assertNull(preset.setup.voice)
            assertEquals(checkNotNull(preset.speech).bytes, preset.downloadBytes)
            assertNull(LocalBundlePresets.create(preset.kind, "en", "es", supportsArm64Speech = false))
            assertNull(LocalBundlePresets.create(preset.kind, "auto", "es", supportsArm64Speech = true))
            for ((target, id) in mapOf("es" to "ct2-small100-int8", "ar" to "ct2-quickmt-en-ar")) {
                val translated = LocalBundlePresets.choices(true, "en", target, false, true, true)
                    .single { it.speech?.profile == profile && it.kind.timing == preset.kind.timing && it.translatorId == id }
                assertEquals(id, translated.translatorId)
                assertEquals(preset.downloadBytes + LocalBundlePresets.translationBytes(id), translated.downloadBytes)
                assertEquals(preset.setup.speech, translated.setup.speech)
                assertEquals(target, translated.setup.translation?.targetLanguage)
                assertNull(LocalBundlePresets.create(translated.kind, "en", target, true, true, true))
                assertNull(LocalBundlePresets.create(translated.kind, "en", target, false, false, true))
            }
        }
    }

    @Test fun nanoQ8OnlyAppearsForSupportedSpeechLanguagesAndRespectsTheTranslatorDirection() {
        val nano = SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8
        for (source in listOf("es", "ar", "zh", "ru")) {
            val options = LocalBundlePresets.choices(true, source, "en", false, true, true)
            assertTrue(options.none { it.speech?.family == "parakeet" })
            val bundle = options.singleOrNull { it.speech?.profile == nano }
            assertEquals(source != "ru", bundle != null)
            if (bundle != null) {
                assertEquals(source, bundle.setup.speech?.sourceLanguage)
                assertEquals(source, bundle.setup.translation?.sourceLanguage)
                assertEquals(if (source == "ar") "ct2-quickmt-ar-en" else "ct2-small100-int8", bundle.translatorId)
                PortableSetupCatalog.validateSpeech(checkNotNull(bundle.setup.speech))
            }
        }
    }

    @Test fun compactCaptionsRemainSmallAndDoNotRequestTranslationOrVoice() {
        val bundle = checkNotNull(LocalBundlePresets.create(LocalBundleKind.COMPACT_CAPTIONS, "ar", "en"))
        assertEquals("whisper-tiny-q5_1", bundle.setup.speech?.model?.catalogId)
        assertEquals("ar", bundle.setup.speech?.sourceLanguage)
        assertNull(bundle.setup.translation)
        assertNull(bundle.setup.voice)
        assertTrue(bundle.downloadBytes < 40L * 1024 * 1024)
        assertEquals(checkNotNull(bundle.speech).bytes, bundle.downloadBytes)
    }

    @Test fun compactTranslationUsesOnlyADirectPairAndReportsItsFullSize() {
        for (pair in MarianPackage.pairs) {
            val bundle = checkNotNull(LocalBundlePresets.create(LocalBundleKind.FAST_TRANSLATION, pair.source, pair.target))
            assertTrue(pair.source in checkNotNull(bundle.speech).languages)
            assertEquals(pair.id, bundle.setup.translation?.modelId)
            assertEquals(pair.source, bundle.setup.translation?.sourceLanguage)
            assertEquals(pair.target, bundle.setup.translation?.targetLanguage)
            assertEquals(pair.downloadBytes + checkNotNull(bundle.speech).bytes, bundle.downloadBytes)
            assertNull(bundle.setup.voice)
        }
        assertNull(LocalBundlePresets.create(LocalBundleKind.FAST_TRANSLATION, "ar", "ru"))
        assertNull(LocalBundlePresets.create(LocalBundleKind.FAST_TRANSLATION, "en", "en"))
    }

    @Test fun broadSpeechRejectsUnsupportedSourceRatherThanClaimingTranslatorCoverageAsAsrCoverage() {
        val bundle = checkNotNull(LocalBundlePresets.create(LocalBundleKind.BROAD_TRANSLATION, "ar", "en"))
        assertEquals("nemotron-3.5-asr-0.6b", bundle.setup.speech?.model?.catalogId)
        assertEquals(LocalBundlePresets.BROAD_TRANSLATOR, bundle.setup.translation?.modelId)
        val translator = TranslationCatalog.find(LocalBundlePresets.BROAD_TRANSLATOR)
        assertEquals(checkNotNull(bundle.speech).bytes + translator.bytes, bundle.downloadBytes)
        assertTrue(bundle.downloadBytes > 1024L * 1024 * 1024)
        assertNull(LocalBundlePresets.create(LocalBundleKind.BROAD_TRANSLATION, "fa", "en"))
        assertNull(LocalBundlePresets.create(LocalBundleKind.BROAD_TRANSLATION, "ar", "zz"))
    }

    @Test fun typedTranslationNeedsNoSpeechModelAndPreservesItsSeparateStage() {
        val bundle = checkNotNull(LocalBundlePresets.create(LocalBundleKind.FAST_TRANSLATION, "en", "ar", translationOnly = true))
        assertNull(bundle.setup.speech)
        assertNull(bundle.setup.voice)
        assertEquals("marian-en-ar", bundle.setup.translation?.modelId)
        assertEquals(checkNotNull(MarianPackage.find("marian-en-ar")).downloadBytes, bundle.downloadBytes)
        assertNull(LocalBundlePresets.create(LocalBundleKind.COMPACT_CAPTIONS, "en", "ar", translationOnly = true))
        val broad = checkNotNull(LocalBundlePresets.create(LocalBundleKind.BROAD_TRANSLATION, "fa", "en", translationOnly = true))
        assertEquals(TranslationCatalog.find(LocalBundlePresets.BROAD_TRANSLATOR).bytes, broad.downloadBytes)
    }

    @Test fun quickPresetsPickExactLanguageAndKeepWindowedSpeechDistinctFromStreaming() {
        fun preset(kind: LocalBundleKind, language: String) =
            LocalBundlePresets.create(kind, language, "ar")?.speech?.profile
        assertEquals(SpeechProfile.MOONSHINE_TINY_EN, preset(LocalBundleKind.SHORT_CAPTIONS, "en"))
        assertEquals(SpeechProfile.MOONSHINE_BASE_AR, preset(LocalBundleKind.SHORT_CAPTIONS, "ar"))
        assertEquals(SpeechProfile.PHONON_2_5, preset(LocalBundleKind.PHONON_CAPTIONS, "ru"))
        assertNull(preset(LocalBundleKind.PHONON_CAPTIONS, "ar"))
        assertEquals(SpeechProfile.NEMOTRON_3_5_ASR_0_6B, preset(LocalBundleKind.STREAMING_CAPTIONS, "en"))
        val englishToArabic = checkNotNull(LocalBundlePresets.create(LocalBundleKind.FAST_TRANSLATION, "en", "ar"))
        assertEquals(SpeechProfile.MOONSHINE_TINY_EN, englishToArabic.speech?.profile)
    }

    @Test fun quickMtPresetRequiresArmRuntimeAndKeepsItsDirection() {
        assertNull(LocalBundlePresets.create(LocalBundleKind.QUICKMT_TRANSLATION, "ja", "en"))
        val bundle = checkNotNull(LocalBundlePresets.create(
            LocalBundleKind.QUICKMT_TRANSLATION, "ja", "en", translationOnly = true, supportsCt2 = true))
        assertEquals("ct2-quickmt-ja-en-v2", bundle.translatorId)
        assertEquals(Ct2Catalog.find(checkNotNull(bundle.translatorId))?.bytes, bundle.downloadBytes)
        assertNull(bundle.speech)
        assertNull(LocalBundlePresets.create(LocalBundleKind.QUICKMT_TRANSLATION, "en", "ja", supportsCt2 = true))
    }

    @Test fun translatedCaptionsUseQuickMtWithOptionalDiarization() {
        for ((source, target) in listOf("en" to "ar", "ar" to "en")) {
            val options = LocalBundlePresets.choices(true, source, target, false, true)
            assertEquals(LocalBundleKind.STREAMING_TRANSLATION, options.first().kind)
            val balanced = options.single { it.kind == LocalBundleKind.BALANCED_TRANSLATION }
            val speakers = options.single { it.kind == LocalBundleKind.SPEAKER_TRANSLATION }
            assertEquals(LocalBundleKind.BALANCED_TRANSLATION, balanced.kind)
            assertEquals("ct2-quickmt-$source-$target", balanced.translatorId)
            assertEquals(balanced.translatorId, speakers.translatorId)
            assertEquals(SpeechProfile.COHERE_NEMOTRON_SPEAKERS, speakers.speech?.profile)
            val group = checkNotNull(speakers.speech?.components)
            assertEquals(2, speakers.speechDownloadIds.size)
            assertEquals(group.parts.map { it.id }, speakers.speechDownloadIds)
            assertEquals(listOf(balanced.speech?.id), balanced.speechDownloadIds)
            assertEquals(SpeechProfile.COHERE_TRANSCRIBE_2_NANO, balanced.speech?.profile)
            assertTrue(options.none { it.translatorId?.contains("jisr") == true })
            for (bundle in listOf(speakers, balanced)) {
                val speech = checkNotNull(bundle.speech)
                val model = checkNotNull(Ct2Catalog.find(checkNotNull(bundle.translatorId)))
                assertEquals(speech.bytes + (model.archive?.bytes ?: model.bytes), bundle.downloadBytes)
                assertTrue(model.supports(source, target))
                PortableSetupCatalog.validateSpeech(checkNotNull(bundle.setup.speech))
            }
            val typed = LocalBundlePresets.choices(true, source, target, true, true)
            assertTrue(typed.all { it.speech == null && it.setup.voice == null })
            assertEquals(typed.size, typed.distinctBy { it.translatorId }.size)
            assertEquals(balanced.translatorId, typed.first().translatorId)
            assertTrue(LocalBundlePresets.choices(true, source, target, false, false).none {
                it.translatorId?.startsWith("ct2-") == true
            })
        }
    }

    @Test fun multilingualPresetsCheckSpeechCoverageIndependently() {
        val ru = LocalBundlePresets.choices(true, "ru", "ar", false, true).first()
        assertEquals("ct2-small100-int8", ru.translatorId)
        assertEquals(SpeechProfile.NEMOTRON_3_5_ASR_0_6B, ru.speech?.profile)
        val fr = LocalBundlePresets.choices(true, "fr", "ar", false, true).first()
        assertEquals(SpeechProfile.COHERE_TRANSCRIBE_2_NANO, fr.speech?.profile)
        assertTrue(LocalBundlePresets.choices(true, "en", "en", false, true).isEmpty())
        assertTrue(LocalBundlePresets.choices(true, "en", "zz", false, true).isEmpty())
        assertTrue(LocalBundlePresets.choices(true, "ja", "en", false, true).none { it.kind == LocalBundleKind.SPEAKER_TRANSLATION })
    }

    @Test fun tinyAsrPresetPicksARealPackAndAnExplicitDecoderTag() {
        for ((language, profile, tag) in listOf(
            Triple("es", SpeechProfile.TINYASR_EN_ES_IT_PT, "es"),
            Triple("ru", SpeechProfile.TINYASR_EN_RU_UK, "ru"),
            Triple("zh", SpeechProfile.TINYASR_ZH, "zh-hans"),
            Triple("zh-hant", SpeechProfile.TINYASR_ZH, "zh-hant"),
            Triple("ar-levantine", SpeechProfile.TINYASR_AR, "ar-levantine"),
            Triple("nb", SpeechProfile.TINYASR_NL_SV_NO_DA_IS_AF, "no-bokmal"),
        )) {
            val bundle = checkNotNull(LocalBundlePresets.create(LocalBundleKind.TINYASR_CAPTIONS, language, "en"))
            assertEquals(profile, bundle.speech?.profile)
            assertEquals(2, bundle.speechDownloadIds.size)
            assertEquals(tag, bundle.setup.speech?.sourceLanguage)
            PortableSetupCatalog.validateSpeech(checkNotNull(bundle.setup.speech))
            assertEquals(bundle.setup, PortableSetup.parse(bundle.setup.toJson()))
        }
        assertNull(LocalBundlePresets.create(LocalBundleKind.TINYASR_CAPTIONS, "auto", "en"))
        assertNull(LocalBundlePresets.create(LocalBundleKind.TINYASR_CAPTIONS, "zz", "en"))
    }

    @Test fun englishArabicKeepsBothInstallationsAndActivatesOnlyTheSpokenPack() {
        val duo = LocalBundleKind.TINYASR_EN_AR
        val packs = TinyAsrEnglishArabic.packs
        val profiles = packs.map { SpeechProfile.fromId(it.id) }.toSet()
        for (source in listOf("en", "ar", "ar-gulf")) {
            val choices = LocalBundlePresets.choices(false, source, "ar", false, false, true)
            val bundle = choices.single { it.kind == duo }
            val primary = checkNotNull(TinyAsrEnglishArabic.forLanguage(source))
            val companion = packs.single { it != primary }
            assertEquals(packs.map { it.id }, bundle.speechModels.map { it.id })
            assertEquals(4, bundle.speechDownloadIds.distinct().size)
            assertEquals(packs.sumOf { it.model.bytes } + TinyAsrCatalog.vad.bytes, bundle.downloadBytes)
            assertEquals(source, bundle.setup.speech?.sourceLanguage)
            assertEquals(primary.id, bundle.setup.speech?.model?.catalogId)
            assertEquals(companion.id, bundle.companionSpeech?.id)
            assertEquals(bundle.setup, PortableSetup.parse(bundle.setup.toJson()))
            val active = SpeechProfile.fromId(primary.id)
            assertEquals(bundle, LocalBundlePresets.selected(choices, null, active, null, null, profiles))
            assertEquals(LocalBundleKind.TINYASR_CAPTIONS,
                LocalBundlePresets.selected(choices, null, active, null, null, setOf(active))?.kind)
            val empty = PortableSetupPreview(emptyList(), missingSpeechCatalogId = primary.id)
            val missing = PortableSetupPreview(emptyList(), missingSpeechCatalogId = companion.id)
            val one = PortableSetupPreview(emptyList(), speechModelId = "first", speechEngine = CaptionEngineChoice.TINYASR)
            val two = one.copy(speechModelId = "other")
            assertEquals(bundle.downloadBytes, bundle.missingSpeechBytes(empty.withCompanion(missing)))
            assertEquals(primary.model.bytes, bundle.missingSpeechBytes(empty.withCompanion(two)))
            assertEquals(companion.model.bytes, bundle.missingSpeechBytes(one.withCompanion(missing)))
            assertFalse(one.withCompanion(missing).ready)
            assertFalse(one.withCompanion(missing.copy(issues = listOf("Damaged"), missingSpeechCatalogId = null)).ready)
            val ready = one.withCompanion(two)
            assertTrue(ready.ready)
            assertEquals(0L, bundle.missingSpeechBytes(ready))
            val config = PortableSetupPlan.apply(CaptionOverlayConfig(showPartial = false), bundle.setup, ready, duo.live)
            assertEquals("first", config.modelId)
            assertTrue(config.showPartial)
            assertEquals(source, config.streamLanguage)
            assertEquals(CaptionMode.CAPTIONS, config.mode)
        }
        val ar = checkNotNull(LocalBundlePresets.create(duo, "ar", "en"))
        assertEquals("ar-gulf", ar.withSavedDialect("ar-gulf").setup.speech?.sourceLanguage)
        assertEquals(ar, ar.withSavedDialect("en"))
        assertNull(LocalBundlePresets.create(duo, "en", "ar", translationOnly = true))
        for (source in listOf("es", "auto", "ar-unknown")) assertNull(LocalBundlePresets.create(duo, source, "en"))
    }

    @Test fun everyRecipeRetainsAnImmutableCatalogReferenceAcrossJsonExport() {
        for (kind in LocalBundleKind.entries) {
            val source = if (kind == LocalBundleKind.MULTILINGUAL_TRANSLATION) "ru" else "en"
            val bundle = checkNotNull(LocalBundlePresets.create(kind, source, "ar",
                supportsCt2 = true, supportsArm64Speech = true))
            val speech = checkNotNull(bundle.setup.speech)
            val artifact = checkNotNull(SpeechArtifactCatalog.find(checkNotNull(speech.model.catalogId)))
            assertEquals(artifact.family, speech.model.family)
            assertEquals(bundle.setup, PortableSetup.parse(bundle.setup.toJson()))
            assertNull(speech.model.sha256)
        }
    }
}
