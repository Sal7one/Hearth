package com.sal7one.transiber.caption

import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.speech.*
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.transiber.models.SpeechComponentPackage
import com.sal7one.transiber.models.SpeechDownloads
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException

internal val CaptionEngineChoice.speechBackend: SpeechBackend? get() = when (this) {
    CaptionEngineChoice.MOONSHINE -> SpeechBackend.MOONSHINE
    CaptionEngineChoice.QWEN -> SpeechBackend.QWEN3_ASR
    CaptionEngineChoice.OMNILINGUAL -> SpeechBackend.OMNILINGUAL_CTC
    CaptionEngineChoice.TINYASR -> SpeechBackend.TINYASR
    CaptionEngineChoice.PARAKEET -> SpeechBackend.PARAKEET
    CaptionEngineChoice.TSTT -> SpeechBackend.TSTT
    CaptionEngineChoice.PHONON -> SpeechBackend.PHONON
    CaptionEngineChoice.NEMOTRON -> SpeechBackend.NEMOTRON_3_5
    CaptionEngineChoice.TRANSCRIBEPSY -> SpeechBackend.TRANSCRIBEPSY
    CaptionEngineChoice.COHERE -> SpeechBackend.COHERE
    CaptionEngineChoice.COHERE_V2 -> SpeechBackend.COHERE_V2
    CaptionEngineChoice.FUNASR_MLT -> SpeechBackend.FUNASR_MLT
    CaptionEngineChoice.VOXTRAL -> SpeechBackend.VOXTRAL_REALTIME
    CaptionEngineChoice.AUDAR -> SpeechBackend.AUDAR
    CaptionEngineChoice.OWSM -> SpeechBackend.OWSM
    else -> null
}
internal val SpeechProfile.captionEngine: CaptionEngineChoice get() = when (backend) {
    SpeechBackend.MOONSHINE -> CaptionEngineChoice.MOONSHINE
    SpeechBackend.QWEN3_ASR -> CaptionEngineChoice.QWEN
    SpeechBackend.OMNILINGUAL_CTC -> CaptionEngineChoice.OMNILINGUAL
    SpeechBackend.TINYASR -> CaptionEngineChoice.TINYASR
    SpeechBackend.PARAKEET -> CaptionEngineChoice.PARAKEET
    SpeechBackend.TSTT -> CaptionEngineChoice.TSTT
    SpeechBackend.PHONON -> CaptionEngineChoice.PHONON
    SpeechBackend.NEMOTRON_3_5 -> CaptionEngineChoice.NEMOTRON
    SpeechBackend.TRANSCRIBEPSY -> CaptionEngineChoice.TRANSCRIBEPSY
    SpeechBackend.COHERE -> CaptionEngineChoice.COHERE
    SpeechBackend.COHERE_V2 -> CaptionEngineChoice.COHERE_V2
    SpeechBackend.FUNASR_MLT -> CaptionEngineChoice.FUNASR_MLT
    SpeechBackend.VOXTRAL_REALTIME -> CaptionEngineChoice.VOXTRAL
    SpeechBackend.AUDAR -> CaptionEngineChoice.AUDAR
    SpeechBackend.OWSM -> CaptionEngineChoice.OWSM
}
internal val SpeechProfile.label: String get() = when (this) {
    SpeechProfile.TSTT_PARAKEET_110M, SpeechProfile.TSTT_CONFORMER_SMALL,
    SpeechProfile.TSTT_COHERE_NANO_Q8 -> "tstt · " + checkNotNull(TsttCatalog.find(id)).label
    SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN,
    SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8 -> checkNotNull(GgufSpeechCatalog.find(id)).label
    SpeechProfile.COHERE_ARABIC_07_2026 -> "Cohere Transcribe Arabic · Q4_K_M"
    SpeechProfile.COHERE_TRANSCRIBE_2 -> "Cohere Transcribe 2 · 2B · Q4_K_M"
    SpeechProfile.COHERE_NEMOTRON_SPEAKERS -> "Cohere Nano + NVIDIA Nemotron 3 · 8 speakers"
    SpeechProfile.COHERE_TRANSCRIBE_2_NANO -> "Cohere Transcribe 2 Nano · Q4_K_M"
    SpeechProfile.AUDAR_ASR_V1_FLASH -> "Audar-ASR V1 Flash"
    SpeechProfile.OWSM_V4_BASE_102M -> "OWSM v4 Base 102M"
    SpeechProfile.FUNASR_MLT_NANO_2512 -> "Fun-ASR MLT Nano · Q8_0"
    SpeechProfile.VOXTRAL_MINI_REALTIME_2602 -> "Voxtral Mini Realtime · Q4_K_M"
    SpeechProfile.MOONSHINE_TINY_EN -> "Moonshine Tiny · English"
    SpeechProfile.MOONSHINE_BASE_EN -> "Moonshine Base · English"
    SpeechProfile.MOONSHINE_BASE_AR -> "Moonshine Base · Arabic"
    SpeechProfile.MOONSHINE_BASE_ES -> "Moonshine Base · Spanish"
    SpeechProfile.MOONSHINE_TINY_JA -> "Moonshine Tiny · Japanese"
    SpeechProfile.MOONSHINE_TINY_KO -> "Moonshine Tiny · Korean"
    SpeechProfile.MOONSHINE_BASE_JA -> "Moonshine Base · Japanese"
    SpeechProfile.MOONSHINE_BASE_UK -> "Moonshine Base · Ukrainian"
    SpeechProfile.MOONSHINE_BASE_VI -> "Moonshine Base · Vietnamese"
    SpeechProfile.MOONSHINE_BASE_ZH -> "Moonshine Base · Chinese"
    SpeechProfile.QWEN3_ASR_0_6B -> "Qwen3-ASR 0.6B"
    SpeechProfile.QWEN3_ASR_1_7B -> "Qwen3-ASR 1.7B (larger; phone performance unverified)"
    SpeechProfile.OMNILINGUAL_CTC_300M_V2 -> "Omnilingual CTC 300M v2 · experimental"
    SpeechProfile.PHONON_2 -> "Phonon 2 · English"
    SpeechProfile.PHONON_2_5 -> "Phonon 2.5 · 25 European languages"
    SpeechProfile.NEMOTRON_3_5_ASR_0_6B -> "Nemotron 3.5 ASR 0.6B"
    SpeechProfile.TRANSCRIBEPSY_250M_EU_SUB -> "TranscribePsy 250M · European languages"
    else -> checkNotNull(TinyAsrCatalog.find(id)).label
}
internal data class LocalSpeechModel(
    val id: String,
    val profile: SpeechProfile,
    val root: File,
    val installedLabel: String = profile.label,
)
internal data class LocalSpeechModelSnapshot(val models: List<LocalSpeechModel>, val issues: List<String>)

