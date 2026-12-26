package com.sal7one.hearth.bench

import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.transiber.models.PublisherSpeechPackage
import com.sal7one.transiber.models.SpeechDownloads
import com.sal7one.transiber.models.VoskArchiveSource
import com.sal7one.transiber.models.VoskPublisherPackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/** Only the pinned archive travels over USB. Reuse Hearth's bounded extraction into private storage. */
internal class BenchArchives(private val root: File) {
    private fun directory(part: ModelFile) = File(root, part.sha256)

    fun paths(model: BenchModel): Map<String, File> {
        val dir = directory(checkNotNull(model.archive))
        if (model.kind == Kind.VOSK) return mapOf("model" to dir)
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
            if (model.kind == Kind.VOSK) ModelIntegrity.inspect(dir, BenchVosk.TREE_SHA256)
            else {
                val verified = SpeechModelPackage.verify(dir)
                check(verified.profile == model.profile) { "Unexpected engine for ${model.label}" }
            }
            return@withContext
        }
        val staged = archive.inputStream().use { input ->
            if (model.kind == Kind.VOSK) {
                val spec = object : VoskArchiveSource {
                    override val archiveBytes = part.bytes
                    override val archiveSha256 = part.sha256
                    override val archiveRoot = part.name.removeSuffix(".zip")
                    override val expandedBytes = 70_898_967L
                }
                ModelIntegrity.stageDirectory(root, "vosk", BenchVosk.TREE_SHA256) { sink ->
                    VoskPublisherPackage.populate(input, spec, root, sink, active)
                }.file
            } else {
                val source = checkNotNull(SpeechDownloads.find(model.id))
                check(source.sha256 == part.sha256)
                PublisherSpeechPackage.stage(input, source, root, active)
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
}
