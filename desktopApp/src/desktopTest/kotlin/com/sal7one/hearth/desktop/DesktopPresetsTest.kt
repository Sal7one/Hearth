package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineKind
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.desktop.data.DesktopModelArtifact
import com.sal7one.hearth.desktop.data.DesktopModelCard
import com.sal7one.hearth.desktop.data.DesktopModelLibrary
import com.sal7one.hearth.desktop.data.DesktopModelStatus
import com.sal7one.hearth.desktop.ui.screens.home.homeState
import com.sal7one.hearth.desktop.ui.language.spokenLanguages
import com.sal7one.hearth.desktop.ui.language.withSpokenLanguage
import com.sal7one.hearth.desktop.ui.screens.models.ModelsFilter
import com.sal7one.hearth.desktop.ui.screens.models.modelsState
import com.sal7one.hearth.desktop.ui.screens.presets.BuiltInPresets
import com.sal7one.hearth.desktop.ui.screens.presets.applyDesktopPreset
import com.sal7one.hearth.desktop.ui.screens.presets.presetsState
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPresetsTest {
    private val moonshine = card("moonshine-tiny-en-v2", "moonshine-local", PipelineStage.STT, setOf("en"), 30)
    private val phonon = card("phonon-2.5", "phonon-local", PipelineStage.STT, setOf("en", "ru"), 339)
    private val quickMt = card("ct2-quickmt-en-ar", "marian-local", PipelineStage.TRANSLATION, setOf("en", "ar"), 363,
        mapOf("sources" to "en", "targets" to "ar"))
    private val voice = card("supertonic-3", "supertonic-local", PipelineStage.TTS, setOf("en", "ar"), 401)
    private val whisper = card("whisper-base-q5_1", "whisper-local", PipelineStage.STT, setOf("multilingual"), 60)

    private val tinyEn = card("tinyasr-en-es-it-pt", "tinyasr-local", PipelineStage.STT, setOf("en", "es", "it", "pt"), 34)
    private val tinyAr = card("tinyasr-ar", "tinyasr-local", PipelineStage.STT, setOf("ar", "ar-gulf"), 39)
    private val tinyCatalog = listOf(tinyEn, tinyAr, quickMt)
    private val tinyEngines = listOf(descriptor(tinyEn), descriptor(quickMt))
    private val tinyInstalled = tinyCatalog.associate { it.id to DesktopModelStatus(true, Path.of("/models/${it.id}")) }
    private val tinyVerified = tinyCatalog.associate {
        it.id to EngineSelection(it.engineId, it.id, tinyInstalled.getValue(it.id).path.toString(), options = mapOf("profile" to it.id))
    }

    @Test fun tinyAsrPreparesBothPacksAndOnlyOpensTheChosenLanguage() {
        val definitions = BuiltInPresets.forCatalog(tinyCatalog)
        val pair = definitions.single { it.id == "tinyasr-english-arabic" }
        fun view(files: Map<String, DesktopModelStatus>, config: PipelineConfig = PipelineConfig()) =
            presetsState(definitions, tinyCatalog, files, config, tinyEngines).presets.single { it.id == pair.id }

        assertTrue(presetsState(definitions, listOf(tinyEn), emptyMap(), PipelineConfig()).presets.none { it.id == pair.id })
        assertEquals(listOf(tinyEn.id, tinyAr.id), view(emptyMap()).downloadIds)
        assertEquals(73L, view(emptyMap()).downloadBytes)
        assertEquals(listOf(tinyAr.id), view(tinyInstalled - tinyAr.id).downloadIds)
        assertEquals(listOf("en", "ar"), view(tinyInstalled).speechLanguages)
        assertFailsWith<IllegalArgumentException> {
            applyDesktopPreset(PipelineConfig(), pair, tinyEngines, tinyCatalog, (tinyVerified - tinyAr.id)::get)
        }
        val ar = applyDesktopPreset(PipelineConfig(), pair.withSpeechLanguage("ar"), tinyEngines, tinyCatalog, tinyVerified::get)
        assertEquals("ar", ar.sourceLanguage)
        assertEquals(tinyVerified[tinyAr.id], ar.speech)
        assertNull(ar.translation)
        assertTrue(view(tinyInstalled, ar).active)
        assertEquals("ar", view(tinyInstalled, ar).activeLanguage)
        val dialect = BuiltInPresets.forCatalog(tinyCatalog, "ar-gulf").single { it.id == pair.id }
        val gulf = applyDesktopPreset(ar, dialect.withSpeechLanguage("ar-gulf"), tinyEngines, tinyCatalog, tinyVerified::get)
        assertEquals("ar-gulf", gulf.sourceLanguage)
    }

    @Test fun spokenLanguageSwitchUsesVerifiedPackPreservesTuningAndRespectsTranslationDirection() {
        val en = PipelineConfig(speech = tinyVerified.getValue(tinyEn.id).copy(options = mapOf("threads" to "2", "profile" to tinyEn.id)),
            sourceLanguage = "en", targetLanguage = "ar")
        fun sources(config: PipelineConfig, files: Map<String, DesktopModelStatus> = tinyInstalled) =
            spokenLanguages(config, tinyEngines, tinyCatalog, files).sources.map { it.code }.toSet()
        assertEquals(tinyEn.languages, sources(en, tinyInstalled - tinyAr.id))
        assertEquals(tinyEn.languages + tinyAr.languages, sources(en))
        assertEquals(setOf("en"), sources(en.copy(translation = tinyVerified[quickMt.id])))
        assertFailsWith<IllegalArgumentException> { en.withSpokenLanguage("ar") { null } }
        assertFailsWith<IllegalArgumentException> { en.withSpokenLanguage("ar") { tinyVerified[tinyEn.id] } }
        val gulf = en.withSpokenLanguage("ar-gulf", tinyVerified::get)
        assertEquals("ar-gulf", gulf.sourceLanguage)
        assertEquals(tinyVerified[tinyAr.id]?.modelPath, gulf.speech?.modelPath)
        assertEquals(mapOf("threads" to "2", "profile" to tinyAr.id), gulf.speech?.options)
        assertEquals(en, gulf.withSpokenLanguage("en", tinyVerified::get))
    }

    @Test fun fastAndAccuracyPresetsRequireExactModelsAndKeepManualParakeetSettings() {
        val fast = card("parakeet-tdt-ctc-110m", "parakeet-local", PipelineStage.STT, setOf("en"), 120)
        val unified = fast.copy(id = "parakeet-unified-en-0.6b")
        val nano = fast.copy(id = "cohere-transcribe-2.0-nano-q8", engineId = "cohere-v2-local")
        val catalog = listOf(fast, unified, nano)
        val definitions = BuiltInPresets.forCatalog(catalog)
        val state = presetsState(definitions, catalog, emptyMap(), PipelineConfig())
        assertEquals("parakeet-fast", state.starter?.id)
        assertEquals(catalog.map { it.id }.toSet(), state.presets.flatMap { it.downloadIds }.toSet())
        assertTrue(state.presets.all { preset -> preset.measurements.any { it.modelId == preset.downloadIds.single() } })
        val tuning = mapOf("acceleration" to "cpu", "windowMs" to "2000", "threads" to "2")
        val current = PipelineConfig(speech = EngineSelection(fast.engineId, fast.id, options = tuning + ("sha256" to "old")))
        val result = applyDesktopPreset(current, definitions.single { it.speechId == unified.id },
            catalog.distinctBy { it.engineId }.map(::descriptor), catalog) { id ->
            EngineSelection(unified.engineId, id, "/models/$id", options = mapOf("sha256" to "new"))
        }
        assertEquals("en", result.sourceLanguage)
        assertEquals(tuning + ("sha256" to "new"), result.speech?.options)
    }

    @Test fun translatedCaptionsUseThePlatformSpeechModelAndOnlyOfferAvailableDirections() {
        val nano = card("cohere-transcribe-2.0-nano", "cohere-v2-local", PipelineStage.STT, setOf("en", "ar"), 200)
        val streaming = card("nemotron-3.5-asr-0.6b", "nemotron-asr-local", PipelineStage.STT, setOf("en", "ar"), 400)
        val jisr = quickMt.copy(id = "ct2-jisr-50m-en-ar-int8", artifacts = listOf(DesktopModelArtifact("model.bin", "", 50, "")))
        for (speech in listOf(nano, streaming)) {
            val catalog = listOf(speech, streaming, quickMt, jisr).distinctBy { it.id }
            val definitions = BuiltInPresets.forCatalog(catalog)
            val state = presetsState(definitions, catalog, emptyMap(), PipelineConfig())
            assertEquals(listOf("balanced-en-ar"), state.presets.map { it.id })
            assertEquals(listOf(speech.id, quickMt.id), state.presets.first().downloadIds)
            assertTrue(state.presets.none { jisr.id in it.downloadIds })
            for (preset in state.presets) {
                val result = applyDesktopPreset(PipelineConfig(), definitions.single { it.id == preset.id },
                    catalog.map(::descriptor), catalog) { id ->
                    val model = catalog.single { it.id == id }
                    EngineSelection(model.engineId, id, "/models/$id", options = model.options)
                }
                assertEquals(speech.id, result.speech?.modelId)
                assertEquals(preset.downloadIds.last(), result.translation?.modelId)
                assertEquals("en", result.sourceLanguage)
                assertEquals("ar", result.targetLanguage)
                assertNull(result.voice)
            }
        }
    }

    @Test fun captionPairsMatchTheShippedModelCatalog() {
        val work = Files.createTempDirectory("hearth-caption-presets")
        try {
            val library = DesktopModelLibrary(work)
            if (library.catalog.none { it.id == "ct2-quickmt-en-ar" }) return
            val definitions = BuiltInPresets.forCatalog(library.catalog)
            assertEquals(definitions.size, definitions.distinctBy { it.id }.size)
            val pairs = definitions.filter { it.translationId?.startsWith("ct2-") == true && it.voiceId == null }
            assertEquals(setOf("en-ar", "ar-en", "ja-en", "ru-ar"),
                pairs.map { it.sourceLanguage + "-" + it.targetLanguage }.toSet())
            for (preset in pairs) {
                val cards = preset.stages.values.map(library::find)
                assertTrue(preset.sourceLanguage in library.find(preset.speechId).languages)
                val translator = library.find(checkNotNull(preset.translationId))
                assertTrue(preset.sourceLanguage in translator.options.getValue("sources").split(','))
                assertTrue(checkNotNull(preset.targetLanguage) in translator.options.getValue("targets").split(','))
                val result = applyDesktopPreset(PipelineConfig(), preset, cards.map(::descriptor), library.catalog) { id ->
                    val card = library.find(id)
                    EngineSelection(card.engineId, id, "/models/$id", options = card.options)
                }
                assertEquals(translator.options, result.translation?.options)
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    @Test fun starterOnlyDownloadsUnverifiedStagesAndNeverQueuesAnActiveCheck() {
        val catalog = listOf(moonshine, quickMt, voice)
        val installed = mapOf(moonshine.id to DesktopModelStatus(true, Path.of("/models/moonshine")))
        val modelCheck = ModelTransfer(quickMt.id, importing = true)
        val state = presetsState(BuiltInPresets.forCatalog(catalog), catalog, installed, PipelineConfig(),
            transfers = mapOf(quickMt.id to modelCheck))
        assertEquals("english-captions", state.starter?.id)
        val voicePreset = state.presets.single { it.id == "arabic-readback" }
        assertEquals("Preparing", voicePreset.statusLabel)
        assertEquals(listOf(voice.id), voicePreset.downloadIds)
        assertEquals(401L, voicePreset.downloadBytes)
        assertEquals(794L, voicePreset.totalBytes)
        assertTrue(voicePreset.measurements.any { it.modelId == moonshine.id })
    }

    @Test fun usesDirectionalLanguageAndVoiceAndKeepsTuningForTheSameCheckpoint() {
        val catalog = listOf(moonshine, quickMt, voice)
        val definition = BuiltInPresets.forCatalog(catalog).single { it.id == "arabic-readback" }
        val verified = catalog.associate { it.id to EngineSelection(it.engineId, it.id, "/models/${it.id}", options = it.options) }
        val current = PipelineConfig(
            speech = verified.getValue(moonshine.id).copy(options = mapOf("threads" to "3")),
            sourceLanguage = "ru", targetLanguage = "en", speakTranslatedText = false,
        )
        assertFailsWith<IllegalArgumentException> {
            applyDesktopPreset(current, definition, catalog.map(::descriptor), catalog) {
                verified[it].takeUnless { route -> route?.modelId == voice.id }
            }
        }
        assertNull(current.translation)
        val result = applyDesktopPreset(current, definition, catalog.map(::descriptor), catalog, verified::get)
        assertEquals("en", result.sourceLanguage)
        assertEquals("ar", result.targetLanguage)
        assertEquals("3", result.speech?.options?.get("threads"))
        assertEquals(quickMt.id, result.translation?.modelId)
        assertEquals(voice.id, result.voice?.modelId)
        assertEquals("F1", result.voiceId)
        assertTrue(result.speakTranslatedText)
    }

    @Test fun savedPresetOnlyShowsActiveWhenExactCopyAndDirectionMatch() {
        val catalog = listOf(moonshine, quickMt)
        val speech = EngineSelection(moonshine.engineId, moonshine.id, Path.of("/verified/speech").toString())
        val translation = EngineSelection(quickMt.engineId, quickMt.id, Path.of("/verified/translation").toString())
        val verified = listOf(speech, translation).associate { it.modelId to DesktopModelStatus(true, Path.of(it.modelPath)) }
        val saved = PipelineConfig(speech = speech, translation = translation, sourceLanguage = "en", targetLanguage = "ar")
        fun view(config: PipelineConfig) =
            presetsState(BuiltInPresets.forCatalog(catalog), catalog, verified, config).presets.single { it.id == "english-to-arabic" }
        assertTrue(view(saved).active)
        assertFalse(view(saved.copy(targetLanguage = "en")).active)
        assertFalse(view(saved.copy(translation = translation.copy(modelPath = "/missing/copy"))).active)
    }

    @Test fun desktopWithoutCompactRuntimeCanStillChooseItsCompatibleFallback() {
        val catalog = listOf(moonshine, whisper)
        val engines = listOf(descriptor(moonshine).copy(available = false, unavailableReason = "Speech runtime missing"),
            descriptor(whisper))
        val state = presetsState(BuiltInPresets.forCatalog(catalog), catalog, emptyMap(), PipelineConfig(), engines)
        assertEquals("portable-captions", state.starter?.id)
        assertEquals("Speech runtime missing", state.presets.single { it.id == "english-captions" }.unavailableReason)
        assertEquals(listOf("portable-captions"),
            presetsState(BuiltInPresets.forCatalog(listOf(whisper)), listOf(whisper), emptyMap(), PipelineConfig()).presets.map { it.id })
    }

    @Test fun measuredModelFilterMatchesOnlyExactCatalogIds() {
        val differentCheckpoint = moonshine.copy(id = "moonshine-other", name = moonshine.name)
        val view = modelsState(
            listOf(differentCheckpoint, phonon, moonshine),
            emptyMap(), PipelineConfig(), emptyList(), ModelsFilter(measuredOnly = true), 0,
        )
        val rows = view.groups.flatMap { it.rows }
        assertEquals(setOf(moonshine.id, phonon.id), rows.map { it.id }.toSet())
        assertTrue(rows.all { row -> row.measurements.all { it.modelId == row.id } })
    }

    @Test fun savedSpeechCheckingStateKeepsTheExistingStartupChoice() {
        val route = EngineSelection(moonshine.engineId, moonshine.id, "/saved/moonshine")
        val home = homeState(PipelineConfig(speech = route, sourceLanguage = "en"), listOf(descriptor(moonshine)),
            0, 0, "Ready", false, listOf(moonshine), verifyingSelections = mapOf(moonshine.id to route.modelPath))
        assertTrue(home.hasSavedSpeech)
        assertTrue(home.setupVerifying)
        assertNull(home.setupIssue)
        assertEquals("Checking saved setup", home.statusText)
    }

    private fun card(id: String, engine: String, stage: PipelineStage, languages: Set<String>, bytes: Long,
        options: Map<String, String> = emptyMap()) = DesktopModelCard(
        id, id, engine, stage, engine, languages, "", "", "", options,
        listOf(DesktopModelArtifact("model.bin", "", bytes, "")),
    )

    private fun descriptor(card: DesktopModelCard) =
        EngineDescriptor(card.engineId, card.name, requireNotNull(card.stage), EngineKind.LOCAL, card.languages, requiresModel = true)
}
