package com.sal7one.hearth.desktop.runtime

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

/** Keep one native session across frames. Drafts revise the same segment until a commit advances its ID. */
internal suspend fun streamDesktopSpeech(
    frames: Flow<PcmFrame>,
    emit: suspend (SpeechSegment) -> Unit,
    open: () -> DesktopBackendSpeechEngine,
    decode: (event: ByteArray, sequence: Int, start: Long, accepted: Long) -> SpeechSegment?,
) {
    var engine: DesktopBackendSpeechEngine? = null
    try {
        // Publish inside the IO block so cancellation during open still closes the handle.
        withContext(Dispatchers.IO) { engine = open() }
        val active = checkNotNull(engine)
        var accepted = 0L
        var start = 0L
        var sequence = 0
        var recognized = false
        suspend fun feed(samples: FloatArray, finish: Boolean) {
            val owner = currentCoroutineContext()
            val events = joinedBlocking(active::cancel) {
                owner.ensureActive()
                active.feed(samples, finish)
            }
            accepted += samples.size
            for (event in events) {
                val segment = decode(event, sequence, start, accepted) ?: continue
                emit(segment)
                if (segment.final) {
                    if (segment.text.isNotBlank()) recognized = true
                    sequence++
                    start = segment.endMs * 16
                }
            }
        }
        frames.collect { frame ->
            val pcm = ByteBuffer.wrap(frame.bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            while (pcm.hasRemaining()) {
                feed(FloatArray(minOf(pcm.remaining(), 16000)) { pcm.get() / 32768f }, false)
            }
        }
        feed(FloatArray(0), true)
        check(recognized) { "No speech was recognized in the supplied audio" }
    } finally {
        withContext(NonCancellable + Dispatchers.IO) { engine?.close() }
    }
}
