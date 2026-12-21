package com.sal7one.hearth.quest

import android.content.Context
import android.content.res.AssetManager
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.model.ModelIntegrityException
import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CancellableTextTranslator
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.Ct2ModelSpec
import com.sal7one.common_jni.translation.Ct2TranslationSession
import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineKind
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.core.TranslationContentLimitException
import com.sal7one.hearth.core.live.LiveTranslationFailure
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One warm native translator per Live session. No network or model download at runtime. */
internal class LiveModel private constructor(engine: CancellableTextTranslator) : AutoCloseable, LabelTranslator {
    override val descriptor = EngineDescriptor(ID, "SMaLL-100", PipelineStage.TRANSLATION, EngineKind.LOCAL)
    private val current = AtomicReference<CancellableTextTranslator?>(engine)

    override suspend fun translate(english: String, language: String): String {
        val engine = current.get() ?: throw CancellationException("Live stopped")
        return try {
            // Ct2TranslationSession performs both KMP chunking and native inference on Dispatchers.IO.
            val result = engine.translate(english, TranslationDirection("en", language))
            if (current.get() == null) throw CancellationException("Live stopped")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (current.get() == null) throw CancellationException("Live stopped")
            throw when (e) {
                is TranslationContentLimitException -> LiveTranslationFailure("Try a shorter sentence.")
                is IllegalArgumentException -> LiveTranslationFailure("Unsupported offline language or phrase.")
                else -> LiveTranslationFailure("Offline translation failed. Stop Live and try again.")
            }
        }
    }

    override fun close() {
        val engine = current.getAndSet(null) ?: return
        // Native destroy signals cancellation and waits for outstanding JNI leases. Never wait on UI.
        lifecycle.asExecutor().execute { engine.close() }
    }

    companion object {
        private const val ID = "ct2-small100-int8"
        private val spec = checkNotNull(Ct2Catalog.find(ID))
        private val lifecycle = Dispatchers.IO.limitedParallelism(1)

        /** Only read the APK's entry names here. Reading, hashing and loading the bytes happen on IO. */
        fun bundled(context: Context): Boolean = try {
            val entries = context.assets.list(ID).orEmpty()
            spec.files.all { it.name in entries }
        } catch (_: IOException) {
            false
        }

        suspend fun open(context: Context): LiveModel = acquire { checkActive ->
            if (!bundled(context)) throw LiveTranslationFailure("This APK lacks the offline translation model.")
            val directory = install(context.noBackupFilesDir, spec, checkActive) { name ->
                context.assets.open("$ID/$name", AssetManager.ACCESS_STREAMING)
            }
            checkActive()
            // Open verifies every pinned size and digest on every session, including cached installs.
            Ct2TranslationSession.open(directory, spec)
        }

        internal suspend fun acquire(load: (checkActive: () -> Unit) -> CancellableTextTranslator): LiveModel {
            // withContext can discard its result if the wearer stops Live before the main thread resumes.
            var pending: LiveModel? = null
            try {
                return withContext(lifecycle) {
                    val context = currentCoroutineContext()
                    LiveModel(load { context.ensureActive() }).also { pending = it }
                }
            } catch (e: CancellationException) {
                pending?.close()
                throw e
            } catch (e: LinkageError) {
                throw LiveTranslationFailure("The offline translation runtime is missing. Reinstall Hearth Quest.")
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                throw when (e) {
                    is LiveTranslationFailure -> e
                    is ModelIntegrityException -> LiveTranslationFailure("Could not verify the offline model. Check storage or reinstall Hearth Quest.")
                    is IOException -> LiveTranslationFailure("Cannot unpack the offline model. Check free storage.")
                    else -> LiveTranslationFailure("Cannot open the offline model. Restart Hearth Quest or reinstall the APK.")
                }
            }
        }

        /** Serialized by lifecycle. Publish all four files together, after all size and hash checks. */
        internal fun install(
            root: File,
            model: Ct2ModelSpec,
            checkActive: () -> Unit,
            asset: (String) -> InputStream,
        ): File {
            val pins = model.files.joinToString { it.sha256 }
            val hash = MessageDigest.getInstance("SHA-256").digest(pins.toByteArray()).joinToString("") { "%02x".format(it) }
            val directory = File(root, "$ID-$hash")
            if (Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS)) return directory
            val staging = File(root, ".$ID.partial")
            // If the OS killed the process mid-copy, discard only this flat, private staging folder.
            fun clean() {
                if (Files.isDirectory(staging.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    staging.listFiles()?.forEach { it.delete() }
                }
                staging.delete()
            }
            clean()
            if (root.usableSpace < model.bytes) throw LiveTranslationFailure("Free 350 MB for offline translation.")
            if (!staging.mkdir()) throw IOException("Cannot create model staging directory")
            try {
                for (file in model.files) {
                    checkActive()
                    asset(file.name).use { source ->
                        val staged = ModelIntegrity.stageFile(source, staging, file.name, file.sha256, file.bytes) {
                            checkActive()
                        }
                        if (staged.sizeBytes != file.bytes) throw ModelIntegrityException("Incorrect component size")
                    }
                }
                checkActive()
                Files.move(staging.toPath(), directory.toPath(), StandardCopyOption.ATOMIC_MOVE)
                return directory
            } finally {
                clean()
            }
        }
    }
}