/** Filenames only select the candidate. installPublisher still checks its size and SHA-256. */
internal fun publisherSpeechForImport(backend: SpeechBackend, fileName: String): com.sal7one.transiber.models.SpeechDownload? {
    val known = SpeechDownloads.findByFileName(fileName)
    if (backend == SpeechBackend.TSTT || fileName.endsWith(".tstt", ignoreCase = true))
        return known?.takeIf { it.profile.backend == SpeechBackend.TSTT }
    return known ?: SpeechDownloads.all.filter { it.profile.backend == backend }.singleOrNull()
}

/** Owns immutable app-private installs; all filesystem work belongs on an IO dispatcher. */
internal class LocalSpeechModels(private val root: File) {
    private fun directories(): List<File> = root.listFiles().orEmpty()
        .filter { it.isDirectory && validId(it.name) }
        .sortedBy { it.name }

    private fun read(directory: File): LocalSpeechModel {
        val manifest = File(directory, SpeechModelPackage.MANIFEST)
        require(manifest.length() in 1..65536) { "Missing or oversized ${manifest.path}" }
        val data = JSONObject(manifest.readText())
        val profile = SpeechProfile.fromId(data.getString("profile"))
        if (profile != SpeechProfile.COHERE_TRANSCRIBE_2) return LocalSpeechModel(directory.name, profile, directory)

        // Both install paths verify the manifest and file digests before publishing the
        // app-private package. Reuse the recorded decoder identity, including for renamed ZIP assets.
        val modelPath = data.getJSONObject("roles").getString("model")
        val files = data.getJSONArray("files")
        val decoder = requireNotNull((0 until files.length()).asSequence().map(files::getJSONObject)
            .firstOrNull { it.getString("path") == modelPath }) { "Speech model role references undeclared asset: $modelPath" }
        val artifact = SpeechDownloads.findDecoder(profile, decoder.getLong("bytes"), decoder.getString("sha256"))
        return LocalSpeechModel(directory.name, profile, directory, artifact?.label ?: "Cohere Transcribe 2 · 2B")
    }

