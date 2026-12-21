package com.sal7one.hearth.quest

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.annotation.MainThread
import com.sal7one.common_jni.audio.MicRecorder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val HZ = 16_000
internal val cloudCapture = Mutex()

/** Connected edition only. The explicit Live selection authorizes short microphone clips. */
internal class CloudMic(
    context: Context,
    private val transcribe: suspend (wav: ByteArray) -> String,
) : LiveInput {
    private val app = context.applicationContext
    private val worker = CoroutineScope(Dispatchers.IO)
    private var session: Job? = null

    @MainThread
    override fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onDiscard: () -> Unit,
        onStatus: (String) -> Unit,
        onFatal: (String) -> Unit,
        onReady: () -> Unit,
    ) {
        stop()
        session = worker.launch {
            try {
                cloudCapture.withLock {
                    capture(onFinal, onDiscard, onStatus, onReady)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                withContext(Dispatchers.Main.immediate) {
                    onFatal(when (error) {
                        is ServiceFailure -> error.message ?: "Speech service failed."
                        is SecurityException -> "Microphone blocked. Check headset permissions."
                        else -> "Could not capture audio. Check your microphone and restart Live."
                    })
                }
            }
        }
    }

    @MainThread
    override fun stop() {
        // Cancel the active request and discard buffered speech. Never upload a tail on Stop.
        session?.cancel()
        session = null
    }

    private suspend fun capture(
        onFinal: (String) -> Unit,
        onDiscard: () -> Unit,
        onStatus: (String) -> Unit,
        onReady: () -> Unit,
    ): Unit = coroutineScope {
        val phrases = CloudPhrases()
        val uploads = CloudUploads({ audio ->
            withContext(Dispatchers.Main.immediate) { onStatus("Sending speech clip…") }
            transcribe(audio)
        }, SystemClock::elapsedRealtime)
        val mic = MicRecorder(sampleRate = HZ, chunkDurationMs = 80, useDirectBuffers = true)
        try {
            ensureActive()
            if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException()
            }
            mic.start()
            launch {
                val code = mic.readErrorCode.filterNotNull().first()
                throw ServiceFailure("AudioRecord.read failed ($code).")
            }
            launch {
                uploads.run { text ->
                    withContext(Dispatchers.Main.immediate) {
                        onStatus("Listening for speech…")
                        ensureActive()
                        if (text.isBlank()) onDiscard() else onFinal(text)
                    }
                }
            }
            withContext(Dispatchers.Main.immediate) {
                onReady()
                ensureActive()
                onStatus("Listening for speech…")
            }
            mic.directAudioFlow.collect { chunk ->
                try {
                    ensureActive()
                    if (mic.droppedSamples != 0L) throw ServiceFailure("Audio fell behind. Restart Live.")
                    phrases.push(chunk.buffer, chunk.byteOffset, chunk.byteCount, uploads::submit)
                } finally {
                    chunk.release()
                }
            }
            ensureActive()
            throw ServiceFailure("Microphone stream ended unexpectedly.")
        } finally {
            mic.release()
            uploads.close()
            phrases.clear()
        }
    }
}

/** One request in flight, one waiting clip. A late or failed request ends the session without retries. */
internal class CloudUploads(
    private val transcribe: suspend (ByteArray) -> String,
    private val now: () -> Long,
) {
    private class Clip(val audio: ByteArray, val expires: Long)
    private val queue = Channel<Clip>(capacity = 1, onUndeliveredElement = { it.audio.fill(0) })

    fun submit(wav: ByteArray) {
        if (!queue.trySend(Clip(wav, now() + 8_000L)).isSuccess) {
            wav.fill(0)
            throw ServiceFailure("Speech service fell behind. Check your connection and restart Live.")
        }
    }

    suspend fun run(deliver: suspend (String) -> Unit) {
        var empty = 0
        for (clip in queue) {
            try {
                currentCoroutineContext().ensureActive()
                val text = withTimeoutOrNull(clip.expires - now()) { transcribe(clip.audio).trim() }
                currentCoroutineContext().ensureActive()
                if (text == null || now() >= clip.expires) throw ServiceFailure("Speech service timed out.")
                empty = if (text.isBlank()) empty + 1 else 0
                if (empty >= 2) throw ServiceFailure("No speech detected in two clips. Try a quieter room.")
                deliver(text)
            } catch (failure: ServiceFailure) {
                throw failure
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                // HTTP clients may include an endpoint or credentials in their raw exception.
                throw ServiceFailure("Speech request failed. Check the service and connection.")
            } finally {
                clip.audio.fill(0)
            }
        }
    }

    fun close() = queue.cancel()
}

