package com.sal7one.hearth.quest

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.MainThread

/**
 * Horizon OS ends each recognition request on a pause. Keep one local recognizer warm
 * and start another request only after a terminal callback. Never use a cloud fallback.
 * All entry points and Android recognition callbacks run on the main thread.
 */
internal class LiveMic(context: Context) : LiveInput {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var session: Session? = null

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
        val next = Session(onPartial, onFinal, onDiscard, onStatus, onFatal, onReady)
        session = next
        next.listen()
    }

    @MainThread
    override fun stop() {
        val old = session ?: return
        session = null
        main.removeCallbacksAndMessages(null)
        old.release()
    }

    private inner class Session(
        val partial: (String) -> Unit,
        val finalText: (String) -> Unit,
        val discard: () -> Unit,
        val status: (String) -> Unit,
        val reportError: (String) -> Unit,
        val ready: () -> Unit,
    ) {
        private var recognizer: SpeechRecognizer? = null
        private var turn: Turn? = null
        private var failures = 0

        fun release() {
            val old = recognizer ?: return
            recognizer = null
            val pending = turn != null
            turn = null
            if (pending) runCatching { old.cancel() }
            runCatching { old.destroy() }
        }

        private fun fail(message: String) {
            if (session !== this) return
            stop()
            reportError(message)
        }

        fun listen() {
            if (session !== this) return
            try {
                if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    return fail("Allow microphone access to use Live.")
                }
                if (recognizer == null) {
                    if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) {
                        return fail("Offline speech unavailable. Check Horizon OS and headset support.")
                    }
                    recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
                }
                val engine = checkNotNull(recognizer)
                val request = Turn()
                turn = request
                engine.setRecognitionListener(request)
                main.postDelayed(request.timeout, 12_000)
                engine.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                })
            } catch (_: SecurityException) {
                fail("Microphone blocked. Check permission and headset privacy settings.")
            } catch (error: RuntimeException) {
                fail("Offline speech failed to start (${error.javaClass.simpleName}).")
            }
        }

        private fun retry(reason: String) {
            if (session !== this) return
            release()
            if (++failures > 3) return fail(reason)
            main.postDelayed(::listen, 500L shl (failures - 1))
            status("$reason Retrying…")
        }

        private inner class Turn : RecognitionListener {
            private val started = SystemClock.elapsedRealtime()
            private var speaking = false
            private var draining = false
            private var previous = ""
            private val current get() = turn === this && session === this@Session

            val timeout = Runnable {
                if (current) {
                    discard()
                    retry("Offline speech timed out.")
                }
            }

            // Flush a long monologue so a translation needn't wait indefinitely for a pause.
            // stopListening still owes us a final result or error. Bound that wait too.
            private val flush = Runnable {
                if (current) {
                    draining = true
                    main.postDelayed(timeout, 3_000)
                    try {
                        recognizer?.stopListening()
                    } catch (_: RuntimeException) {
                        if (current) {
                            discard()
                            retry("Offline speech could not finish.")
                        }
                    }
                }
            }

            private fun clearTimers() {
                main.removeCallbacks(timeout)
                main.removeCallbacks(flush)
            }

            override fun onReadyForSpeech(params: Bundle?) {
                if (!current || speaking || draining) return
                clearTimers()
                main.postDelayed(flush, 30_000)
                ready()
                status("Listening in English…")
            }

            override fun onBeginningOfSpeech() {
                if (!current || speaking || draining) return
                speaking = true
                ready()
                clearTimers()
                main.postDelayed(flush, 9_000)
            }

            override fun onEndOfSpeech() {
                if (!current || draining) return
                draining = true
                clearTimers()
                main.postDelayed(timeout, 3_000)
            }

            private fun text(bundle: Bundle?) = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty()

            override fun onPartialResults(partialResults: Bundle?) {
                if (!current) return
                val next = text(partialResults)
                if (next == previous) return
                previous = next
                if (next.isEmpty()) return discard()
                onBeginningOfSpeech()
                partial(next)
            }

            private fun finish(value: String) {
                if (!current) return
                clearTimers()
                turn = null
                // Some broken services report instant empty results in a loop. Ordinary
                // silence can last indefinitely without exhausting the retry budget.
                if (value.isEmpty() && SystemClock.elapsedRealtime() - started < 500) {
                    discard()
                    return retry("Speech ended too quickly.")
                }
                failures = 0
                main.postDelayed(::listen, 60)
                if (value.isEmpty()) discard() else finalText(value)
            }

            override fun onResults(results: Bundle?) = finish(text(results))

            override fun onError(error: Int) {
                if (!current) return
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    return finish("")
                }
                clearTimers()
                turn = null
                discard()
                when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> retry("Speech recognizer busy.")
                    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> retry("Offline speech disconnected.")
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        fail("Microphone blocked. Check access, mute and account settings.")
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        fail("English offline speech is unavailable on this headset.")
                    SpeechRecognizer.ERROR_AUDIO -> fail("Audio capture failed. Check calls and microphone access.")
                    SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> fail("Too many speech requests. Wait before restarting Live.")
                    else -> fail("Offline speech failed ($error).")
                }
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }
    }
}