    fun list(): List<LocalSpeechModel> = directories().map(::read)

    /** Browsers retain healthy installs while surfacing each damaged package's real error. */
    fun inspect(): LocalSpeechModelSnapshot {
        val models = mutableListOf<LocalSpeechModel>()
        val issues = mutableListOf<String>()
        directories().forEach { directory ->
            try { models += read(directory) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { issues += "${directory.name}: ${e.message ?: e.toString()}" }
        }
        return LocalSpeechModelSnapshot(models, issues)
    }

    fun select(engine: CaptionEngineChoice, id: String): LocalSpeechModel {
        if (id.isNotBlank()) {
            check(validId(id)) { "Invalid speech model identity: $id" }
            val directory = File(root, id)
            check(directory.isDirectory) { "Selected ${engine.label} package is missing: $id. Select an imported model again." }
            return read(directory).also { model ->
                check(model.profile.backend == engine.speechBackend) { "Selected speech package belongs to a different engine: $id" }
                SpeechAbiPolicy.requireSupported(model.profile)
            }
        }
        val candidates = list().filter { it.profile.backend == engine.speechBackend }
        return (candidates.firstOrNull()
            ?: error("No ${engine.label} model installed. Open Models to download or import it.")).also { SpeechAbiPolicy.requireSupported(it.profile) }
    }

    /** Require a root manifest or an exact, catalog-pinned TinyASR pair. No staging tree is selectable. */
    fun importZip(input: InputStream, checkActive: () -> Unit = {}): LocalSpeechModel =
        importZip(input, null, checkActive)

    fun importZip(input: InputStream, expected: com.sal7one.transiber.models.SpeechComponentGroup?,
                  checkActive: () -> Unit = {}): LocalSpeechModel {
        val stagingRoot = File(root, ".staging").apply { mkdirs() }
        val workRoot = File(stagingRoot, UUID.randomUUID().toString()).apply { check(mkdir()) }
        try {
            val staged = ModelIntegrity.stageDirectory(workRoot, "package") { sink ->
                ZipInputStream(input).use { zip ->
                    var entries = 0
                    val pair = mutableSetOf<String>()
                    while (true) {
                        checkActive()
                        val entry = zip.nextEntry ?: break
                        require(++entries <= 2000) { "Speech archive exceeds 2000 entries" }
                        if (entries <= 2) pair += entry.name
                        if (entry.isDirectory) sink.addDirectory(entry.name.trimEnd('/'))
                        else sink.addFile(entry.name, object : java.io.FilterInputStream(zip) {
                            override fun read(b: ByteArray, off: Int, len: Int): Int {
                                checkActive(); return super.read(b, off, len)
                            }
                        })
                        zip.closeEntry()
                    }
                    if (entries == 2) SpeechComponentPackage.tinyAsrManifest(pair)?.use {
                        sink.addFile(SpeechModelPackage.MANIFEST, it)
                    }
                }
            }
            checkActive()
            val verified = SpeechModelPackage.verify(staged.file)
            SpeechAbiPolicy.requireSupported(verified.profile)
            checkActive()
            val id = "speech-${UUID.randomUUID()}"
            val destination = File(root, id)
            if (expected != null) {
                val candidate = LocalSpeechModel(id, verified.profile, staged.file)
                val catalog = com.sal7one.transiber.models.SpeechCatalogInstallations(root)
                check(catalog.matchesComponents(candidate, expected)) { "Choose the ZIP with both speech models for this preset." }
                checkActive()
            }
            val installed = read(staged.file).copy(id = id, root = destination)
            Files.move(staged.file.toPath(), destination.toPath())
            return installed
        } finally { workRoot.deleteRecursively() }
    }

    fun installPublisher(input: InputStream, source: com.sal7one.transiber.models.SpeechDownload, downloadId: Long,
        checkActive: () -> Unit = {}): LocalSpeechModel {
        SpeechAbiPolicy.requireSupported(source.profile)
        val id = "speech-${UUID.nameUUIDFromBytes("download-$downloadId".toByteArray())}"
        val destination = File(root, id)
        val installed = LocalSpeechModel(id, source.profile, destination, source.label ?: source.profile.label)
        val receipts = com.sal7one.transiber.models.PublisherSpeechReceipts(root)
        if (destination.isDirectory) {
            val verified = runCatching { SpeechModelPackage.verify(destination) }.getOrNull()
            if (verified != null) {
                require(verified.profile == source.profile) { "Installed download profile differs" }
                if (receipts.matches(id, source, verified.manifestSha256)) return installed
            }
        }
        // Reuse the job's staging path so a killed process cannot leave a second
        // partially extracted model behind when that download is retried.
        val work = File(root, ".staging/publisher-$downloadId")
        check(!work.exists() || work.deleteRecursively()) { "Cannot clear interrupted model installation" }
        check(work.mkdirs()) { "Cannot create model installation staging directory" }
        try {
            val staged = com.sal7one.transiber.models.PublisherSpeechPackage.stage(input, source, work, checkActive)
            checkActive()
            val damaged = File(root, ".damaged-${UUID.randomUUID()}")
            if (destination.exists()) Files.move(destination.toPath(), damaged.toPath())
            try { Files.move(staged.toPath(), destination.toPath()) }
            catch (e: Exception) {
                if (damaged.exists()) Files.move(damaged.toPath(), destination.toPath())
                throw e
            }
            damaged.deleteRecursively()
            receipts.record(id, source, ModelIntegrity.inspect(File(destination, SpeechModelPackage.MANIFEST)).digest.hex)
            return installed
        } finally { work.deleteRecursively() }
    }

    /** Stable package identity plus atomic replacement; a decoder alone is never selectable. */
    fun installComponents(source: com.sal7one.transiber.models.SpeechComponentGroup,
        open: (com.sal7one.transiber.models.SpeechComponent) -> InputStream,
        checkActive: () -> Unit = {}): LocalSpeechModel {
        SpeechAbiPolicy.requireSupported(source.profile)
        val id = "speech-${UUID.nameUUIDFromBytes("components-${source.id}".toByteArray())}"
        val destination = File(root, id)
        val scanner = com.sal7one.transiber.models.SpeechCatalogInstallations(root)
        if (destination.isDirectory && runCatching { scanner.matchesComponents(read(destination), source, true) }.getOrDefault(false))
            return read(destination).also { checkActive() }
        val work = File(root, ".staging/components-${source.id}")
        check(!work.exists() || work.deleteRecursively()) { "Cannot clear interrupted speech component installation" }
        check(work.mkdirs()) { "Cannot create speech component staging directory" }
        try {
            val staged = com.sal7one.transiber.models.SpeechComponentPackage.stage(source, work, open, checkActive)
            checkActive()
            val damaged = File(root, ".damaged-${UUID.randomUUID()}")
            if (destination.exists()) Files.move(destination.toPath(), damaged.toPath())
            try { Files.move(staged.toPath(), destination.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE) }
            catch (e: Exception) {
                if (damaged.exists()) Files.move(damaged.toPath(), destination.toPath())
                throw e
            }
            damaged.deleteRecursively()
            return LocalSpeechModel(id, source.profile, destination)
        } finally { work.deleteRecursively() }
    }

    private fun validId(id: String) = id.matches(Regex("speech-[0-9a-f-]{36}"))
}
