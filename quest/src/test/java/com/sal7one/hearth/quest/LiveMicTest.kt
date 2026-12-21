package com.sal7one.hearth.quest

import android.Manifest
import android.os.Bundle
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class LiveMicTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val engine get() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    private lateinit var mic: LiveMic
    private val previews = mutableListOf<String>()
    private val finals = mutableListOf<String>()
    private val errors = mutableListOf<String>()
    private var discards = 0

    @Before fun setup() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        mic = LiveMic(app)
    }

    @After fun teardown() = mic.stop()

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun start() {
        mic.start({ previews += it }, { finals += it }, { discards++ }, {}, { errors += it })
        advance(0)
    }

    private fun words(value: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(value))
    }

    @Test fun commitsOneFinalPerTurnAndAcceptsRepeatsAcrossTurns() {
        start()
        val request = engine.lastRecognizerIntent
        assertTrue(request.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
        assertTrue(request.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false))
        assertEquals("en-US", request.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        engine.triggerOnReadyForSpeech(Bundle())
        engine.triggerOnPartialResults(words(" Hello "))
        engine.triggerOnPartialResults(words("Hello"))
        engine.triggerOnEndOfSpeech()
        engine.triggerOnResults(words("Hello there."))
        engine.triggerOnResults(words("Duplicate"))
        advance(100)
        engine.triggerOnResults(words("Hello there."))
        assertEquals(listOf("Hello"), previews)
        assertEquals(listOf("Hello there.", "Hello there."), finals)
        assertTrue(errors.isEmpty())
    }

    @Test fun ordinarySilenceKeepsListeningWithoutPromotingGuesses() {
        start()
        repeat(5) {
            advance(1_500)
            engine.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            advance(100)
        }
        engine.triggerOnPartialResults(words("Uncertain"))
        advance(1_500)
        engine.triggerOnResults(words(""))
        advance(100)
        engine.triggerOnResults(words("Good morning."))
        assertEquals(6, discards)
        assertEquals(listOf("Good morning."), finals)
        assertTrue(errors.isEmpty())
    }

    @Test fun stopCancelsBackoffAndIgnoresLateServiceCallbacks() {
        start()
        val old = engine
        old.triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        assertTrue(old.isDestroyed)
        mic.stop()
        advance(5_000)
        assertSame(old, engine)
        start()
        old.triggerOnPartialResults(words("Old"))
        old.triggerOnResults(words("Stale"))
        engine.triggerOnResults(words("New"))
        mic.stop()
        advance(60_000)
        assertTrue(engine.isDestroyed)
        assertTrue(previews.isEmpty())
        assertEquals(listOf("New"), finals)
        assertTrue(errors.isEmpty())
    }

    @Test fun rapidServiceFailuresBackOffThenStop() {
        start()
        for (delay in listOf(500L, 1_000L, 2_000L)) {
            val old = engine
            old.triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            advance(delay - 1)
            assertSame(old, engine)
            advance(1)
            assertNotSame(old, engine)
        }
        engine.triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        advance(30_000)
        assertTrue(engine.isDestroyed)
        assertTrue(errors.single().contains("busy"))
    }

    @Test fun aMissingTerminalCallbackCannotBlockTheNextTurn() {
        start()
        val old = engine
        old.triggerOnPartialResults(words("Possibly"))
        old.triggerOnEndOfSpeech()
        advance(4_000)
        assertTrue(old.isDestroyed)
        old.triggerOnResults(words("Late"))
        engine.triggerOnResults(words("Next"))
        assertEquals(1, discards)
        assertEquals(listOf("Next"), finals)
    }

    @Test fun noFallbackIfDeviceRecognitionIsUnavailable() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        start()
        assertTrue(errors.single().contains("Offline speech unavailable"))
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    @Test fun removingMicAccessPreventsTheNextTurn() {
        start()
        engine.triggerOnResults(words("Before"))
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        advance(100)
        assertTrue(engine.isDestroyed)
        assertTrue(errors.single().contains("microphone"))
    }
}
