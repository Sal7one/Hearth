package com.sal7one.transiber.models

import com.sal7one.common_jni.speech.SpeechBackend
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.hearth.core.models.TinyAsrEnglishArabic
import com.sal7one.transiber.byok.CloudConfigStore.SttMode
import com.sal7one.transiber.caption.*
import com.sal7one.transiber.downloads.DownloadAssets
import com.sal7one.transiber.downloads.TinyAsrVadReuse
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TinyAsrTest {
    @Test fun everyPackHasOneProfileAndTwoPinnedDownloadAssets() {
        val packs = TinyAsrCatalog.packs
        assertEquals(38, packs.size)
        assertEquals(packs.map { it.id }.toSet(),
            SpeechProfile.entries.filter { it.backend == SpeechBackend.TINYASR }.map { it.id }.toSet())
        assertEquals(packs.map { it.id }.toSet(),
            SpeechArtifactCatalog.forEngine(CaptionEngineChoice.TINYASR).map { it.id }.toSet())
        packs.forEach { pack ->
            val group = checkNotNull(SpeechComponents.find(pack.id))
            assertEquals(pack.id, group.profile.id)
            assertEquals(TinyAsrCatalog.REVISION, group.revision)
            assertEquals(pack.languages.toSet(), group.profile.capabilities.sourceLanguages)
            assertEquals(pack.languages.size == 1, group.profile.acceptsSource("auto"))
            assertEquals(2, group.parts.size)
            for ((role, file) in mapOf("model" to pack.model, "frontend" to TinyAsrCatalog.vad)) {
                val part = group.parts.single { it.role == role }
                assertEquals(file.filename, part.fileName)
                assertEquals(file.url, part.url)
                val asset = checkNotNull(DownloadAssets.find(part.id))
                assertEquals(file.sha256, asset.sha256)
                assertEquals(file.bytes, asset.bytes)
                assertEquals(pack.model.bytes + TinyAsrCatalog.vad.bytes, asset.installedBytes)
            }
        }
    }

    @Test fun activePackControlsLanguagesAndPreservesTheRecognitionScript() {
        val spanish = activateSpeechModel(CaptionOverlayConfig(streamLanguage = "es"), SpeechProfile.TINYASR_EN_ES_IT_PT, "speech-a")
        val western = CaptionLanguageModel(SpeechProfile.TINYASR_EN_ES_IT_PT.id)
        assertEquals(CaptionEngineChoice.TINYASR, spanish.engine)
        assertEquals("es", spanish.streamLanguage)
        assertEquals(setOf("en", "es", "it", "pt"), CaptionLanguages.source(spanish, SttMode.BATCH, western).codes)
        assertEquals(spanish, spanish.selectSpokenLanguage("auto"))

        val chinese = activateSpeechModel(spanish, SpeechProfile.TINYASR_ZH, "speech-b")
        val model = CaptionLanguageModel(SpeechProfile.TINYASR_ZH.id)
        assertEquals("zh-hans", chinese.streamLanguage)
        assertEquals(setOf("zh-hans", "zh-hant"), CaptionLanguages.source(chinese, SttMode.BATCH, model).codes)
        val traditional = chinese.selectSpokenLanguage("zh-hant")
        assertEquals("zh-hant", CaptionLanguages.effectiveSource(traditional, SttMode.BATCH, model))
        assertEquals("zh", CaptionLanguages.translationSource(traditional, SttMode.BATCH, model))
        val arabic = activateSpeechModel(traditional, SpeechProfile.TINYASR_AR, "speech-c")
            .selectSpokenLanguage("ar-levantine")
        val ar = CaptionLanguageModel(SpeechProfile.TINYASR_AR.id)
        assertEquals("ar-levantine", CaptionLanguages.effectiveSource(arabic, SttMode.BATCH, ar))
        assertEquals("ar", CaptionLanguages.translationSource(arabic, SttMode.BATCH, ar))
    }

    @Test fun captionSwitchChangesBothTheInstalledIdAndExplicitLanguage() {
        val english = LocalSpeechModel("speech-english", SpeechProfile.TINYASR_EN_ES_IT_PT, File("en"))
        val another = LocalSpeechModel("speech-alternate", SpeechProfile.TINYASR_EN_RU_UK, File("ru"))
        val arabic = LocalSpeechModel("speech-arabic", SpeechProfile.TINYASR_AR, File("ar"))
        val all = listOf(another, arabic, english)
        val start = CaptionOverlayConfig(engine = CaptionEngineChoice.TINYASR, modelId = english.id, streamLanguage = "en")
        assertTrue(tinyAsrCaptionSwitches(start, listOf(english)).isEmpty())
        assertTrue(tinyAsrCaptionSwitches(start.copy(mode = CaptionMode.TRANSLATE), all).isEmpty())
        assertTrue(tinyAsrCaptionSwitches(start.copy(modelId = "missing"), all).isEmpty())
        assertEquals(another, tinyAsrCaptionSwitches(start.copy(modelId = another.id), all)["en"])
        assertEquals(start, start.switchTinyAsrLanguage("ar", english))
        assertEquals(start, start.switchTinyAsrLanguage("auto", arabic))
        val next = start.switchTinyAsrLanguage("ar", tinyAsrCaptionSwitches(start, all).getValue("ar"))
        assertEquals(start.copy(modelId = arabic.id, streamLanguage = "ar"), next)
        assertEquals(start, next.switchTinyAsrLanguage("en", tinyAsrCaptionSwitches(next, all).getValue("en")))
        val gulf = next.copy(streamLanguage = "ar-gulf")
        assertEquals(gulf, gulf.switchTinyAsrLanguage("ar", arabic))
    }

    @Test fun onlyVerifiedTinyAsrFrontendBytesAreReusable() {
        for (pack in TinyAsrEnglishArabic.packs) {
            assertTrue(TinyAsrVadReuse.matchesPin(pack.id + "-frontend"))
            assertFalse(TinyAsrVadReuse.matchesPin(pack.id + "-model"))
        }
        assertFalse(TinyAsrVadReuse.matchesPin("tinyasr-unknown-frontend"))
        assertNull(TinyAsrVadReuse.read { throw SecurityException("No longer available") })
        assertNull(TinyAsrVadReuse.read { byteArrayOf(1).inputStream() })
        assertNull(TinyAsrVadReuse.read { ByteArray(TinyAsrCatalog.vad.bytes.toInt()).inputStream() })
        assertNull(TinyAsrVadReuse.read { ByteArray(TinyAsrCatalog.vad.bytes.toInt() + 1).inputStream() })
    }

    @Test fun installedArabicAndEnglishRemainIndependentWithACopiedVad() {
        val path = System.getenv("HEARTH_TINYASR_MODELS")
        assumeTrue("Set HEARTH_TINYASR_MODELS to the publisher directory", !path.isNullOrBlank())
        val files = File(requireNotNull(path))
        assumeTrue("Include the Arabic pack", files.resolve(TinyAsrEnglishArabic.arabic.model.filename).isFile)
        val root = Files.createTempDirectory("tinyasr-pair").toFile()
        try {
            val store = LocalSpeechModels(root)
            val english = checkNotNull(SpeechComponents.find(TinyAsrEnglishArabic.english.id))
            val arabic = checkNotNull(SpeechComponents.find(TinyAsrEnglishArabic.arabic.id))
            val first = store.installComponents(english, { files.resolve(it.fileName).inputStream() })
            val vad = checkNotNull(TinyAsrVadReuse.read { first.root.resolve(TinyAsrCatalog.vad.filename).inputStream() })
            val second = store.installComponents(arabic, {
                if (it.role == "frontend") vad.inputStream() else files.resolve(it.fileName).inputStream()
            })
            assertEquals(first, store.installComponents(english, { error("Verified English pack should be reused") }))
            assertEquals(2, store.list().size)
            val damaged = second.copy(id = "damaged", root = root.resolve("damaged"))
            assertTrue(damaged.root.mkdirs())
            val checked = resolveTinyAsrCopies(listOf(damaged, first, second), first.id)
            assertEquals(listOf(first, second), checked)
            assertTrue(first.root.deleteRecursively())
            assertTrue(SpeechCatalogInstallations(root).matchesComponents(second, arabic, true))
        } finally { root.deleteRecursively() }
    }

    @Test fun evenSelfConsistentReplacementFilesCannotOverridePublisherPins() {
        val group = checkNotNull(SpeechComponents.find("tinyasr-en-es-it-pt"))
        val fake = "not a TinyASR model".toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(fake).joinToString("") { "%02x".format(it) }
        val forged = group.copy(parts = group.parts.map { it.copy(bytes = fake.size.toLong(), sha256 = sha) })
        val work = Files.createTempDirectory("tinyasr-rejection").toFile()
        try {
            val failure = runCatching { SpeechComponentPackage.stage(forged, work, { fake.inputStream() }) }.exceptionOrNull()
            assertTrue(failure.toString(), failure?.message?.contains("Wrong TinyASR component") == true)
        } finally {
            work.deleteRecursively()
        }
    }

    @Test fun bareZipOnlyAcceptsTheExactPublisherPairAndAlwaysRechecksItsBytes() {
        val pack = TinyAsrCatalog.packs.first()
        val names = setOf(pack.model.filename, TinyAsrCatalog.vad.filename)
        assertNotNull(SpeechComponentPackage.tinyAsrManifest(names))
        assertNull(SpeechComponentPackage.tinyAsrManifest(names + "extra.txt"))
        assertNull(SpeechComponentPackage.tinyAsrManifest(names + SpeechModelPackage.MANIFEST))
        assertNull(SpeechComponentPackage.tinyAsrManifest(setOf("nested/" + pack.model.filename, TinyAsrCatalog.vad.filename)))
        val work = Files.createTempDirectory("tinyasr-invalid-zip").toFile()
        try {
            val zip = work.resolve("invalid.zip")
            ZipOutputStream(zip.outputStream()).use { output ->
                names.forEach { name ->
                    output.putNextEntry(ZipEntry(name))
                    output.write(byteArrayOf(1, 2, 3))
                    output.closeEntry()
                }
            }
            val models = LocalSpeechModels(work.resolve("imports"))
            val failure = runCatching { zip.inputStream().use { models.importZip(it) } }.exceptionOrNull()
            assertTrue(failure.toString(), failure?.message?.contains("Speech asset missing or wrong size") == true)
            assertTrue(models.list().isEmpty())
        } finally {
            work.deleteRecursively()
        }
    }

    @Test fun publisherFilesRoundTripThroughAutomaticPackagingAndOfflineZipImport() {
        val path = System.getenv("HEARTH_TINYASR_MODELS")
        assumeTrue("Set HEARTH_TINYASR_MODELS to the local publisher models directory", !path.isNullOrBlank())
        val files = File(requireNotNull(path))
        val work = Files.createTempDirectory("tinyasr-import").toFile()
        try {
            val group = checkNotNull(SpeechComponents.find("tinyasr-en-es-it-pt"))
            val staged = SpeechComponentPackage.stage(group, work, { files.resolve(it.fileName).inputStream() })
            assertEquals(group.profile, SpeechModelPackage.verify(staged).profile)
            val root = work.resolve("imports")
            val zip = work.resolve("pack.zip")
            for (includeManifest in listOf(true, false)) {
                ZipOutputStream(zip.outputStream()).use { output ->
                    checkNotNull(staged.listFiles()).forEach { file ->
                        if (!includeManifest && file.name == SpeechModelPackage.MANIFEST) return@forEach
                        output.putNextEntry(ZipEntry(file.name))
                        file.inputStream().use { it.copyTo(output) }
                        output.closeEntry()
                    }
                }
                val imported = zip.inputStream().use { LocalSpeechModels(root).importZip(it) }
                assertEquals(group.profile, imported.profile)
                assertTrue(SpeechCatalogInstallations(root).matchesComponents(imported, group, true))
            }
        } finally {
            work.deleteRecursively()
        }
    }
}
