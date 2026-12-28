package com.sal7one.hearth.desktop.runtime

import com.sal7one.common_jni.desktop.DesktopBackendSpeechNative
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.hearth.core.models.GgufSpeechModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Parakeet on Windows and Mac. The Windows DLL also provides the Q8 Cohere entry. */
internal object DesktopParakeet {
    const val ENGINE_ID = "parakeet-local"
    const val LIBRARY = "hearth_parakeet"
    const val VULKAN_LIBRARY = "hearth_parakeet_vulkan"
    val languages = setOf("en")
    val windows get() = DesktopNativeLibraries.platform == "windows-x64"

    fun handles(selection: EngineSelection) = selection.engineId == ENGINE_ID ||
        (windows && selection.engineId == DesktopCohere.ENGINE_ID && selection.modelId == DesktopCohere.NANO_Q8)

    /** Loading the Windows Vulkan DLL and probing the driver must never disable CPU inference. */
    fun probeVulkan(): Boolean {
        if (!windows) return false
        val path = DesktopNativeLibraries.libraryPath(VULKAN_LIBRARY)
        return DesktopBackendSpeechNative.parakeetVulkanReady(path.toString().toByteArray())
    }

    fun language(selection: EngineSelection, source: String): String {
        if (selection.engineId == ENGINE_ID) {
            require(source == "auto" || source == "en") { "Choose English for Parakeet" }
            return "en"
        }
        require(source in DesktopCohere.languages) { "Select a supported spoken language for Cohere Transcribe 2" }
        return source
    }

    fun acceleration(selection: EngineSelection): String {
        val value = selection.options["acceleration"] ?: "cpu"
        require(value == "cpu" || value == "vulkan") { "Choose CPU or Vulkan for ${selection.engineId}" }
        return value
    }

    /** Trust only the shared catalog, including for an imported or manually edited route. */
    suspend fun verifiedModel(selection: EngineSelection): Path = withContext(Dispatchers.IO) {
        val pin = requireNotNull(GgufSpeechCatalog.find(selection.modelId)) { "Select a supported GGUF speech model" }
        val expected = if (selection.engineId == ENGINE_ID) setOf("parakeet-tdt-ctc-110m", "parakeet-unified-en-0.6b")
            else setOf(DesktopCohere.NANO_Q8)
        require(pin.id in expected) { "Model does not match the selected speech engine" }
        require(selection.options["sha256"]?.equals(pin.sha256, ignoreCase = true) != false) {
            "Saved model checksum differs from the verified ${pin.label} catalog"
        }
        verifyFile(Path.of(selection.modelPath).toAbsolutePath(), pin)
    }

    private suspend fun verifyFile(path: Path, pin: GgufSpeechModel): Path {
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == pin.bytes) {
            "Select the complete ${pin.filename} model"
        }
        currentCoroutineContext().ensureActive()
        check(sha256(path) == pin.sha256) { "Local model checksum mismatch for ${pin.filename}" }
        currentCoroutineContext().ensureActive()
        return path
    }

    suspend fun session(selection: EngineSelection, source: String, threads: Int): Session {
        require(handles(selection)) { "Unsupported Parakeet route" }
        require(threads in 1..32) { "Threads must be 1–32" }
        val requested = acceleration(selection)
        val language = language(selection, source)
        val path = verifiedModel(selection)
        val cohere = selection.engineId == DesktopCohere.ENGINE_ID
        return Session(requested) { device ->
            val vulkan = device == "vulkan"
            if (vulkan) check(probeVulkan()) { "No compatible Vulkan device" }
            // DesktopSpeechWindows has already split the input. Never endpoint it a second time.
            DesktopBackendSpeechEngine.open(
                if (vulkan) VULKAN_LIBRARY else LIBRARY,
                if (cohere) "cohere_v2" else "parakeet", path, language, minOf(8, threads),
                entrySymbol = if (cohere) "hearth_cohere_v2_file_backend_v1" else "hearth_parakeet_file_backend_v1",
                acceleration = device,
            )
        }
    }

    /** One owner performs inference and closes the handle. Only cancel can race with it. */
    internal class Session(private val requested: String, private val open: (String) -> DesktopWindowedDecoder) : AutoCloseable {
        @Volatile private var decoder: DesktopWindowedDecoder? = null
        var fallbackReason: String? = null
            private set
        val executionInfo get() = checkNotNull(decoder).executionInfo

        suspend fun prepare() = perform { Unit }
        suspend fun transcribe(pcm: FloatArray) = perform { it.transcribe(pcm) }

        private suspend fun <T> perform(operation: (DesktopWindowedDecoder) -> T): T {
            val owner = currentCoroutineContext()
            return joinedBlocking({ decoder?.cancel() }) {
                fun attempt(device: String): T {
                    owner.ensureActive()
                    val active = decoder ?: open(device).also { decoder = it }
                    owner.ensureActive()
                    return operation(active)
                }
                if (requested != "vulkan" || fallbackReason != null) return@joinedBlocking attempt("cpu")
                try {
                    attempt("vulkan")
                } catch (failure: Throwable) {
                    if (failure is CancellationException || failure !is Exception && failure !is LinkageError) throw failure
                    owner.ensureActive()
                    close()
                    fallbackReason = failure.message ?: failure.javaClass.simpleName
                    System.err.println("Hearth speech switched from Vulkan to CPU: $fallbackReason")
                    // Keep the original window until a final is returned. Replay at most once.
                    try {
                        attempt("cpu")
                    } catch (cpu: Exception) {
                        cpu.addSuppressed(failure)
                        throw cpu
                    }
                }
            }
        }

        override fun close() {
            val retired = decoder
            decoder = null
            retired?.close()
        }
    }
}
