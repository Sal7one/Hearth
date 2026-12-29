package com.sal7one.transiber.translation

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.os.Build
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.Ct2File
import com.sal7one.common_jni.translation.Ct2ModelSpec
import com.sal7one.transiber.byok.CloudConfigStore.SttMode
import com.sal7one.transiber.caption.CaptionConfigStore
import com.sal7one.transiber.caption.CaptionEngineChoice
import com.sal7one.transiber.caption.CaptionLanguages
import com.sal7one.transiber.caption.CaptionMode
import com.sal7one.transiber.caption.CaptionOverlayConfig
import com.sal7one.transiber.caption.TranslationTarget
import com.sal7one.transiber.caption.checkCaptionTranslationSetup
import com.sal7one.transiber.caption.readCaptionTranslationReadiness
import com.sal7one.transiber.downloads.DownloadAssets
import com.sal7one.transiber.downloads.DownloadSpec
import com.sal7one.transiber.downloads.FileDownload
import com.sal7one.transiber.downloads.FileDownloads
import com.sal7one.transiber.preferences.ModelSourceBindings
import com.sal7one.transiber.preferences.UserPreferences
import com.sal7one.transiber.setup.LocalBundlePresets
import com.sal7one.transiber.setup.PortableSetup
import com.sal7one.transiber.setup.PortableSetupActions
import com.sal7one.transiber.setup.PortableSetupCatalog
import com.sal7one.transiber.setup.PortableTranslationStage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowVMRuntime
import org.robolectric.util.ReflectionHelpers