/**
 * Local gate on 20 ms frames. Discard sustained tones, DC, hiss and isolated peaks.
 * Speech-like background noise can still trigger it, and every nearby voice can be heard.
 */
internal class CloudPhrases {
    private companion object {
        const val FRAME = HZ / 50
        const val PRE_ROLL = FRAME * 12
        const val MAX = HZ * 6
    }

    private val pcm = ShortArray(MAX)
    private var size = 0
    private var voiced = 0
    private var quiet = 0
    private var varied = 0
    private var cooldown = 0
    private var ambient = 1_600.0
    private var referencePower = 0.0
    private var referenceShape = 0.0

    fun clear() {
        pcm.fill(0, 0, size)
        size = 0
        quiet = 0
        voiced = 0
        varied = 0
    }

    fun push(buffer: ByteBuffer, offset: Int, bytes: Int, send: (ByteArray) -> Unit) {
        require(bytes % 2 == 0)
        for (p in offset until offset + bytes step 2) {
            pcm[size++] = buffer.getShort(p)
            if (size % FRAME == 0) analyze(send)
        }
    }

    private fun analyze(send: (ByteArray) -> Unit) {
        var sum = 0L
        var squares = 0L
        var differences = 0L
        val start = size - FRAME
        var previous = pcm[start].toInt()
        for (i in start until size) {
            val sample = pcm[i].toInt()
            sum += sample
            squares += sample * sample
            val delta = (sample - previous).toLong()
            differences += delta * delta
            previous = sample
        }

        // Subtract DC. Normalized successive differences reject low hum and broadband hiss.
        val energy = squares - sum * sum / FRAME
        val power = energy.toDouble() / FRAME
        val shape = differences.toDouble() / maxOf(1L, energy)
        val voice = power > maxOf(12_100.0, ambient * 5) && shape in 0.001..1.4
        if (voice) {
            quiet = 0
            voiced++
            if (voiced == 3) {
                referencePower = power
                referenceShape = shape
            } else if (voiced > 3 && (power / referencePower !in .55..1.8 || shape / referenceShape !in .6..1.6)) {
                varied++
            }
        } else {
            if (voiced < 3) {
                voiced = 0
                ambient += (power - ambient) * .08
            }
            quiet++
        }

        if (cooldown > 0) cooldown--
        if (voiced < 3) {
            // 180 ms of context before a confirmed 60 ms onset. Retain no earlier idle samples.
            if (size == PRE_ROLL) {
                pcm.copyInto(pcm, 0, FRAME, size)
                size -= FRAME
            }
            return
        }
        if (size < MAX && (quiet < 25 || cooldown > 0)) return

        // Suppress single bumps and steady noise even when the absolute level is high.
        if (voiced >= 8 && varied >= 2 && varied * 8 >= voiced) {
            val count = size - (quiet - 5).coerceAtLeast(0) * FRAME
            send(wav(count))
            cooldown = 50 // At most one new clip per second of captured audio.
        } else if (size == MAX) {
            ambient = referencePower
        }
        clear()
    }

    private fun wav(count: Int): ByteArray {
        val bytes = count * 2
        return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + bytes)
            put("WAVEfmt ".toByteArray()).putInt(16)
            putShort(1).putShort(1).putInt(HZ).putInt(HZ * 2).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(bytes)
            asShortBuffer().put(pcm, 0, count)
        }.array()
    }
}
