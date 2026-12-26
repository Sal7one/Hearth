package com.sal7one.hearth.quest

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.MainThread
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.audio.MicRecorder
import com.sal7one.common_jni.audio.PooledAudioChunk
import com.sal7one.common_jni.engine.vosk.VoskEngine
import com.sal7one.common_jni.model.LanguageConfig
import com.sal7one.common_jni.model.SttConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Only bundled local speech can prepare before translation is ready. No audio is captured here. */
internal interface LocalLiveInput : LiveInput {
    @MainThread fun prepare(scope: CoroutineScope, onFatal: (String) -> Unit)
}

/** The phone's Vosk engine and continuous PCM input. No OS speech service or network fallback. */
internal class HearthMic(context: Context) : LocalLiveInput {
    private val app = context.applicationContext
    private var session: Job? = null
    private var pending: CompletableDeferred<suspend (VoskEngine) -> Unit>? = null

    @MainThread
    override fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onDiscard: () -> Unit,
        onStatus: (String) -> Unit,
        onFatal: (String) -> Unit,
        onReady: () -> Unit,
    ) {
        val gate = checkNotNull(pending)
        pending = null
        onStatus("Loading Hearth speech…")
        gate.complete { engine -> capture(engine, onPartial, onFinal, onDiscard, onStatus, onReady) }
    }

    @MainThread
    override fun prepare(scope: CoroutineScope, onFatal: (String) -> Unit) {
        stop()
        val gate = CompletableDeferred<suspend (VoskEngine) -> Unit>()
        pending = gate
        // Stay a child of Live even while waiting for translation. Cancelling startup releases
        // the native handle whether Vosk is still loading or already waiting at the gate.
        session = scope.launch(Dispatchers.IO) {
            // A rapid Stop/Start must wait for release, even if the caller created another HearthMic.
            try {
                microphone.withLock {
                    CommonJni.init(app)
                    val directory = liveSpeechDirectory(app)
                    currentCoroutineContext().ensureActive()
                    val engine = VoskEngine()
                    try {
                        engine.initialize(directory.absolutePath, SttConfig.forStreaming().copy(
                            sampleRate = RATE,
                            streamingChunkDurationMs = FRAME_MS,
                            language = LanguageConfig.Specific("en"),
                            numThreads = 2,
                            modelSha256 = LIVE_SPEECH_SHA,
                        )).getOrThrow()
                        val beginCapture = gate.await()
                        currentCoroutineContext().ensureActive()
                        beginCapture(engine)
                    } finally {
                        // The same owner waits for every in-flight native operation before destruction.
                        withContext(NonCancellable) { engine.release() }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: LinkageError) {
                withContext(Dispatchers.Main.immediate) {
                    onFatal("Hearth speech runtime failed to load (${error.javaClass.simpleName}).")
                }
            } catch (error: Exception) {
                withContext(Dispatchers.Main.immediate) {
                    onFatal(when (error) {
                        is SecurityException -> "Microphone blocked. Check headset permissions."
                        else -> "Hearth speech · " + (error.message ?: error.javaClass.simpleName).take(160)
                    })
                }
            }
        }
    }

    @MainThread
    override fun stop() {
        // Cancel pending main-thread deliveries too. Never send a tail transcript after Stop.
        session?.cancel()
        session = null
        pending = null
    }

    private suspend fun capture(
        engine: VoskEngine,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onDiscard: () -> Unit,
        onStatus: (String) -> Unit,
        onReady: () -> Unit,
    ): Unit = coroutineScope {
        val mic = MicRecorder(sampleRate = RATE, chunkDurationMs = FRAME_MS, useDirectBuffers = true)
        val turns = HearthSpeechTurns()
        try {
            ensureActive()
            if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException()
            }
            mic.start()
            // Release capture immediately on cancellation, independently of an in-flight decoder call.
            val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    val code = mic.readErrorCode.filterNotNull().first()
                    error("AudioRecord.read failed ($code).")
                } finally {
                    mic.stop()
                }
            }
            try {
                withContext(Dispatchers.Main.immediate) {
                    onReady()
                    onStatus("Listening in English…")
                }
                mic.directAudioFlow.collect { frame ->
                    val samples = frame.sampleCount
                    val active = try {
                        ensureActive()
                        mic.requireCompleteAudio()
                        engine.pushAudioDirect(frame.buffer, frame.byteOffset, frame.byteCount, frame.sampleRate)
                            .getOrThrow()
                        frame.audible()
                    } finally {
                        frame.release()
                    }
                    val partial = engine.getPartialTranscript()?.text.orEmpty()
                    when (turns.advance(samples, active, partial)) {
                        HearthSpeechTurns.Action.Hold -> Unit
                        HearthSpeechTurns.Action.Preview ->
                            withContext(Dispatchers.Main.immediate) { onPartial(partial) }
                        HearthSpeechTurns.Action.Finish -> {
                            // Vosk returns *all* segments since reset. Only a finalized window may
                            // reach translation. Reset before admitting the next frame, even on silence.
                            val text = engine.finalize().getOrThrow().fullText.trim()
                            engine.reset().getOrThrow()
                            mic.requireCompleteAudio()
                            withContext(Dispatchers.Main.immediate) {
                                if (text.isEmpty()) onDiscard() else onFinal(text)
                            }
                        }
                    }
                }
                ensureActive()
                error("Microphone stream ended unexpectedly.")
            } finally {
                withContext(NonCancellable) { monitor.cancelAndJoin() }
            }
        } finally {
            mic.release()
        }
    }

    private fun MicRecorder.requireCompleteAudio() {
        // MicRecorder owns eight pooled frames. Never publish a success across a gap.
        readErrorCode.value?.let { error("AudioRecord.read failed ($it).") }
        check(droppedSamples == 0L) { "Audio fell behind ($droppedSamples lost samples). Restart Live." }
    }

    private companion object {
        val microphone = Mutex()
        const val FRAME_MS = 100
    }
}

private const val RATE = 16_000

/** Energy is only a hint for short utterances with no partial. Every sample reaches Vosk. */
private fun PooledAudioChunk.audible(): Boolean {
    var energy = 0L
    for (index in byteOffset until byteOffset + byteCount step 2) {
        val pcm = buffer.getShort(index).toInt()
        energy += pcm * pcm
    }
    return energy > 100L * 100 * sampleCount // Approximately -50 dBFS.
}

/** Advance on the audio clock so a slow frame never masquerades as a pause. */
internal class HearthSpeechTurns {
    enum class Action { Hold, Preview, Finish }

    private var elapsed = 0
    private var quiet = 0
    private var started = false
    private var previous = ""

    fun advance(samples: Int, audible: Boolean, partial: String): Action {
        val changed = partial != previous
        if (!started && (audible || partial.isNotEmpty())) {
            started = true
            elapsed = 0
        }
        elapsed += samples
        quiet = if (audible || changed) 0 else quiet + samples
        // Native getPartial clears when Vosk internally commits an utterance. A compact
        // word may never produce a preview. Flush those on quiet, and cap unbroken speech.
        if ((changed && partial.isEmpty()) ||
            (started && (quiet >= RATE * 9 / 10 || elapsed >= RATE * 6)) ||
            elapsed >= RATE * 15
        ) {
            previous = ""
            started = false
            elapsed = 0
            quiet = 0
            return Action.Finish
        }
        previous = partial
        return if (changed) Action.Preview else Action.Hold
    }
}
