package com.sal7one.hearth.desktop.runtime

import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PcmFrame
import com.sal7one.hearth.core.SpeechSegment
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.hearth.core.models.TinyAsrFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** The ASR and Silero files stay compressed in the installed pack. The native backend inflates them. */
internal object DesktopTinyAsr {
    const val ENGINE_ID = "tinyasr-local"
    const val LIBRARY = "hearth_tinyasr"
    val languages = TinyAsrCatalog.packs.flatMap { it.languages }.toSet()

    private fun TinyAsrFile.verify(root: Path): Path {
        val path = root.resolve(filename)
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == bytes) {
            "Select a complete TinyASR pack. Missing or incomplete component: $filename"
        }
        check(sha256(path) == sha256) { "TinyASR checksum mismatch for $filename" }
        return path
    }

    internal fun decode(event: ByteArray, id: Int, start: Long, accepted: Long, language: String, live: Boolean): SpeechSegment? {
        val record = event.decodeToString(throwOnInvalidSequence = true)
        val draft = record.startsWith('P')
        val end = record.substringBefore('\n').removePrefix("P").toLongOrNull()
        check(end != null && end in start..accepted && '\n' in record) { "Invalid TinyASR stream clock" }
        if (draft && !live) return null
        val text = record.substringAfter('\n').trim()
        if (!live && text.isEmpty()) return null
        return SpeechSegment("speech-$id", text, !draft, start / 16, end / 16, language)
    }

    suspend fun recognize(
        selection: EngineSelection, language: String, threads: Int, live: Boolean,
        frames: Flow<PcmFrame>, emit: suspend (SpeechSegment) -> Unit,
    ) {
        val pack = requireNotNull(TinyAsrCatalog.find(selection.modelId)) { "Select a TinyASR language pack" }
        require(language in pack.languages) { "Choose one spoken language supported by ${pack.label}" }
        val (model, vad) = withContext(Dispatchers.IO) {
            val root = Path.of(selection.modelPath).toAbsolutePath()
            require(selection.modelPath.isNotBlank() && Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                "Select the installed TinyASR model directory"
            }
            val asr = pack.model.verify(root)
            currentCoroutineContext().ensureActive()
            asr to TinyAsrCatalog.vad.verify(root)
        }
        streamDesktopSpeech(frames, emit, open = {
            DesktopBackendSpeechEngine.open(LIBRARY, "tinyasr", model, language, threads, convFrontend = vad)
        }) { event, sequence, start, accepted ->
            decode(event, sequence, start, accepted, language, live)
        }
    }
}
