package com.sal7one.hearth.desktop.runtime

import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PcmFrame
import com.sal7one.hearth.core.SpeechSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** One resident recognizer and, optionally, one speaker map per source. */
internal object DesktopCohere {
    const val ENGINE_ID = "cohere-v2-local"
    const val LIBRARY = "hearth_transcribe_cpp"
    const val NANO = "cohere-transcribe-2.0-nano"
    const val FULL = "cohere-transcribe-2.0"
    const val SPEAKERS = "cohere-nano-nemotron-3-speakers"
    val languages = "en fr de it es pt el nl pl zh ja ko vi ar".split(' ').toSet()

    private data class Weight(val name: String, val bytes: Long, val digest: String) {
        fun verify(path: Path): Path {
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == bytes) {
                "Select the complete $name model"
            }
            check(sha256(path) == digest) { "Local model checksum mismatch for $name" }
            return path
        }
    }

    private val nano = Weight("cohere-transcribe-2.0-nano-Q4_K_M.gguf", 334728224L,
        "96685bb54510d43e6cd7c729d02931a232466721cc4de3cec5d5d4f3438bcf81")
    private val full = Weight("cohere-transcribe-2.0-Q4_K_M.gguf", 1404711296L,
        "27ce7f9d9a69bf00353e8d69a17a4a79f070fad993a3e836ab76514589da8890")
    private val diarizer = Weight("Nemotron-3-Diarization-Q8_0.gguf", 108664384L,
        "8bb6dbb3de10c94f2b413e83e0219f6a7c4a86e3a9be3074e2b46e17b9770028")

    private suspend fun verify(selection: EngineSelection) = withContext(Dispatchers.IO) {
        val path = Path.of(selection.modelPath).toAbsolutePath()
        require(!Files.isSymbolicLink(path)) { "Invalid Cohere model path" }
        when (selection.modelId) {
            NANO -> nano.verify(path) to null
            FULL -> full.verify(path) to null
            SPEAKERS -> {
                val asr = nano.verify(path.resolve(nano.name))
                currentCoroutineContext().ensureActive()
                asr to diarizer.verify(path.resolve(diarizer.name))
            }
            else -> error("Select a Cohere Transcribe 2 model")
        }
    }

    internal fun decode(event: ByteArray, paired: Boolean, id: Int, start: Long, accepted: Long, language: String): SpeechSegment? {
        val record = event.toString(Charsets.UTF_8)
        val end = record.substringBefore('\n').toLongOrNull()
        check(end != null && end in start..accepted && '\n' in record) { "Invalid Cohere stream clock" }
        val text = record.substringAfter('\n').trim()
        if (text.isEmpty()) return null
        val speaker = if (paired) {
            check(text.length > 5 && text.startsWith("[S") && text[2] in '1'..'8' && text.startsWith("] ", 3)) {
                "Missing Nemotron speaker label"
            }
            text[2].digitToInt()
        } else null
        return SpeechSegment("speech-$id", if (paired) text.drop(5).trimStart() else text, true,
            start / 16, end / 16, language, speaker)
    }

    suspend fun recognize(
        selection: EngineSelection, language: String, threads: Int, live: Boolean,
        frames: Flow<PcmFrame>, emit: suspend (SpeechSegment) -> Unit,
    ) {
        require(language in languages) { "Select a supported spoken language for Cohere Transcribe 2" }
        require(threads in 1..8) { "Cohere Transcribe 2 supports 1–8 threads" }
        val maximum = desktopSpeechWindowMs(selection, live)
        require(maximum <= 15000 && maximum % 20 == 0) { "Use a 1–15 second window in 20 ms steps" }
        val (model, speakers) = verify(selection)
        var engine: DesktopBackendSpeechEngine? = null
        try {
            // Publish inside the IO block so cancellation during open still closes the handle.
            withContext(Dispatchers.IO) {
                engine = DesktopBackendSpeechEngine.open(
                    LIBRARY, "cohere_v2", model, language, threads,
                    entrySymbol = if (live) "hearth_cohere_v2_backend_v1" else "hearth_cohere_v2_file_backend_v1",
                    encoder = speakers, maximumMs = maximum, thresholdDb = if (live) -45f else -70f,
                )
            }
            val active = checkNotNull(engine)
            var accepted = 0L
            var start = 0L
            var sequence = 0
            suspend fun feed(samples: FloatArray, finish: Boolean) {
                val owner = currentCoroutineContext()
                val events = joinedBlocking(active::cancel) {
                    owner.ensureActive()
                    active.feed(samples, finish)
                }
                accepted += samples.size
                for (event in events) {
                    val segment = decode(event, speakers != null, sequence, start, accepted, language) ?: continue
                    emit(segment)
                    sequence++
                    start = segment.endMs * 16
                }
            }
            frames.collect { frame ->
                val pcm = ByteBuffer.wrap(frame.bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (pcm.hasRemaining()) {
                    feed(FloatArray(minOf(pcm.remaining(), 16000)) { pcm.get() / 32768f }, false)
                }
            }
            feed(FloatArray(0), true)
            check(sequence > 0) { "No speech was recognized in the supplied audio" }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { engine?.close() }
        }
    }
}
