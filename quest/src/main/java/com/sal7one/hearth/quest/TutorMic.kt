package com.sal7one.hearth.quest

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One tap, one offline utterance, one editable draft. Never start the generic recognition service. */
internal class TutorMic(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var active: SpeechRecognizer? = null
    var listening by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    private val timeout = Runnable { stop("Listening timed out. Tap Speak to try again.") }

    fun stop(message: String = "") {
        val old = active
        active = null
        main.removeCallbacks(timeout)
        listening = false
        status = message
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }

    fun listen(language: String, requestPermission: () -> Unit, speech: (Boolean) -> Unit = {}, onDraft: (String) -> Unit) {
        stop()
        val tag = when (language) {
            "en" -> "en-US"
            "es" -> "es-ES"
            "zh" -> "zh-CN"
            "ru" -> "ru-RU"
            "ar" -> "ar-SA"
            else -> return stop("Type your answer in this language.")
        }
        try {
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) {
                return stop("Offline speech unavailable. Type or choose a reply.")
            }
            if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                status = "Mic access needed. After granting it, tap Speak again."
                requestPermission()
                return
            }
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
            active = recognizer
            listening = true
            status = "Starting the headset microphone…"
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (active === recognizer) status = "Listening on this headset…"
                }
                override fun onEndOfSpeech() {
                    if (active === recognizer) {
                        speech(false)
                        status = "Checking your words…"
                    }
                }
                override fun onError(error: Int) {
                    if (active !== recognizer) return
                    stop(when (error) {
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Offline speech unavailable for this language. Try typing."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone access is off. Try typing."
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I missed that. Try again or type your reply."
                        else -> "Offline speech failed ($error). Try typing."
                    })
                }

                override fun onResults(results: Bundle?) {
                    if (active !== recognizer) return
                    speech(false)
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (text.isBlank()) return stop("I missed that. Try again or type your reply.")
                    stop("Check the words, then tap Send.")
                    onDraft(text)
                }
                override fun onBeginningOfSpeech() { if (active === recognizer) speech(true) }
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            main.postDelayed(timeout, 15_000)
            recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            })
        } catch (_: RuntimeException) {
            stop("Offline recognition could not start. Try typing.")
        }
    }
}
