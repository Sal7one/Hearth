package com.sal7one.common_jni.speech

import android.os.Build
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.audio.PcmWave
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Run one isolated pass with scripts/speech/i8mm/android_smoke.py. No microphone or app storage. */
@RunWith(AndroidJUnit4::class)
class I8mmSpeechDeviceTest {
    private data class Model(val profile: SpeechProfile, val filename: String, val bytes: Long, val sha: String)
    private data class Clip(val id: String, val frames: List<ShortArray>)

    // All calls use the production JNI entry points. The control disables only I8MM selection.
    private object Control : SpeechDriver by SpeechNative {
        override fun create(config: String): Long =
            SpeechNative.create(JSONObject(config).put("allowI8mm", false).toString())
    }

    private fun prepareModel(dir: File, engine: String): Model {
        val model = when (engine) {
            "cohere" -> {
                val profile = SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8
                val item = checkNotNull(GgufSpeechCatalog.find(profile.id))
                Model(profile, item.filename, item.bytes, item.sha256)
            }
            "nemo" -> Model(SpeechProfile.NEMOTRON_3_5_ASR_0_6B,
                "nemotron-3.5-asr-streaming-0.6b.q8_0.gguf", 741548352L,
                "a5c435f294eea8f88ce68dd27b8c3bfea7f777cb2fbba04fcd30eaa555f429ae")
            else -> error("Unknown test model")
        }
        val asset = JSONObject().put("path", model.filename).put("bytes", model.bytes).put("sha256", model.sha)
        File(dir, SpeechModelPackage.MANIFEST).writeText(JSONObject().put("schemaVersion", 1)
            .put("profile", model.profile.id).put("roles", JSONObject().put("model", model.filename))
            .put("files", JSONArray().put(asset)).toString())
        return model
    }

    private fun loadAudio(root: File): List<Clip> {
        val manifest = File(root, "manifest.tsv")
        ModelIntegrity.inspect(manifest, "48cc60ca274bbbdb55302aa17622b785bb129dd3c47306c9bb44220ca3f5bf5d")
        return manifest.readLines().drop(1).map { row ->
            val fields = row.split('\t')
            val id = fields.first()
            val file = File(root, "wavs/$id.wav")
            ModelIntegrity.inspect(file, fields.last())
            val clip = PcmWave.decode(file.readBytes())
            assertEquals(16_000, clip.sampleRate)
            assertEquals(0, clip.samples.size % 320)
            Clip(id, (clip.samples.indices step 320).map { clip.samples.copyOfRange(it, it + 320) })
        }.also { assertEquals(7, it.size) }
    }

    private suspend fun replay(session: SpeechSession, clip: Clip): JSONObject {
        session.reset()
        val events = mutableListOf<SpeechTranscript>()
        var accepted = 0L
        var nativeNs = 0L
        val start = System.nanoTime()
        for (frame in clip.frames) {
            val update = session.accept(frame, accepted)
            accepted += frame.size
            assertEquals(accepted, update.acceptedSamples)
            events.addAll(update.transcripts)
            nativeNs += update.inferenceNanos
        }
        val tail = session.finish()
        val wallNs = System.nanoTime() - start
        events.addAll(tail.transcripts)
        nativeNs += tail.inferenceNanos
        assertEquals(accepted, tail.acceptedSamples)
        val finals = events.filter { it.isFinal }
        assertEquals(finals.size, finals.map { it.utteranceId }.distinct().size)
        val text = finals.joinToString(" ") { it.text.trim() }.trim()
        if (clip.id == "silence") {
            assertTrue("Residual speech after reset", events.all { it.text.isBlank() })
        } else {
            assertTrue("No final for ${clip.id}", text.isNotBlank())
            assertTrue("Invalid position on ${clip.id}", finals.all { it.audioEndSamples in 1..accepted })
        }
        return JSONObject().put("id", clip.id).put("text", text).put("ms", wallNs / 1e6)
            .put("native_ms", nativeNs / 1e6).put("finals", finals.size).put("partials", events.size - finals.size)
    }

    @Test fun replayVerifiedModels() {
        val args = InstrumentationRegistry.getArguments()
        val engine = args.getString("hearthI8mm").orEmpty()
        assumeTrue(engine.isNotEmpty())
        val pass = checkNotNull(args.getString("pass")).toInt()
        val variant = checkNotNull(args.getString("variant"))
        val token = checkNotNull(args.getString("token"))
        val expectI8mm = checkNotNull(args.getString("expectI8mm")).toBooleanStrict()
        require(pass in 1..6 && engine in setOf("cohere", "nemo") && variant in setOf("control", "auto"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        CommonJni.init(context)
        val power = checkNotNull(context.getSystemService(PowerManager::class.java))
        val root = File(context.filesDir, "i8mm-smoke")
        val dir = File(root, engine)
        val model = prepareModel(dir, engine)
        val clips = loadAudio(root)
        val runtime = if (variant == "auto") SpeechRuntime() else SpeechRuntime { Control }
        val options = SpeechOptions(sourceLanguage = "en", numThreads = if (engine == "cohere") 4 else null,
            rightContext = 3, maxUtteranceMs = 12_000, silenceMs = 600, silenceThresholdDb = -45f)
        val rows = JSONArray()
        runBlocking {
            val started = System.nanoTime()
            val session = runtime.open(dir, options)
            val loadMs = (System.nanoTime() - started) / 1e6
            try {
                assertEquals(model.profile, session.profile)
                assertEquals(session.executionInfo, expectI8mm, session.executionInfo.contains("I8MM"))
                // Warm up once per process, then time only the seven clips. Silence checks reset.
                val warm = replay(session, clips.first()).getString("text")
                assertTrue("Unexpected warm-up transcript", listOf("language", "portuguese", "needless")
                    .count { warm.contains(it, ignoreCase = true) } >= 2)
                replay(session, Clip("silence", List(50) { ShortArray(320) }))
                for (clip in if (pass % 2 == 1) clips else clips.reversed()) {
                    if (Build.VERSION.SDK_INT >= 29) {
                        check(power.currentThermalStatus < PowerManager.THERMAL_STATUS_SEVERE) { "Phone overheated" }
                    }
                    val row = replay(session, clip)
                    if (clip == clips.first()) assertEquals("Text after reset", warm, row.getString("text"))
                    val rowRss = File("/proc/self/status").useLines { lines ->
                        lines.firstOrNull { it.startsWith("VmHWM:") }?.substringAfter(':')?.trim()
                            ?.substringBefore(' ')?.toLongOrNull()
                    }
                    rows.put(row.put("engine", "$engine-$variant").put("platform", Build.MODEL)
                        .put("model_sha256", model.sha).put("execution", session.executionInfo)
                        .put("load_ms", loadMs).put("rss_kib", rowRss).put("run", pass).put("language", "en")
                        .put("protocol", "hearth-jni-cpu-${model.profile.id}-en-t${options.numThreads ?: "native"}-rc3-w12000-s600-db45-pcm20"))
                }
            } finally {
                session.close()
            }
            assertTrue(runCatching { session.reset() }.exceptionOrNull() is IllegalStateException)
        }
        File(root, "result.json").writeText(JSONObject().put("engine", engine).put("variant", variant)
            .put("token", token).put("rows", rows).toString())
    }
}
