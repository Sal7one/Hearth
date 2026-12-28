package com.sal7one.hearth.desktop.data

import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class DesktopSettingsTest {
    @Test fun dataStorePersistsIndependentRoutesAndUiPreferences() = runBlocking {
        val directory = Files.createTempDirectory("hearth-settings-test-")
        val configured = PipelineConfig(
            speech = EngineSelection("whisper-local", "tiny", "/models/whisper.bin", options = mapOf("sha256" to "a".repeat(64))),
            translation = EngineSelection("openai-translation", "chosen-model", endpoint = "https://api.example.com/v1", credentialId = "translation-provider"),
            voice = EngineSelection("system-tts"), sourceLanguage = "ar", targetLanguage = "en", voiceId = "male",
        )
        try {
            DesktopSettingsStore(directory).let { store ->
                store.save(configured); store.saveUi(mapOf("inputMode" to "Text", "overlay" to "translation"))
                store.saveDownloadOptions(DesktopDownloadOptions.Fast.copy(backend = DesktopDownloadBackend.HTTP))
                store.closeAndJoin()
            }
            DesktopSettingsStore(directory).let { store ->
                assertEquals(configured, store.load())
                assertEquals(DesktopDownloadOptions.Fast.copy(backend = DesktopDownloadBackend.HTTP), store.downloadOptions.value)
                assertFalse(Files.readAllBytes(directory.resolve("settings.preferences_pb")).isEmpty())
                store.closeAndJoin()
            }
        } finally { directory.toFile().deleteRecursively() }
    }
    @Test fun portableExportRemovesPathsAndCredentialsAndImportIgnoresInjectedLocalPaths() = runBlocking {
        val directory = Files.createTempDirectory("hearth-setup-test-")
        val store = DesktopSettingsStore(directory.resolve("data"))
        val setup = directory.resolve("setup.json")
        try {
            store.save(PipelineConfig(translation = EngineSelection("llama-translation-local", "eurollm-17b-q4", "/private/models/voice.gguf", credentialId = "secret-ref", options = mapOf("promptMode" to "euro"))))
            store.exportSetup(setup)
            val exported = Files.readString(setup)
            assertFalse(exported.contains("/private/models")); assertFalse(exported.contains("secret-ref"))
            Files.writeString(setup, exported.replace("\"modelPath\": \"\"", "\"modelPath\": \"/attacker/file.gguf\""))
            store.importSetup(setup)
            assertEquals("", store.config.value.translation!!.modelPath)
            assertEquals("euro", store.config.value.translation!!.options["promptMode"])
        } finally { store.closeAndJoin(); directory.toFile().deleteRecursively() }
    }
    @Test fun setupCannotInjectSecretsOrRemotePlainHttpEndpoints() {
        assertFailsWith<IllegalArgumentException> { SetupCodec.encode(PipelineConfig(translation = EngineSelection("openai-translation", options = mapOf("apiKey" to "secret")))) }
        val json = SetupCodec.encode(PipelineConfig(translation = EngineSelection("openai-translation", endpoint = "https://example.com/v1")))
        assertFailsWith<IllegalArgumentException> { SetupCodec.decode(json.replace("https://example.com", "http://example.com")) }
        assertFailsWith<IllegalArgumentException> { SetupCodec.decode(json.replace("https://example.com", "https://secret@example.com")) }
        assertFailsWith<IllegalArgumentException> { SetupCodec.decode(json.replace("https://example.com/v1", "https://example.com/v1?api_key=SECRET")) }
        assertFailsWith<IllegalArgumentException> { SetupCodec.encode(PipelineConfig(translation = EngineSelection("openai-translation", endpoint = "https://example.com/v1?api_key=SECRET"))) }
        assertNotNull(SetupCodec.decode(json.replace("https://example.com", "http://127.0.0.1:8080")).translation)
    }
    @Test fun catalogHasOnlyPinnedArtifactsAndRejectsModifiedImport() = runBlocking {
        val directory = Files.createTempDirectory("hearth-model-test-")
        try {
            val library = DesktopModelLibrary(directory)
            // Apple silicon and Windows x64 carry the extended speech catalog.
            val ported = desktopPlatform() in setOf("macos-arm64", "windows-x64")
            val qwen = if (ported) 1 else 0
            val transcribepsy = if (ported) 1 else 0
            val macCohere = if (desktopPlatform() == "macos-arm64") 3 else 0
            val cohere = macCohere + if (ported) 1 else 0
            val parakeet = if (ported) 2 else 0
            val nemotron = if (ported) 1 else 0
            val moonshine = if (ported) 10 else 0
            val omnilingual = if (ported) 1 else 0
            val phonon = if (ported) 2 else 0
            val tinyasr = if (ported || desktopPlatform() == "macos-x64") 38 else 0
            val vosk = if (ported) 6 else 0
            val ct2 = if (ported) 8 else 0
            val moss = if (ported) 1 else 0
            val omnivoice = if (ported) 1 else 0
            val magpie = if (ported) 1 else 0
            val ming = if (ported) 1 else 0
            // Chatterbox stays macOS-only until its English generation is correct on Windows x64.
            val chatterbox = if (desktopPlatform() == "macos-arm64") 1 else 0
            val byStage = library.catalog.groupingBy { it.stage?.name ?: "OCR" }.eachCount()
            assertEquals(mapOf("STT" to 27 + cohere + parakeet + qwen + transcribepsy + nemotron + moonshine + omnilingual + phonon + vosk + tinyasr, "TRANSLATION" to 14 + ct2, "TTS" to 1 + moss + omnivoice + magpie + ming + chatterbox, "OCR" to 8), byStage)
            assertEquals(if (ported) 11 else if (tinyasr > 0) 2 else 1, library.catalog.filter { it.stage == com.sal7one.hearth.core.PipelineStage.STT }.map { it.family }.distinct().size)
            val tinyCards = library.catalog.filter { it.engineId == "tinyasr-local" }
            assertEquals(tinyasr, tinyCards.size)
            for (card in tinyCards) {
                val pack = assertNotNull(TinyAsrCatalog.find(card.id))
                assertEquals(setOf("macos-arm64", "macos-x64", "windows-x64"), card.platforms)
                assertEquals(pack.languages.toSet(), card.languages)
                assertEquals(pack.model.bytes + TinyAsrCatalog.vad.bytes, card.installedBytes)
                val pins = listOf(pack.model, TinyAsrCatalog.vad)
                assertEquals(pins.map { it.filename }, card.artifacts.map { it.filename })
                assertEquals(pins.map { it.url }, card.artifacts.map { it.url })
                assertEquals(pins.map { it.sha256 }, card.artifacts.map { it.sha256 })
            }
            if (qwen == 1) {
                val card = library.catalog.single { it.id == "qwen3-asr-0.6b" }
                assertEquals("qwen3-asr-local", card.engineId)
                assertEquals(setOf("macos-arm64", "windows-x64"), card.platforms)
                assertEquals(878_702_423L, card.bytes)
                assertEquals(987_015_347L, card.installedBytes)
                assertEquals(6, card.archive?.files?.size)
                assertTrue(card.archive!!.files.all { it.sha256.length == 64 && it.bytes > 0 })
                assertEquals("393f8a14e2f5fb96746aaab342997a40641001fbd5bf9592a080a8329178ee96", card.artifacts.single().sha256)
            }
            val cohereCards = library.catalog.filter { it.engineId == "cohere-v2-local" }
            assertEquals(cohere, cohereCards.size)
            val parakeetCards = library.catalog.filter { it.engineId == "parakeet-local" }
            assertEquals(parakeet, parakeetCards.size)
            if (ported) {
                val q8 = cohereCards.single { it.id == "cohere-transcribe-2.0-nano-q8" }
                assertEquals(14, q8.languages.size)
                assertTrue(parakeetCards.all { it.languages == setOf("en") })
                for (card in parakeetCards + q8) {
                    val pin = assertNotNull(GgufSpeechCatalog.find(card.id))
                    val artifact = card.artifacts.single()
                    assertEquals(setOf("macos-arm64", "windows-x64"), card.platforms)
                    assertNull(card.archive)
                    assertEquals(pin.languages, card.languages)
                    assertEquals(pin.filename, artifact.filename)
                    assertEquals(pin.url, artifact.url)
                    assertEquals(pin.sha256, artifact.sha256)
                    assertEquals(pin.bytes, artifact.bytes)
                }
            }
            if (macCohere > 0) {
                val nano = cohereCards.single { it.id == "cohere-transcribe-2.0-nano" }
                val pair = cohereCards.single { it.id == "cohere-nano-nemotron-3-speakers" }
                assertTrue(cohereCards.all { it.languages.size == 14 })
                assertEquals(macCohere, cohereCards.count { it.platforms == setOf("macos-arm64") })
                assertEquals(1_404_711_296L, cohereCards.single { it.id == "cohere-transcribe-2.0" }.bytes)
                assertEquals(443_392_608L, pair.bytes)
                assertEquals(nano.artifacts.single(), pair.artifacts.first())
                assertEquals(2, pair.artifacts.size)
            }
            if (transcribepsy == 1) {
                val card = library.catalog.single { it.id == "transcribepsy-250m-eu-sub-q8" }
                assertEquals("transcribepsy-local", card.engineId)
                assertEquals(304_879_584L, card.bytes)
                assertEquals("a93ef324d38e410b5e49389db95d06364eddbb890b74a69f311e482d2fda6f4b", card.artifacts.single().sha256)
                assertEquals(null, card.archive)
            }
            if (nemotron == 1) {
                val card = library.catalog.single { it.id == "nemotron-3.5-asr-0.6b" }
                assertEquals("nemotron-asr-local", card.engineId)
                assertEquals(741_548_352L, card.bytes)
                assertEquals("a5c435f294eea8f88ce68dd27b8c3bfea7f777cb2fbba04fcd30eaa555f429ae", card.artifacts.single().sha256)
                assertEquals("OpenMDW-1.1", card.license)
                assertEquals(null, card.archive)
            }
            if (moonshine == 10) {
                val cards = library.catalog.filter { it.engineId == "moonshine-local" }
                assertEquals(10, cards.size, cards.map { it.id }.toString())
                assertEquals(setOf("en", "ar", "es", "ja", "ko", "uk", "vi", "zh"), cards.flatMap { it.languages }.toSet())
                for (card in cards) {
                    assertEquals(setOf("macos-arm64", "windows-x64"), card.platforms)
                    val archive = requireNotNull(card.archive) { card.id }
                    assertEquals("tar.bz2", archive.format)
                    assertEquals(archive.root, card.artifacts.single().filename.removeSuffix(".tar.bz2"))
                    assertEquals(4, archive.files.size, card.id)
                    assertEquals(archive.expandedBytes, archive.files.sumOf { it.bytes }, card.id)
                    assertEquals(archive.expandedBytes, card.installedBytes, card.id)
                    assertEquals(1, card.languages.size, card.id)
                    assertTrue(archive.files.all { it.bytes > 0 && it.sha256.length == 64 }, card.id)
                    assertTrue(card.options.isEmpty(), card.id)
                }
                val tiny = cards.single { it.id == "moonshine-tiny-en-v2" }
                assertEquals(44_256_550L, tiny.installedBytes)
                assertEquals("MIT", tiny.license)
                assertEquals("9ec31b342d8fa3240c3b81b8f82e1cf7e3ac467c93ca5a999b741d5887164f8d", tiny.artifacts.single().sha256)
                val zh = cards.single { it.id == "moonshine-base-zh-v2" }
                assertEquals(setOf("zh"), zh.languages)
                assertEquals("Moonshine Community License", zh.license)
                assertEquals("6495d4240f66bcdd2bbbbfefaa687c463150d467854001270934e88940b733c1", zh.artifacts.single().sha256)
            }
            if (vosk == 6) {
                val card = library.catalog.single { it.id == "vosk-model-small-en-us-0.15" }
                assertEquals("vosk-local", card.engineId)
                assertEquals("zip", card.archive?.format)
                assertEquals(70_898_967L, card.installedBytes)
                assertEquals("1855931c4d84fa0f731a5a7906c1356837335d49ee7f2ca6a6a32389bac7f8e8", card.archive?.treeSha256)
            }
            if (omnilingual == 1) {
                val card = library.catalog.single { it.id == "omnilingual-ctc-300m-v2-int8" }
                assertEquals("omnilingual-local", card.engineId)
                assertEquals(2, card.archive?.files?.size)
                assertEquals(292_313_120L, card.bytes)
            }
            if (phonon > 0) {
                val card = library.catalog.single { it.id == "phonon-2" }
                assertEquals("phonon-local", card.engineId)
                assertEquals(4, card.archive?.files?.size)
                assertEquals(339_918_748L, card.bytes)
                val multilingual = library.catalog.single { it.id == "phonon-2.5" }
                assertEquals("phonon-local", multilingual.engineId)
                assertEquals("phonon-2.5", multilingual.options["profile"])
                assertEquals("Phonon", multilingual.family)
                assertEquals(25, multilingual.languages.size)
                assertTrue("ru" in multilingual.languages && "ar" !in multilingual.languages && "zh" !in multilingual.languages)
                assertEquals(339_205_640L, multilingual.bytes)
                assertEquals(629_548_381L, multilingual.installedBytes)
                assertEquals(6, multilingual.archive?.files?.size)
                assertEquals("d869c32887cb9eaa1c034216797f25a215344aaea0b3e1ef82fe8d3f086d737c", multilingual.artifacts.single().sha256)
                assertTrue(multilingual.archive!!.files.any { it.path == "NOTICE" })
            }
            if (ming == 1) {
                val card = library.catalog.single { it.id == "ming-3.0-tts-0.5b-web" }
                assertEquals("ming-local", card.engineId)
                assertEquals(17, card.artifacts.size)
                assertEquals(850_115_730L, card.bytes)
                assertEquals("US_Emma", card.options["voice"])
            }
            if (moss == 1) {
                val card = library.catalog.single { it.id == "moss-tts-nano" }
                assertEquals("moss-tts-local", card.engineId)
                assertEquals(14, card.artifacts.size)
                assertEquals(717_868_602L, card.bytes)
                assertEquals("Ava", card.options["voice"])
            }
            if (omnivoice == 1) {
                val card = library.catalog.single { it.id == "omnivoice-tts" }
                assertEquals("omnivoice-tts-local", card.engineId)
                assertEquals(setOf("macos-arm64", "windows-x64"), card.platforms)
                assertEquals(2, card.artifacts.size)
                assertEquals(945_284_608L, card.bytes)
                assertEquals("design-female", card.options["voice"])
                assertEquals(setOf("ar", "en"), card.languages.toSet())
                assertTrue(card.artifacts.all { it.sha256.length == 64 && it.bytes > 0 })
                assertEquals("omnivoice-base-Q8_0.gguf", card.artifacts[0].filename)
                assertEquals("2882d887921798aea13d45236556bdf8012842ab6f8cd2690943eead6289f298", card.artifacts[0].sha256)
            }
            if (magpie == 1) {
                val card = library.catalog.single { it.id == "magpie-tts" }
                assertEquals("magpie-tts-local", card.engineId)
                assertEquals(setOf("macos-arm64", "windows-x64"), card.platforms)
                assertEquals(2, card.artifacts.size)
                assertEquals(678_563_360L, card.bytes)
                assertEquals(668_084_575L, card.installedBytes)
                assertEquals("Aria", card.options["voice"])
                assertEquals(setOf("ar", "en", "fr", "de", "hi", "it", "ko", "pt", "es", "vi"), card.languages)
                assertEquals(2, card.rangePackage?.ranges?.size)
                assertEquals(31_076_864L, card.rangePackage?.bytes)
                assertEquals(10, card.rangePackage?.members?.size)
                assertTrue(card.artifacts.all { it.sha256.length == 64 && it.bytes > 0 })
                assertEquals("magpie_tts_multilingual_357m.v2607.f16.gguf", card.artifacts[0].filename)
                assertEquals("fb8e9297138dcc7b5fc51332f361e3cddfd433d4e0bc1d87e16e6aed21f618fc", card.artifacts[0].sha256)
            }
            if (chatterbox == 1) {
                val card = library.catalog.single { it.id == "chatterbox-multilingual-v3" }
                assertEquals("chatterbox-tts-local", card.engineId)
                assertEquals(setOf("macos-arm64"), card.platforms)
                assertEquals(11, card.artifacts.size)
                assertEquals(1_593_714_936L, card.bytes)
                assertEquals("default", card.options["voice"])
                assertEquals(setOf("ar", "en"), card.languages.toSet())
                assertEquals("onnx/speech_encoder.onnx", card.artifacts[0].filename)
                assertEquals("012a9583c0a9560afa11307b585f1e799fca0e1701bdae53fa34766da78f8eae", card.artifacts[0].sha256)
                assertEquals("perth_net_250000.pth.tar", card.artifacts.last().filename)
                assertEquals("a15bce457ebc53ce5e6c9c3f11df78cf7ee2bf9cdab0a798902135b4c4027670", card.artifacts.last().sha256)
            }
            // Every shipped llama translator must use a prompt family the desktop engine implements,
            // and the option the engine reads must be the catalog's own family, not a fallback.
            val supportedFamilies = setOf("eurollm", "riva-translate", "milmmt-46", "hy-mt2", "index-translate", "translategemma")
            val translators = library.catalog.filter { it.engineId == "llama-translation-local" }
            assertTrue(translators.all { it.family in supportedFamilies }, translators.map { it.family }.toString())
            assertTrue(translators.all { it.options["family"] == it.family }, translators.map { it.id to it.options }.toString())
            assertTrue(translators.all { it.artifacts.size == 1 && it.artifacts.single().filename.endsWith(".gguf") })
            if (ct2 > 0) {
                val marian = library.catalog.filter { it.engineId == "marian-local" }
                assertEquals(ct2, marian.size, marian.map { it.id }.toString())
                assertTrue(marian.all { it.artifacts.size > 1 || it.archive?.files?.size == 7 }, marian.map { it.id to it.artifacts.size }.toString())
                val quickmt = marian.single { it.id == "ct2-quickmt-en-ar" }
                assertEquals("0", quickmt.options["profile"])
                assertEquals("en", quickmt.options["sources"])
                assertEquals("ar", quickmt.options["targets"])
                assertEquals(6, quickmt.artifacts.size)
                val japaneseQuickMt = marian.single { it.id == "ct2-quickmt-ja-en-v2" }
                assertEquals(mapOf("profile" to "0", "backend" to "ct2", "family" to "ct2", "sources" to "ja", "targets" to "en"), japaneseQuickMt.options)
                assertEquals(211_304_082L, japaneseQuickMt.bytes)
                assertEquals(quickmt.artifacts.map { it.filename }, japaneseQuickMt.artifacts.map { it.filename })
            }
            assertTrue(library.catalog.flatMap { it.artifacts }.all { it.url.startsWith("https://") && it.sha256.length == 64 && it.bytes > 0 })
            val fake = directory.resolve("ggml-tiny-q5_1.bin"); Files.write(fake, byteArrayOf(1, 2, 3))
            assertFailsWith<IllegalStateException> { library.verify("whisper-tiny-q5_1", fake) }
            library.refresh(); assertTrue(library.installations.value.values.none { it.ready })
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun setupRoundTripsMultiComponentPins() {
        val options = mapOf(
            "profile" to "0", "sources" to "en", "targets" to "ar",
            "sha256.model.bin" to "a".repeat(64),
        )
        val config = PipelineConfig(translation = EngineSelection("marian-local", "ct2-quickmt-en-ar", "/private/model", options = options))
        val decoded = SetupCodec.decode(SetupCodec.encode(config))
        assertEquals(options, decoded.translation!!.options)
        assertEquals("/private/model", decoded.translation!!.modelPath)
    }
}
