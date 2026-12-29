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
import com.sal7one.common_jni.speech.LiveSpeechProcessor
import com.sal7one.common_jni.speech.SpeechProcessorState
import com.sal7one.common_jni.speech.SpeechRuntime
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

/** Only local speech can prepare before translation is ready. No audio is captured here. */
internal interface LocalLiveInput : LiveInput {
    @MainThread fun prepare(scope: CoroutineScope, onFatal: (String) -> Unit)
}

/** Hearth's local engines and continuous PCM input. No OS speech service or network fallback. */
internal class HearthMic(context: Context, private val choice: HeadsetSpeech = HeadsetSpeech.Vosk) : LocalLiveInput {
    private class Events(
        val onPartial: (String) -> Unit,
        val onFinal: (String) -> Unit,
        val onDiscard: () -> Unit,
        val onStatus: (String) -> Unit,
        val onReady: () -> Unit,
    )

    private val app = context.applicationContext
    private var session: Job? = null
    private var pending: CompletableDeferred<Events>? = null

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
        onStatus("Loading ${choice.title}…")
        gate.complete(Events(onPartial, onFinal, onDiscard, onStatus, onReady))
    }

    @MainThread
    override fun prepare(scope: CoroutineScope, onFatal: (String) -> Unit) {
        stop()
        val gate = CompletableDeferred<Events>()
        pending = gate
        // Stay a child of Live even while waiting for translation. Cancelling startup releases
        // the native handle whether the model is still loading or already waiting at the gate.
        session = scope.launch(Dispatchers.IO) {
            // A rapid Stop/Start must wait for release, even if the caller created another HearthMic.
            try {
                microphone.withLock {
                    CommonJni.init(app)
                    if (choice.profile != null) {
                        runPack(gate)
                        return@withLock
                    }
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
                        val events = gate.await()
                        capture(events) { mic -> vosk(mic, engine, events) }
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
                        else -> "${choice.title} · " + (error.message ?: error.javaClass.simpleName).take(160)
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

    private suspend fun runPack(gate: CompletableDeferred<Events>) = SpeechPacks.lock.withLock {
        val directory = checkNotNull(SpeechPacks.installed(app.noBackupFilesDir, choice.pack)) {
            "Open Presets and install this model again."
        }
        val runtime = SpeechRuntime()
        val availability = runtime.availability(checkNotNull(choice.profile))
        check(availability.available) { availability.error ?: "Speech engine unavailable." }
        val speech = runtime.open(directory, choice.options)
        try {
            check(speech.profile == choice.profile)
            val events = gate.await()
            val processor = LiveSpeechProcessor(speech, maxQueuedSamples = 32_000)
            try {
                capture(events, speech.executionInfo) { mic -> recognize(mic, processor, events) }
            } finally {
                withContext(NonCancellable) { processor.close() }
            }
        } finally {
            // Idempotent if the processor closed it. Also covers cancellation before gate delivery.
            speech.close()
        }
    }

    private suspend fun capture(
        events: Events, executionInfo: String = "", read: suspend (MicRecorder) -> Unit,
    ): Unit = coroutineScope {
        val mic = MicRecorder(sampleRate = RATE, chunkDurationMs = FRAME_MS, useDirectBuffers = true)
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
                    events.onReady()
                    // Report the kernel that actually opened, never infer it from the headset model.
                    events.onStatus(when {
                        "ARM I8MM packed Q8" in executionInfo -> "Listening in English · I8MM Q8"
                        "ARMv8.2 dot product" in executionInfo -> "Listening in English · Dot product"
                        else -> "Listening in English…"
                    })
                }
                read(mic)
                ensureActive()
                error("Microphone stream ended unexpectedly.")
            } finally {
                withContext(NonCancellable) { monitor.cancelAndJoin() }
            }
        } finally {
            mic.release()
        }
    }

    private suspend fun vosk(mic: MicRecorder, engine: VoskEngine, events: Events) {
        val turns = HearthSpeechTurns()
        mic.directAudioFlow.collect { frame ->
            val samples = frame.sampleCount
            val active = try {
                currentCoroutineContext().ensureActive()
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
                    withContext(Dispatchers.Main.immediate) { events.onPartial(partial) }
                HearthSpeechTurns.Action.Finish -> {
                    // Vosk returns *all* segments since reset. Only a finalized window may
                    // reach translation. Reset before admitting the next frame, even on silence.
                    val text = engine.finalize().getOrThrow().fullText.trim()
                    engine.reset().getOrThrow()
                    mic.requireCompleteAudio()
                    withContext(Dispatchers.Main.immediate) {
                        if (text.isEmpty()) events.onDiscard() else events.onFinal(text)
                    }
                }
            }
        }
    }

    private suspend fun recognize(mic: MicRecorder, processor: LiveSpeechProcessor, events: Events) = coroutineScope {
        // The worker takes a bounded copy. Return every recorder frame immediately, including on failure.
        val pcm = ShortArray(RATE * FRAME_MS / 1000)
        val captions = launch {
            while (true) {
                ensureActive()
                val snapshot = processor.snapshot()
                when (val state = snapshot.state) {
                    SpeechProcessorState.Running -> Unit
                    is SpeechProcessorState.Failed -> error(state.error.message ?: "Speech inference failed.")
                    else -> error("Speech engine closed unexpectedly.")
                }
                if (snapshot.finals.isNotEmpty() || snapshot.partial != null) {
                    mic.requireCompleteAudio()
                    withContext(Dispatchers.Main.immediate) {
                        for (text in snapshot.finals) {
                            if (text.text.isBlank()) events.onDiscard() else events.onFinal(text.text.trim())
                        }
                        snapshot.partial?.let { events.onPartial(it.text) }
                    }
                }
                processor.awaitChange(snapshot.revision)
            }
        }
        try {
            mic.directAudioFlow.collect { frame ->
                try {
                    ensureActive()
                    mic.requireCompleteAudio()
                    val samples = frame.sampleCount
                    check(frame.sampleRate == RATE && samples in 1..pcm.size)
                    for (i in 0 until samples) pcm[i] = frame.buffer.getShort(frame.byteOffset + 2 * i)
                    if (!processor.tryAccept(pcm, samples)) {
                        val cause = (processor.state.value as? SpeechProcessorState.Failed)?.error
                        error(cause?.message ?: "Decoder fell behind. Try a smaller speech model.")
                    }
                } finally {
                    frame.release()
                }
            }
        } finally {
            captions.cancel()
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