/** End-to-end Android wiring checks for Melser v67 EN->ES without downloading or loading real weights. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class Ct2MelserIntegrationTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val melserId = "ct2-melser-v67-en-es"
    private val melserSpec get() = checkNotNull(Ct2Catalog.find(melserId))
    private val downloadPrefs get() = context.getSharedPreferences("file_downloads", Context.MODE_PRIVATE)

    @Before fun prepare() {
        arm64()
        runBlocking { UserPreferences.initialize(context) }
        downloadPrefs.edit().clear().commit()
        File(context.filesDir, "ct2-models").deleteRecursively()
    }

    @After fun cleanup() {
        runBlocking {
            ModelSourceBindings.forget(context, melserId)
            CaptionConfigStore.update(context) { CaptionOverlayConfig() }
        }
        downloadPrefs.edit().clear().commit()
        File(context.filesDir, "ct2-models").deleteRecursively()
    }

    private fun arm64() {
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a"))
        ShadowVMRuntime.setIs64Bit(true)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { archive ->
            entries.forEach { (name, content) ->
                archive.putNextEntry(ZipEntry(name))
                archive.write(content)
                archive.closeEntry()
            }
        }
    }.toByteArray()

    private fun sparse(file: File, bytes: Long) {
        file.parentFile!!.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
    }

    private fun installSparseRealMelser(): File {
        val dir = Ct2Package.directory(context, melserSpec).apply { mkdirs() }
        melserSpec.files.forEach { component -> sparse(File(dir, component.name), component.bytes) }
        return dir
    }

    @Test fun catalogDownloadPartsAndAssetsExposeExactPinnedNestedUrls() {
        val spec = melserSpec
        assertEquals(73_948_856L, spec.bytes)
        assertNull(spec.archive)
        assertTrue(spec.downloadEnabled)
        assertTrue(spec.storedInt8)
        assertFalse(spec.quickMtInt8)
        assertTrue(spec.usesInt8Compute)

        val parts = Ct2Package.parts(spec)
        assertEquals(5, parts.size)
        parts.forEachIndexed { index, part ->
            assertEquals("$melserId-file-$index", part.id)
            assertEquals(part, Ct2Package.part(part.id))
            val parsed = DownloadSpec.parse(part.file.url, part.downloadName)
            assertEquals(part.file.url, parsed.url)
            val asset = checkNotNull(DownloadAssets.find(part.id))
            assertEquals(part.file.url, asset.url)
            assertEquals(part.file.bytes, asset.bytes)
            assertEquals(part.file.sha256, asset.sha256)
            assertEquals(spec.bytes, asset.installedBytes)
        }
        assertTrue(parts.first { it.file.name == "src.spm.model" }.file.url.endsWith("/ctranslate2/tiny-en-es-int8/source.spm"))
        assertTrue(parts.first { it.file.name == "tgt.spm.model" }.file.url.endsWith("/ctranslate2/tiny-en-es-int8/target.spm"))
    }

    @Test fun offlineZipImportAcceptsMappedPackageAndRejectsUnmappedCorruptOrNonArm64Archives() {
        val payload = linkedMapOf(
            "model.bin" to "melser-int8-weights-fixture".toByteArray(),
            "config.json" to "{\"add_source_eos\":false,\"decoder_start_token\":\"</s>\"}".toByteArray(),
            "shared_vocabulary.json" to "[\"</s>\",\"<unk>\"]".toByteArray(),
            "src.spm.model" to "melser-source-sentencepiece-fixture".toByteArray(),
            "tgt.spm.model" to "melser-target-sentencepiece-fixture-bytes".toByteArray(),
        )
        val fixtureSpec: Ct2ModelSpec = melserSpec.copy(
            files = payload.map { (name, bytes) ->
                val remote = when (name) {
                    "src.spm.model" -> "source.spm"
                    "tgt.spm.model" -> "target.spm"
                    else -> name
                }
                Ct2File(
                    name = name,
                    bytes = bytes.size.toLong(),
                    sha256 = sha256(bytes),
                    repo = "melser/es-en-translate-tiny-en-es-v67",
                    revision = "43ef953b176c06f4b48fe30f9ce1eb068f917cb9",
                    downloadUrl = "https://huggingface.co/melser/es-en-translate-tiny-en-es-v67/resolve/43ef953b176c06f4b48fe30f9ce1eb068f917cb9/ctranslate2/tiny-en-es-int8/$remote",
                )
            },
        )
        val manifest = JSONObject().put("schemaVersion", 1).put("modelId", melserId).toString().toByteArray()
        val validZip = zip(payload + (Ct2Package.MANIFEST to manifest))

        val (imported, installedDir) = Ct2Package.importZip(context, ByteArrayInputStream(validZip), listOf(fixtureSpec)) {}
        assertEquals(melserId, imported.id)
        assertEquals(Ct2Package.directory(context, fixtureSpec), installedDir)
        assertTrue(Ct2Package.installed(context, fixtureSpec))
        fixtureSpec.verify(installedDir)
        assertEquals(melserId, JSONObject(File(installedDir, Ct2Package.MANIFEST).readText()).getString("modelId"))
        assertTrue(File(context.filesDir, "ct2-models").listFiles().orEmpty().none { it.name.startsWith(".") })

        // Unmapped upstream source.spm / target.spm names must be rejected by Ct2Package/Ct2Archive.
        val unmappedZip = zip(
            mapOf(
                Ct2Package.MANIFEST to manifest,
                "model.bin" to payload.getValue("model.bin"),
                "config.json" to payload.getValue("config.json"),
                "shared_vocabulary.json" to payload.getValue("shared_vocabulary.json"),
                "source.spm" to payload.getValue("src.spm.model"),
                "target.spm" to payload.getValue("tgt.spm.model"),
            ),
        )
        val badHashZip = zip(
            payload + mapOf(
                Ct2Package.MANIFEST to manifest,
                "model.bin" to ByteArray(payload.getValue("model.bin").size) { 0x55 },
            ),
        )
        val swappedSpmZip = zip(
            payload + mapOf(
                Ct2Package.MANIFEST to manifest,
                "src.spm.model" to payload.getValue("tgt.spm.model"),
                "tgt.spm.model" to payload.getValue("src.spm.model"),
            ),
        )
        val nestedPathZip = zip(
            mapOf(
                Ct2Package.MANIFEST to manifest,
                "ctranslate2/tiny-en-es-int8/model.bin" to payload.getValue("model.bin"),
                "config.json" to payload.getValue("config.json"),
                "shared_vocabulary.json" to payload.getValue("shared_vocabulary.json"),
                "src.spm.model" to payload.getValue("src.spm.model"),
                "tgt.spm.model" to payload.getValue("tgt.spm.model"),
            ),
        )
        val wrongIdentityZip = zip(
            payload + (Ct2Package.MANIFEST to JSONObject().put("schemaVersion", 1).put("modelId", "ct2-quickmt-en-ar").toString().toByteArray()),
        )
        for (badZip in listOf(unmappedZip, badHashZip, swappedSpmZip, nestedPathZip, wrongIdentityZip)) {
            assertThrows(Exception::class.java) {
                Ct2Package.importZip(context, ByteArrayInputStream(badZip), listOf(fixtureSpec)) {}
            }
            // Previous verified install stays intact and no staging residue remains.
            fixtureSpec.verify(installedDir)
            assertTrue(File(context.filesDir, "ct2-models").listFiles().orEmpty().none { it.name.startsWith(".") })
        }

        // Non-ARM64 ABI must reject import before reading the stream.
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("x86_64"))
        var read = false
        val guarded = object : ByteArrayInputStream(validZip) {
            override fun read(): Int { read = true; return super.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int { read = true; return super.read(b, off, len) }
        }
        val abiError = assertThrows(IllegalStateException::class.java) {
            Ct2Package.importZip(context, guarded, listOf(fixtureSpec)) {}
        }
        assertTrue(abiError.message.orEmpty(), abiError.message.orEmpty().contains("ARM64 runtime"))
        assertFalse(read)
    }

    @Test fun readinessAndCaptionSetupEnforceInstallDirectionAndArm64Abi() = runBlocking {
        val enToEs = CaptionOverlayConfig(
            engine = CaptionEngineChoice.QWEN,
            mode = CaptionMode.TRANSLATE,
            localTranslationEnabled = true,
            textTranslationProviderId = "local",
            localTranslationModelId = melserId,
            streamLanguage = "en",
            target = TranslationTarget.of("es"),
        )
        assertFalse(Ct2Package.installed(context, melserSpec))
        assertFalse(TranslationOptions.installed(context, melserId))
        assertEquals("Melser v67 · English → Spanish · INT8", TranslationOptions.label(melserId))
        assertEquals(setOf("en"), TranslationOptions.sourceLanguages(melserId))
        assertEquals(setOf("es"), TranslationOptions.targetLanguages(melserId, "en"))
        assertTrue(TranslationOptions.targetLanguages(melserId, "es").isEmpty())
        assertTrue(TranslationOptions.supports(melserId, "en", "es"))
        assertFalse(TranslationOptions.supports(melserId, "es", "en"))
        assertFalse(TranslationOptions.supports(melserId, "en", "ar"))

        // Missing package is blocked in both general and caption readiness.
        val missingError = assertThrows(IllegalStateException::class.java) {
            runBlocking { checkTranslationSetup(context, melserId, "local", "en", "es") }
        }
        assertTrue(missingError.message.orEmpty(), missingError.message.orEmpty().contains("Install"))
        val missingCaption = readCaptionTranslationReadiness {
            checkCaptionTranslationSetup(context, enToEs, SttMode.BATCH)
        }
        assertFalse(missingCaption.ready)
        assertTrue(missingCaption.detail, missingCaption.detail.contains("Install"))

        // Once all five pinned files are present, en -> es is ready while es -> en and en -> ar are rejected.
        installSparseRealMelser()
        assertTrue(Ct2Package.installed(context, melserSpec))
        assertTrue(TranslationOptions.installed(context, melserId))
        assertTrue(melserId in installedTranslatorChoices(context, emptyList()))

        val readyDetail = checkTranslationSetup(context, melserId, "local", "en", "es")
        assertTrue(readyDetail, readyDetail.contains("Melser v67"))
        val readyCaption = readCaptionTranslationReadiness {
            checkCaptionTranslationSetup(context, enToEs, SttMode.BATCH)
        }
        assertTrue(readyCaption.detail, readyCaption.ready)
        assertEquals(setOf("es"), CaptionLanguages.target(enToEs, SttMode.BATCH).codes)

        val reverseCaption = readCaptionTranslationReadiness {
            checkCaptionTranslationSetup(
                context,
                enToEs.copy(streamLanguage = "es", target = TranslationTarget.ENGLISH),
                SttMode.BATCH,
            )
        }
        assertFalse(reverseCaption.ready)
        assertTrue(reverseCaption.detail, reverseCaption.detail.contains("does not support es → en"))
        assertTrue(CaptionLanguages.target(enToEs.copy(streamLanguage = "es", target = TranslationTarget.ENGLISH), SttMode.BATCH).codes.isEmpty())

        val arabicCaption = readCaptionTranslationReadiness {
            checkCaptionTranslationSetup(
                context,
                enToEs.copy(target = TranslationTarget.ARABIC),
                SttMode.BATCH,
            )
        }
        assertFalse(arabicCaption.ready)
        assertTrue(arabicCaption.detail, arabicCaption.detail.contains("does not support en → ar"))

        // Non-ARM64 ABI blocks readiness and opening even when files exist on disk.
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("x86_64"))
        val nonArmReadiness = readCaptionTranslationReadiness {
            checkCaptionTranslationSetup(context, enToEs, SttMode.BATCH)
        }
        assertFalse(nonArmReadiness.ready)
        assertTrue(nonArmReadiness.detail, nonArmReadiness.detail.contains("ARM64 runtime"))
        val openError = assertThrows(IllegalStateException::class.java) {
            ConversationTranslationSettings.snapshot(context, melserId, "local").open(context)
        }
        assertTrue(openError.message.orEmpty(), openError.message.orEmpty().contains("ARM64 runtime"))
    }

    @Test fun portableSetupSupportsExplicitMelserWhileRetainingExistingBundleDefaults() = runBlocking {
        // Default presets must stay on SMaLL-100 for en -> es and QuickMT for en -> ar.
        val enEsChoices = LocalBundlePresets.choices(
            translates = true,
            source = "en",
            target = "es",
            translationOnly = false,
            supportsCt2 = true,
            supportsArm64Speech = true,
        )
        assertEquals("ct2-small100-int8", enEsChoices.first().translatorId)
        assertTrue(enEsChoices.none { it.translatorId == melserId })
        val enEsTyped = LocalBundlePresets.choices(
            translates = true,
            source = "en",
            target = "es",
            translationOnly = true,
            supportsCt2 = true,
            supportsArm64Speech = true,
        )
        assertTrue(enEsTyped.none { it.translatorId == melserId })

        val enArChoices = LocalBundlePresets.choices(
            translates = true,
            source = "en",
            target = "ar",
            translationOnly = false,
            supportsCt2 = true,
            supportsArm64Speech = true,
        )
        assertEquals("ct2-quickmt-en-ar", enArChoices.first().translatorId)

        // Explicit Melser portable stage validates direction, round-trips JSON, and previews install status.
        val validStage = PortableTranslationStage(melserId, "en", "es")
        assertTrue(PortableSetupCatalog.supportsLocalTranslation(null, validStage))
        assertFalse(PortableSetupCatalog.supportsLocalTranslation(null, PortableTranslationStage(melserId, "es", "en")))
        assertFalse(PortableSetupCatalog.supportsLocalTranslation(null, PortableTranslationStage(melserId, "en", "ar")))
        assertThrows(IllegalArgumentException::class.java) {
            PortableTranslationStage(melserId, "en", "es", arabicDialect = "ars")
        }

        val setup = PortableSetup("Melser EN to ES", translation = validStage)
        assertEquals(setup, PortableSetup.parse(setup.toJson()))
        val actions = PortableSetupActions(context)

        val beforeInstall = actions.preview(setup)
        assertFalse(beforeInstall.ready)
        assertEquals(listOf(melserId), beforeInstall.missingTranslationIds)
        assertTrue(beforeInstall.issues.isEmpty())

        installSparseRealMelser()
        val afterInstall = actions.preview(setup)
        assertTrue(afterInstall.issues.joinToString(), afterInstall.ready)
        assertTrue(afterInstall.missingTranslationIds.isEmpty())
    }

    @Test fun selectionCaptionsAndUninstallTransitionCleanly() = runBlocking {
        installSparseRealMelser()
        val part = Ct2Package.parts(melserSpec).first()
        val before = CaptionOverlayConfig(
            engine = CaptionEngineChoice.PHONON,
            modelId = "selected-speech",
            streamLanguage = "en",
            mode = CaptionMode.CAPTIONS,
            target = TranslationTarget.ARABIC,
            textTranslationProviderId = "deepl",
            localTranslationModelId = "ct2-small100-int8",
            minimalHeader = true,
        )
        CaptionConfigStore.update(context) { before }
        val record = JSONObject()
            .put("id", -801L)
            .put("model", part.id)
            .put("phase", "Installed")
            .put("installed", melserId)
        downloadPrefs.edit().putString("download_-801", record.toString()).commit()
        val row = FileDownload(
            id = -801L,
            title = part.downloadName,
            status = DownloadManager.STATUS_SUCCESSFUL,
            reason = 0,
            bytes = part.file.bytes,
            total = part.file.bytes,
            phase = "Installed",
            installedId = melserId,
            modelId = part.id,
        )

        FileDownloads(context).selectInstalled(row)
        val active = CaptionConfigStore.config(context).first()
        assertEquals(
            before.copy(
                mode = CaptionMode.TRANSLATE,
                textTranslationProviderId = "local",
                localTranslationEnabled = true,
                localTranslationModelId = melserId,
                target = TranslationTarget.of("es"),
            ),
            active,
        )
        assertTrue(ConversationTranslationSettings.supports(context, melserId, "en", "es"))
        assertFalse(ConversationTranslationSettings.supports(context, melserId, "es", "en"))
        assertEquals(
            "Melser v67 · English → Spanish · INT8",
            ConversationTranslationSettings.snapshot(context, melserId, "local").label,
        )
        val installedBinding = ModelSourceBindings.recheck(context).single { it.modelId == melserId }
        assertTrue(installedBinding.error.orEmpty(), installedBinding.available)

        // Uninstall deletes the model directory; readiness, chooser inventory, setup preview and bindings all reflect removal.
        assertTrue(Ct2Package.directory(context, melserSpec).deleteRecursively())
        assertFalse(Ct2Package.installed(context, melserSpec))
        assertFalse(TranslationOptions.installed(context, melserId))
        assertFalse(melserId in installedTranslatorChoices(context, emptyList()))

        val afterUninstallReadiness = readCaptionTranslationReadiness {
            checkCaptionTranslationSetup(context, active.copy(engine = CaptionEngineChoice.QWEN), SttMode.BATCH)
        }
        assertFalse(afterUninstallReadiness.ready)
        assertTrue(afterUninstallReadiness.detail, afterUninstallReadiness.detail.contains("Install"))

        val afterUninstallBinding = ModelSourceBindings.recheck(context).single { it.modelId == melserId }
        assertFalse(afterUninstallBinding.available)
        assertTrue(afterUninstallBinding.error.orEmpty(), afterUninstallBinding.error.orEmpty().contains("missing or truncated"))

        val afterUninstallPreview = PortableSetupActions(context).preview(
            PortableSetup("Melser EN to ES", translation = PortableTranslationStage(melserId, "en", "es")),
        )
        assertFalse(afterUninstallPreview.ready)
        assertEquals(listOf(melserId), afterUninstallPreview.missingTranslationIds)
    }
}
