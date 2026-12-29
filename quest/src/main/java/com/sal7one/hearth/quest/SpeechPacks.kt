package com.sal7one.hearth.quest

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.common_jni.speech.SpeechOptions
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.hearth.core.models.AndroidGgufSpeechCatalog
import com.sal7one.hearth.core.models.GgufSpeechModel
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class HeadsetSpeech(val title: String, val profile: SpeechProfile?, val hint: String) {
    Vosk("Vosk Small", null, "Bundled · English drafts as you speak"),
    Small("Parakeet 110M", SpeechProfile.PARAKEET_110M, "Start here for a small English model."),
    Unified("Unified 0.6B", SpeechProfile.PARAKEET_UNIFIED_EN, "Larger English Parakeet model."),
    Nano("Cohere Nano", SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8, "English captions after each phrase. Runs locally."),
    Nemotron("Nemotron 3.5", SpeechProfile.NEMOTRON_3_5_ASR_0_6B, "Live English drafts on the headset. No cloud or API key.");

    val pack: GgufSpeechModel get() = checkNotNull(AndroidGgufSpeechCatalog.find(checkNotNull(profile).id))

    // Nemotron owns its worker pool. SpeechRuntime rejects an explicit thread count for it.
    val options: SpeechOptions get() = SpeechOptions(
        sourceLanguage = "en",
        numThreads = if (checkNotNull(profile).capabilities.configurableThreads) 4 else null,
        maxUtteranceMs = 4_000,
        silenceMs = 480,
    )
}

/** The caller supplies bytes only. The model identity, size, digest and manifest come from Hearth. */
internal object SpeechPacks {
    // Serializes install/remove against an in-use session even across activity recreation.
    val lock = Mutex()

    private fun manifest(model: GgufSpeechModel) =
        """{"schemaVersion":1,"profile":"${model.id}","roles":{"model":"model.gguf"},"files":[{"path":"model.gguf","bytes":${model.bytes},"sha256":"${model.sha256}"}]}"""

    private fun folder(root: File, model: GgufSpeechModel) = File(root, "quest-asr-${model.sha256}")

    /** A cheap inventory only. SpeechRuntime.open hashes all model bytes before each native open. */
    fun installed(root: File, model: GgufSpeechModel): File? {
        val dir = folder(root, model)
        val meta = File(dir, SpeechModelPackage.MANIFEST)
        val file = File(dir, "model.gguf")
        return dir.takeIf {
            Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS) &&
                Files.isRegularFile(meta.toPath(), NOFOLLOW_LINKS) && meta.length() in 1..1024 &&
                try { meta.readText() == manifest(model) } catch (_: java.io.IOException) { false } &&
                Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() == model.bytes
        }
    }

    private fun clear(dir: File) {
        if (Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) {
            // Only the flat, app-private files created below. Never follow links.
            dir.listFiles()?.forEach { it.delete() }
        }
        Files.deleteIfExists(dir.toPath())
    }

    fun remove(root: File, model: GgufSpeechModel) = clear(folder(root, model))

    fun install(root: File, model: GgufSpeechModel, stream: InputStream, progress: (Long) -> Unit) {
        val scratch = File(root, ".quest-asr-${model.sha256}.partial")
        clear(scratch)
        require(root.usableSpace >= model.bytes) { "Free space on the headset and try again." }
        check(scratch.mkdir()) { "Could not create the speech folder." }
        try {
            val staged = ModelIntegrity.stageFile(stream, scratch, "model.gguf", model.sha256, model.bytes, progress)
            check(staged.sizeBytes == model.bytes) { "Incomplete model file." }
            File(scratch, SpeechModelPackage.MANIFEST).writeText(manifest(model))
            progress(model.bytes)
            remove(root, model)
            Files.move(scratch.toPath(), folder(root, model).toPath(), ATOMIC_MOVE)
        } finally {
            clear(scratch)
        }
    }
}

internal fun interface SpeechDownload {
    suspend fun fetch(model: GgufSpeechModel, receive: (InputStream) -> Unit)
}

/** Activity-owned progress. The socket and temporary file are cancelled on destruction. */
internal class SpeechLibrary(private val scope: CoroutineScope, private val root: File) {
    var installed by mutableStateOf(emptySet<HeadsetSpeech>())
        private set
    var working by mutableStateOf<HeadsetSpeech?>(null)
        private set
    var percent by mutableIntStateOf(0)
        private set
    var message by mutableStateOf("")
        private set
    private var task: Job? = null

    suspend fun refresh() {
        installed = withContext(Dispatchers.IO) {
            SpeechPacks.lock.withLock {
                HeadsetSpeech.entries.filterTo(mutableSetOf()) {
                    it.profile != null && SpeechPacks.installed(root, it.pack) != null
                }
            }
        }
    }

    fun cancel() { task?.cancel() }
    fun clearMessage() { message = "" }

    fun change(choice: HeadsetSpeech, source: SpeechDownload?) {
        if (working != null || choice.profile == null) return
        val model = choice.pack
        working = choice
        percent = 0
        message = ""
        task = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SpeechPacks.lock.withLock {
                        if (source == null) SpeechPacks.remove(root, model)
                        else source.fetch(model) { stream ->
                            SpeechPacks.install(root, model, stream) { bytes ->
                                ensureActive()
                                percent = (100 * bytes / model.bytes).toInt()
                            }
                        }
                    }
                }
                message = if (source == null) "Removed from headset." else "Verified. Choose ${choice.title} to use it."
            } catch (e: CancellationException) {
                message = "Cancelled."
                throw e
            } catch (e: Exception) {
                if (isActive) message = when (e) {
                    is com.sal7one.common_jni.model.ModelIntegrityException -> "Check the file size and SHA-256. Use the listed GGUF."
                    is IllegalArgumentException, is IllegalStateException -> e.message.orEmpty().take(120)
                    else -> "Cannot read the model. Check storage, file access or connection."
                }
            } finally {
                try { withContext(NonCancellable) { refresh() } }
                finally { working = null }
            }
        }
    }
}
