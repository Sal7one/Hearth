package com.sal7one.hearth.quest

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** An explicit tap requests one local utterance. Stop is available during initialization too. */
class Pronunciation(context: Context, private val onStatus: (String) -> Unit) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val active = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = active.asStateFlow()
    private var engine: TextToSpeech? = null
    private var nextId = 0L
    private var current: String? = null
    private var closed = false
    private val timeout = Runnable { end("Arabic pronunciation timed out.") }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(id: String?) = forCurrent(id) { onStatus("Playing Arabic pronunciation.") }
        override fun onDone(id: String?) = forCurrent(id) { end("Pronunciation finished.", release = false) }
        override fun onStop(id: String?, interrupted: Boolean) = forCurrent(id) { end("Pronunciation stopped.") }
        @Deprecated("Required by Android TTS")
        override fun onError(id: String?) = forCurrent(id) { end("Arabic pronunciation failed.") }
        override fun onError(id: String?, errorCode: Int) = forCurrent(id) {
            if (errorCode == TextToSpeech.ERROR_NOT_INSTALLED_YET) end("No offline Arabic voice is installed on this headset.")
            else end("Arabic pronunciation failed (voice error $errorCode).")
        }
    }

    // Android may call onInit before the constructor returns, or deliver a callback after stop.
    private fun forCurrent(id: String?, action: () -> Unit) {
        if (id != null) main.post { if (current == id) action() }
    }

    fun speak(arabic: String) = onMain {
        if (closed) return@onMain
        if (current != null) end(null)
        val text = arabic.trim()
        if (text.isEmpty()) return@onMain onStatus("Enter an Arabic translation first.")
        val id = (++nextId).toString()
        current = id
        active.value = true
        main.postDelayed(timeout, 60_000)
        if (engine != null) return@onMain play(id, text)
        onStatus("Preparing the Arabic voice.")
        try {
            engine = TextToSpeech(app) { status ->
                forCurrent(id) {
                    if (status == TextToSpeech.SUCCESS) play(id, text)
                    else end("Text-to-speech is unavailable on this headset.")
                }
            }
        } catch (_: RuntimeException) {
            end("Text-to-speech is unavailable on this headset.")
        }
    }

    private fun play(id: String, text: String) {
        val tts = engine ?: return
        try {
            val voice = tts.voices.orEmpty().filter {
                it.locale.language == "ar" && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
            }.maxWithOrNull(compareBy<Voice> { it.locale.country == "SA" }.thenBy { it.quality })
                ?: return end("No offline Arabic voice is installed on this headset.")
            if (tts.setVoice(voice) != TextToSpeech.SUCCESS || tts.voice != voice ||
                tts.setOnUtteranceProgressListener(progress) != TextToSpeech.SUCCESS ||
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS
            ) end("The offline Arabic voice could not start.")
        } catch (_: RuntimeException) {
            end("The offline Arabic voice is unavailable.")
        }
    }

    fun stop() = onMain { if (current != null) end("Pronunciation stopped.") }
    fun close() = onMain { closed = true; end(null) }

    private fun end(status: String?, release: Boolean = true) {
        current = null
        active.value = false
        main.removeCallbacks(timeout)
        if (release) {
            val old = engine
            engine = null
            runCatching { old?.stop() }
            runCatching { old?.shutdown() }
        }
        status?.let(onStatus)
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == main.looper) action() else main.post { action() }
    }
}
