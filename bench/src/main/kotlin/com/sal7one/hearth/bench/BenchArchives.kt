package com.sal7one.hearth.bench

import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.common_jni.translation.Ct2Archive
import com.sal7one.transiber.models.PublisherSpeechPackage
import com.sal7one.transiber.models.SpeechDownloads
import com.sal7one.transiber.models.VoskArchiveSource
import com.sal7one.transiber.models.VoskPublisherPackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Only pinned archives and verified component files travel over USB. Reuse Hearth's bounded staging into private storage. */
internal class BenchArchives(private val root: File) {
    private fun directory(part: ModelFile) = File(root, part.sha256)

    private fun stagedDirectoryKey(model: BenchModel): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("${model.id}\n".toByteArray(Charsets.UTF_8))
        model.files.sortedBy { it.role }.forEach { part ->
            digest.update("${part.role}\t${part.bytes}\t${part.sha256}\n".toByteArray(Charsets.UTF_8))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun stagedDirectory(model: BenchModel) = File(root, stagedDirectoryKey(model))

    fun paths(model: BenchModel): Map<String, File> {
        if (model.stagedDirectory) return mapOf("model" to stagedDirectory(model))
        val dir = directory(checkNotNull(model.archive))
        if (model.kind == Kind.VOSK || model.ct2 != null) return mapOf("model" to dir)
        val source = checkNotNull(SpeechDownloads.find(model.id))
        return source.roles.mapValues { File(dir, it.value) }
    }

    suspend fun prepare(model: BenchModel, archive: File) = withContext(Dispatchers.IO) {
        val part = checkNotNull(model.archive)
        val dir = directory(part)
        val context = coroutineContext
        val active = { context.ensureActive() }
        check(root.isDirectory || root.mkdirs()) { "Could not create private model storage" }
        if (dir.exists()) {
            when {
                model.kind == Kind.VOSK -> ModelIntegrity.inspect(dir, BenchVosk.TREE_SHA256)
                model.ct2 != null -> model.ct2.verify(dir)
                else -> {
                    val verified = SpeechModelPackage.verify(dir)
                    check(verified.profile == model.profile) { "Unexpected engine for ${model.label}" }
                }
            }
            return@withContext
        }
        val staged = archive.inputStream().use { input ->
            when {
                model.kind == Kind.VOSK -> {
                    val spec = object : VoskArchiveSource {
                        override val archiveBytes = part.bytes
                        override val archiveSha256 = part.sha256
                        override val archiveRoot = part.name.removeSuffix(".zip")
                        override val expandedBytes = 70_898_967L
                    }
                    ModelIntegrity.stageDirectory(root, "vosk", BenchVosk.TREE_SHA256) { sink ->
                        VoskPublisherPackage.populate(input, spec, root, sink, active)
                    }.file
                }
                model.ct2 != null -> {
                    val (spec, extracted) = Ct2Archive.stage(root, input, models = listOf(model.ct2), checkActive = active)
                    check(spec.id == model.ct2.id) { "Unexpected CT2 archive for ${model.label}" }
                    extracted
                }
                else -> {
                    val source = checkNotNull(SpeechDownloads.find(model.id))
                    check(source.sha256 == part.sha256)
                    PublisherSpeechPackage.stage(input, source, root, active)
                }
            }
        }
        try {
            active()
            check(staged.renameTo(dir)) { "Could not publish ${model.label} in private storage" }
        } finally {
            // Only an unpublished staging tree from this operation can still be here.
            if (staged.exists()) staged.deleteRecursively()
        }
    }

    /** Stage multi-file directory models (CT2 without archive, Marian ONNX) under canonical filenames in private storage. */
    suspend fun prepareFiles(model: BenchModel, sources: Map<ModelFile, File>) = withContext(Dispatchers.IO) {
        require(model.stagedDirectory) { "${model.id} does not use directory staging" }
        val dir = stagedDirectory(model)
        val context = coroutineContext
        val active = { context.ensureActive() }
        check(root.isDirectory || root.mkdirs()) { "Could not create private model storage" }
        if (dir.exists()) {
            verifyStaged(model, dir)
            return@withContext
        }
        val staged = ModelIntegrity.stageDirectory(root, if (model.ct2 != null) "ct2" else "marian", model.treeSha256) { sink ->
            for (part in model.files) {
                active()
                val source = checkNotNull(sources[part]) { "Missing ${part.name}" }
                source.inputStream().use { input -> sink.addFile(part.role, input) }
            }
        }.file
        try {
            active()
            verifyStaged(model, staged)
            check(staged.renameTo(dir)) { "Could not publish ${model.label} in private storage" }
        } finally {
            if (staged.exists()) staged.deleteRecursively()
        }
    }

    private fun verifyStaged(model: BenchModel, dir: File) {
        when {
            model.ct2 != null -> model.ct2.verify(dir)
            model.marian -> ModelIntegrity.inspect(dir, checkNotNull(model.treeSha256) { "Missing tree hash for ${model.id}" })
            else -> error("Unsupported staged model ${model.id}")
        }
    }
}
