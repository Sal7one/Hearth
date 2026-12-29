package com.sal7one.common_jni.speech

import android.os.Build
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.audio.PcmWave
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.model.ModelIntegrityException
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
import kotlin.math.abs

/** Opt in with scripts/speech/alternatives/tstt-abi/android_smoke.py on ARM64. */
@RunWith(AndroidJUnit4::class)
class TsttSpeechDeviceTest {
    private fun writeManifest(dir: File, model: TsttModel) {
        val asset = JSONObject().put("path", model.filename).put("bytes", model.bytes).put("sha256", model.sha256)
        File(dir, SpeechModelPackage.MANIFEST).writeText(JSONObject().put("schemaVersion", 1)
            .put("profile", model.id).put("roles", JSONObject().put("model", model.filename))
            .put("files", JSONArray().put(asset)).toString())
    }

    private suspend fun rejectDamagedCopy(runtime: SpeechRuntime, root: File, cache: File) {
        val model = checkNotNull(TsttCatalog.find(SpeechProfile.TSTT_CONFORMER_SMALL.id))
        val dir = Files.createTempDirectory(cache.toPath(), "tstt-damaged").toFile()
        try {
            // Keep the original size, header and manifest. Damage one byte in a private copy.
            val copy = File(File(root, model.id), model.filename).copyTo(File(dir, model.filename))
            RandomAccessFile(copy, "rw").use {
                val at = model.bytes / 2
                it.seek(at)
                val changed = it.readUnsignedByte() xor 1
                it.seek(at)
                it.writeByte(changed)
            }
            writeManifest(dir, model)
            try {
                runtime.open(dir).close()
                fail("Accepted a corrupt Conformer model")
            } catch (e: ModelIntegrityException) {
                assertTrue(e.toString(), e.message.orEmpty().contains("SHA-256 mismatch"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun replay(session: SpeechSession, pcm: ShortArray, pause: Boolean) {
        var offset = 0L
        val events = mutableListOf<SpeechTranscript>()
        suspend fun push(frame: ShortArray) {
            val update = session.accept(frame, offset)
            offset += frame.size
            assertEquals(offset, update.acceptedSamples)
            events.addAll(update.transcripts)
        }
        val silence = ShortArray(320)
        repeat(10) { push(silence) }
        assertTrue(events.isEmpty())
        for (i in pcm.indices step 320) push(pcm.copyOfRange(i, i + 320))
        // The first pass flushes via finish. After reset, silence must emit before finish.
        if (pause) repeat(105) { push(silence) }
        val id = session.profile.id
        assertEquals("$id before finish", if (pause) 1 else 0, events.size)
        val tail = session.finish()
        assertEquals(offset, tail.acceptedSamples)
        events.addAll(tail.transcripts)
        assertEquals("$id duplicate or missing final", 1, events.size)
        val event = events.single()
        assertTrue(event.isFinal)
        assertEquals("en", event.sourceLanguage)
        assertTrue(event.audioEndSamples in 1L..offset)
        assertTrue("$id: ${event.text}", listOf("needless", "language", "portuguese")
            .count { event.text.contains(it, ignoreCase = true) } >= 2)
        Log.i("HearthTsttSmoke", "$id pause=$pause ${session.executionInfo}: ${event.text}")
    }

    @Test fun speechRuntimeOnPinnedModels() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("hearthTsttSmoke") == "true")
        assertTrue("Expected ARM64 test APK", Process.is64Bit() && "arm64-v8a" in Build.SUPPORTED_ABIS)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.filesDir, "tstt-smoke")
        val wav = File(root, "fleurs-en-1994.wav")
        ModelIntegrity.inspect(wav, "d60aa8aa316014d4a1fe9156a48ff51f18b8d3cdde16edefc965551bb1225302")
        val audio = PcmWave.decode(wav.readBytes())
        assertEquals(16_000, audio.sampleRate)
        assertEquals(0, audio.samples.size % 320)
        // The bundled FLEURS sample is quiet. Use the same peak normalization as Hearth Bench.
        val peak = audio.samples.maxOf { abs(it.toInt()) } / 32768.0
        val pcm = audio.samples
        if (peak in 0.0001..0.5) for (i in pcm.indices) pcm[i] = (pcm[i] * 0.9 / peak).toInt().toShort()

        CommonJni.init(context)
        val runtime = SpeechRuntime()
        runBlocking {
            rejectDamagedCopy(runtime, root, context.cacheDir)
            for (profile in listOf(SpeechProfile.TSTT_CONFORMER_SMALL, SpeechProfile.TSTT_PARAKEET_110M,
                SpeechProfile.TSTT_COHERE_NANO_Q8)) {
                val model = checkNotNull(TsttCatalog.find(profile.id))
                val availability = runtime.availability(profile)
                assertTrue("${model.id}: ${availability.error}", availability.available)
                val dir = File(root, model.id)
                writeManifest(dir, model)
                val source = if (profile.fixedSourceLanguage == "en") "auto" else "en"
                val session = runtime.open(dir, SpeechOptions(sourceLanguage = source, numThreads = 4,
                    maxUtteranceMs = 12_000, silenceMs = 2_000, silenceThresholdDb = -45f))
                try {
                    assertEquals(profile, session.profile)
                    assertTrue(session.executionInfo, session.executionInfo.contains("tstt / CPU"))
                    replay(session, pcm, pause = false)
                    session.reset()
                    replay(session, pcm, pause = true)
                } finally {
                    session.close()
                }
                assertTrue(runCatching { session.reset() }.exceptionOrNull() is IllegalStateException)
            }
        }
        Log.i("HearthTsttSmoke", "Three models, corruption, silence, finish, reset and close PASS")
    }
}
