package com.sal7one.hearth.quest

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sal7one.hearth.core.providers.CloudProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class VoiceConnection(
    val provider: CloudProvider,
    val model: String,
    val voice: String,
    val reselect: (model: String, voice: String) -> VoiceConnection,
    val play: suspend (Context, String, String) -> Unit,
)

internal fun interface NetworkVoiceFactory {
    fun connect(provider: CloudProvider, model: String, voice: String, key: String): VoiceConnection
}

/** One pronunciation at a time, local unless a network voice was explicitly enabled. */
class Pronunciation(context: Context, private val onStatus: (String) -> Unit) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val active = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = active.asStateFlow()
    private var engine: TextToSpeech? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var remote: Job? = null
    internal var network by mutableStateOf<VoiceConnection?>(null)
        private set

    internal fun useNetwork(connection: VoiceConnection?) = onMain {
        if (!closed) {
            end(null)
            network = connection
        }
    }
    private var nextId = 0L
    private var current: String? = null
    private var closed = false
    private val timeout = Runnable { end("Pronunciation timed out.") }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(id: String?) = forCurrent(id) { onStatus("Playing pronunciation.") }
        override fun onDone(id: String?) = forCurrent(id) { end("Pronunciation finished.", release = false) }
        override fun onStop(id: String?, interrupted: Boolean) = forCurrent(id) { end("Pronunciation stopped.") }
        @Deprecated("Required by Android TTS")
        override fun onError(id: String?) = forCurrent(id) { end("Pronunciation failed.") }
        override fun onError(id: String?, errorCode: Int) = forCurrent(id) {
            if (errorCode == TextToSpeech.ERROR_NOT_INSTALLED_YET) end("No offline voice for this language is installed on this headset.")
            else end("Pronunciation failed (voice error $errorCode).")
        }
    }

    // Android may call onInit before the constructor returns, or deliver a callback after stop.
    private fun forCurrent(id: String?, action: () -> Unit) {
        if (id != null) main.post { if (current == id) action() }
    }

    fun speak(phrase: String, language: String) = onMain {
        if (closed) return@onMain
        if (current != null) end(null)
        val text = phrase.trim()
        val region = when (language) {
            "es" -> "ES"
            "zh" -> "CN"
            "ru" -> "RU"
            "ar" -> "SA"
            else -> return@onMain onStatus("Unsupported voice language.")
        }
        if (text.isEmpty()) return@onMain onStatus("Enter a translation first.")
        val id = (++nextId).toString()
        current = id
        active.value = true
        main.postDelayed(timeout, 60_000)
        val connection = network
        if (connection != null) {
            onStatus("Preparing AI speech with ${connection.provider.label}…")
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val result = try {
                    connection.play(app, text, language)
                    "Pronunciation finished."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    (error as? ServiceFailure)?.message ?: "${connection.provider.label} playback failed."
                }
                if (current == id) {
                    remote = null
                    end(result)
                }
            }
            remote = job
            job.start()
            return@onMain
        }
        if (engine != null) return@onMain play(id, text, language, region)
        onStatus("Preparing the local voice.")
        try {
            engine = TextToSpeech(app) { status ->
                forCurrent(id) {
                    if (status == TextToSpeech.SUCCESS) play(id, text, language, region)
                    else end("Text-to-speech is unavailable on this headset.")
                }
            }
        } catch (_: RuntimeException) {
            end("Text-to-speech is unavailable on this headset.")
        }
    }

    private fun play(id: String, text: String, language: String, region: String) {
        val tts = engine ?: return
        try {
            val voice = tts.voices.orEmpty().filter {
                it.locale.language == language && (language != "zh" || it.locale.country in setOf("CN", "SG", "TW", "")) && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
            }.maxWithOrNull(compareBy<Voice> { it.locale.country == region }.thenBy { it.quality })
                ?: return end("No offline voice for this language is installed on this headset.")
            if (tts.setVoice(voice) != TextToSpeech.SUCCESS || tts.voice != voice ||
                tts.setOnUtteranceProgressListener(progress) != TextToSpeech.SUCCESS ||
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS
            ) end("The offline voice for this language could not start.")
        } catch (_: RuntimeException) {
            end("The offline voice for this language is unavailable.")
        }
    }

    fun stop() = onMain { if (current != null) end("Pronunciation stopped.") }
    fun close() = onMain { closed = true; end(null); network = null; scope.cancel() }

    private fun end(status: String?, release: Boolean = true) {
        current = null
        remote?.cancel()
        remote = null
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
