package com.sal7one.hearth.quest

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.MainThread
import com.sal7one.common_jni.audio.MicRecorder
import com.sal7one.transiber.byok.ScribeEvent
import com.sal7one.transiber.byok.ScribeStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Continuous PCM, including silence, only while the user-selected Scribe session is active. */
internal class ScribeMic(context: Context, private val model: String, private val key: String) : LiveInput {
    private val app = context.applicationContext
    private val worker = CoroutineScope(Dispatchers.IO)
    private var session: Job? = null
    private var active: ScribeStream? = null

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
        val stream = ScribeStream(key, "en", model, networkAllowed = true)
        active = stream
        onStatus("Connecting to ElevenLabs…")
        session = worker.launch {
            try {
                cloudCapture.withLock {
                    capture(stream, onPartial, onFinal, onDiscard, onStatus, onReady)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                withContext(Dispatchers.Main.immediate) {
                    onFatal(when (error) {
                        is ServiceFailure -> error.message ?: "Scribe stopped."
                        is SecurityException -> "Microphone blocked. Check headset permissions."
                        else -> "Scribe stopped. Check the microphone and network."
                    })
                }
            } finally {
                stream.close()
            }
        }
    }

    @MainThread
    override fun stop() {
        session?.cancel()
        session = null
        active?.close()
        active = null
    }

    private suspend fun capture(
        stream: ScribeStream,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onDiscard: () -> Unit,
        onStatus: (String) -> Unit,
        onReady: () -> Unit,
    ): Unit = coroutineScope {
        val events = Channel<ScribeEvent>(16)
        fun offer(event: ScribeEvent) {
            if (!events.trySend(event).isSuccess) events.close(ServiceFailure("Scribe captions fell behind."))
        }
        stream.onConnected = { offer(ScribeEvent.Connected) }
        stream.onError = { events.close(ServiceFailure(it)) }
        stream.onInterim = { offer(ScribeEvent.Partial(it)) }
        stream.onFinal = { offer(ScribeEvent.Final(it)) }
        val mic = MicRecorder(sampleRate = 16_000, chunkDurationMs = 80, useDirectBuffers = true)
        try {
            ensureActive()
            if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException()
            }
            stream.connect()
            if (withTimeoutOrNull(15_000) { events.receive() } != ScribeEvent.Connected) {
                throw ServiceFailure("Scribe session timed out.")
            }
            ensureActive()
            mic.start()
            launch {
                val code = mic.readErrorCode.filterNotNull().first()
                throw ServiceFailure("AudioRecord.read failed ($code).")
            }
            launch(Dispatchers.Main.immediate) {
                onReady()
                onStatus("Listening in English…")
                for (event in events) {
                    ensureActive()
                    when (event) {
                        is ScribeEvent.Partial -> if (event.text.isBlank()) onDiscard() else onPartial(event.text)
                        is ScribeEvent.Final -> if (event.text.isBlank()) onDiscard() else onFinal(event.text)
                        else -> Unit
                    }
                }
            }
            mic.directAudioFlow.collect { chunk ->
                try {
                    ensureActive()
                    if (mic.droppedSamples != 0L) throw ServiceFailure("Audio fell behind. Restart Live.")
                    val pcm = ShortArray(chunk.sampleCount)
                    val data = chunk.buffer
                    for (i in pcm.indices) pcm[i] = data.getShort(chunk.byteOffset + i * 2)
                    stream.sendPcm(pcm)
                } finally {
                    chunk.release()
                }
            }
            ensureActive()
            throw ServiceFailure("Microphone stream ended unexpectedly.")
        } finally {
            stream.close()
            events.cancel()
            mic.release()
        }
    }
}
