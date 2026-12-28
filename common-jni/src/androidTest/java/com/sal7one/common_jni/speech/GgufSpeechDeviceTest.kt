package com.sal7one.common_jni.speech

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.audio.PcmWave
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.model.ModelIntegrityException
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.hearth.core.models.GgufSpeechModel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/** Opt in with scripts/speech/parakeet/android_smoke.py. No mic, network or bundled weights. */
@RunWith(AndroidJUnit4::class)
class GgufSpeechDeviceTest {
    private fun manifest(dir: File, model: GgufSpeechModel) {
        val asset = JSONObject().put("path", model.filename).put("bytes", model.bytes).put("sha256", model.sha256)
        File(dir, SpeechModelPackage.MANIFEST).writeText(JSONObject().put("schemaVersion", 1)
            .put("profile", model.id).put("roles", JSONObject().put("model", model.filename))
            .put("files", JSONArray().put(asset)).toString())
    }

    private suspend fun checkCorruption(runtime: SpeechRuntime, cache: File) {
        val bad = Files.createTempDirectory(cache.toPath(), "gguf-corrupt").toFile()
        try {
            // Right size, magic and declared hash. Never modify the staged model.
            val model = checkNotNull(GgufSpeechCatalog.find(SpeechProfile.PARAKEET_110M.id))
            RandomAccessFile(File(bad, model.filename), "rw").use {
                it.writeBytes("GGUF")
                it.setLength(model.bytes)
            }
            manifest(bad, model)
            try {
                runtime.open(bad).close()
                fail("Accepted corrupt Parakeet weights")
            } catch (e: ModelIntegrityException) {
                assertTrue(e.toString(), e.message.orEmpty().contains("SHA-256 mismatch"))
            }
        } finally {
            bad.deleteRecursively()
        }
    }

    @Test fun nativeSpeechOnEnglishFixture() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("hearthGgufSmoke") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        CommonJni.init(context)
        val root = File(context.filesDir, "gguf-smoke")
        val wav = File(root, "fleurs-en-1994.wav")
        ModelIntegrity.inspect(wav, "87b07077bb93243d060a9711b36095a7b3be3530ef6035a3e91179c049293b3e")
        val clip = PcmWave.decode(wav.readBytes())
        assertEquals(16_000, clip.sampleRate)
        assertEquals(0, clip.samples.size % 320)
        val runtime = SpeechRuntime()
        runBlocking {
            checkCorruption(runtime, context.cacheDir)
            for (profile in listOf(SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN,
                SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8)) {
                val check = runtime.availability(profile)
                assertTrue("${profile.id}: ${check.error}", check.available)
                val dir = File(root, profile.id)
                manifest(dir, checkNotNull(GgufSpeechCatalog.find(profile.id)))
                val source = if (profile.backend == SpeechBackend.PARAKEET) "auto" else "en"
                val session = runtime.open(dir, SpeechOptions(sourceLanguage = source, numThreads = 4,
                    maxUtteranceMs = 15_000, silenceMs = 2_000, silenceThresholdDb = -65f))
                try {
                    assertEquals(profile, session.profile)
                    repeat(2) { pass ->
                        if (pass == 1) session.reset()
                        val silence = ShortArray(320)
                        var at = 0L
                        val events = mutableListOf<SpeechTranscript>()
                        suspend fun push(frame: ShortArray) {
                            val update = session.accept(frame, at)
                            at += frame.size
                            assertEquals(at, update.acceptedSamples)
                            events.addAll(update.transcripts)
                        }
                        repeat(10) { push(silence) }
                        assertTrue(events.isEmpty())
                        for (i in clip.samples.indices step 320) push(clip.samples.copyOfRange(i, i + 320))
                        // First force the tail via finish, then let silence close the utterance.
                        if (pass == 1) repeat(105) { push(silence) }
                        assertEquals("${profile.id} before finish", pass, events.size)
                        val tail = session.finish()
                        assertEquals(at, tail.acceptedSamples)
                        events.addAll(tail.transcripts)
                        assertEquals("${profile.id} duplicate or missing final", 1, events.size)
                        val event = events.single()
                        assertTrue(event.isFinal)
                        assertEquals("en", event.sourceLanguage)
                        assertTrue(event.audioEndSamples in 1L..at)
                        assertTrue(event.text, listOf("needless", "language", "portuguese")
                            .count { event.text.contains(it, ignoreCase = true) } >= 2)
                        Log.i("HearthGgufSmoke", "${profile.id} pass=$pass ${session.executionInfo}: ${event.text}")
                    }
                } finally {
                    session.close()
                }
                assertTrue(runCatching { session.reset() }.exceptionOrNull() is IllegalStateException)
            }
        }
        Log.i("HearthGgufSmoke", "All three models, corruption, silence, finish, reset and close PASS")
    }
}
