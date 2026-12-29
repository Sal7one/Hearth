package com.sal7one.transiber.caption

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.audio.PcmWave
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.speech.LiveSpeechProcessor
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.common_jni.speech.SpeechOptions
import com.sal7one.common_jni.speech.SpeechProcessorState
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.SpeechRuntime
import com.sal7one.common_jni.speech.SpeechTranscript
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Opt-in, playback-free replay. Measures recognition events available to the overlay, before drawing. */
@RunWith(AndroidJUnit4::class)
class OverlayParakeetReplayTest {
    private val profile = SpeechProfile.PARAKEET_110M
    private val model = checkNotNull(GgufSpeechCatalog.find(profile.id))

    @Test fun compareCaptionTiming() {
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("overlayTiming").orEmpty()
        assumeTrue(mode.isNotEmpty())
        val token = checkNotNull(args.getString("token"))
        val paced = checkNotNull(args.getString("paced")).toBooleanStrict()
        val pass = checkNotNull(args.getString("pass")).toInt().also { require(it in 1..5) }
        val manual = when (mode) {
            "eager" -> SpeechTuning.EAGER
            "responsive" -> SpeechTuning.RESPONSIVE
            "standard" -> SpeechTuning.STANDARD
            "patient" -> SpeechTuning.PATIENT
            "auto", "control" -> null
            else -> error("Unknown timing")
        }
        val tuning = SpeechDeliveryPolicy.effective(profile, manual)
        // Legacy presets and the same-window control deliberately disable drafts.
        val drafts = mode == "auto" && SpeechDeliveryPolicy.output(profile, tuning) == SpeechDeliveryOutput.PREVIEWS
        val options = SpeechOptions(sourceLanguage = "en", maxUtteranceMs = tuning.maxUtteranceMs,
            silenceMs = tuning.silenceMs, parakeetDrafts = drafts)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.sal7one.transiber.debug")
        CommonJni.init(context)
        val root = File(context.filesDir, "overlay-replay")
        val dir = File(root, "model")
        val entry = JSONObject().put("path", model.filename).put("bytes", model.bytes).put("sha256", model.sha256)
        File(dir, SpeechModelPackage.MANIFEST).writeText(JSONObject().put("schemaVersion", 1)
            .put("profile", model.id).put("roles", JSONObject().put("model", model.filename))
            .put("files", JSONArray().put(entry)).toString())
        val manifest = File(root, "manifest.tsv")
        ModelIntegrity.inspect(manifest, "48cc60ca274bbbdb55302aa17622b785bb129dd3c47306c9bb44220ca3f5bf5d")
        val clips = manifest.readLines().drop(1).let { if (pass % 2 == 0) it.reversed() else it }
        val rows = JSONArray()
        val runtime = SpeechRuntime()
        runBlocking {
            for (line in clips) {
                val fields = line.split('\t')
                val id = fields.first()
                val wav = File(root, "wavs/$id.wav")
                ModelIntegrity.inspect(wav, fields.last())
                val audio = PcmWave.decode(wav.readBytes())
                check(audio.sampleRate == 16_000 && audio.samples.size == fields[2].toInt() * 16)
                val start = System.nanoTime()
                val session = runtime.open(dir, options)
                val loadMs = (System.nanoTime() - start) / 1e6
                val processor = LiveSpeechProcessor(session, maxQueuedSamples = 48_000)
                val row = try {
                    check(session.profile == profile)
                    withContext(Dispatchers.Main.immediate) {
                        withTimeout(60_000) { replay(processor, audio.samples, paced) }
                    }
                } finally {
                    processor.close()
                }
                rows.put(row.put("id", id).put("engine", mode).put("platform", Build.MODEL)
                    .put("model_sha256", model.sha256).put("execution", session.executionInfo)
                    .put("window_ms", tuning.maxUtteranceMs).put("silence_ms", tuning.silenceMs)
                    .put("drafts", drafts).put("paced", paced).put("run", pass).put("load_ms", loadMs))
            }
        }
        check(rows.length() == 7)
        File(root, "result.json").writeText(JSONObject().put("token", token).put("rows", rows).toString())
    }

    private suspend fun replay(worker: LiveSpeechProcessor, pcm: ShortArray, paced: Boolean): JSONObject {
        val events = JSONArray()
        val finals = linkedMapOf<Long, SpeechTranscript>()
        var draft: SpeechTranscript? = null
        val start = System.nanoTime()
        var offset = 0
        var closed = false
        while (true) {
            val snapshot = worker.snapshot()
            val elapsed = (System.nanoTime() - start) / 1e6
            fun observe(event: SpeechTranscript) {
                check(event.audioEndSamples in 1..snapshot.processedSamples)
                check(event.utteranceId !in finals) { "Duplicate final or late draft" }
                if (event.isFinal) {
                    check(event.audioEndSamples > (finals.values.lastOrNull()?.audioEndSamples ?: 0L))
                    finals[event.utteranceId] = event
                }
                if (event.text.isNotBlank()) events.put(JSONObject().put("at_ms", elapsed)
                    .put("audio_ms", event.audioEndSamples / 16.0).put("utterance", event.utteranceId)
                    .put("final", event.isFinal).put("text", event.text))
            }
            snapshot.finals.forEach(::observe)
            snapshot.partial?.takeIf { it != draft }?.let(::observe)
            draft = snapshot.partial
            when (val state = snapshot.state) {
                is SpeechProcessorState.Failed -> throw state.error
                SpeechProcessorState.Closed -> error("Stream aborted")
                SpeechProcessorState.Finished -> {
                    check(snapshot.processedSamples == pcm.size.toLong() && snapshot.pendingSamples == 0)
                    val text = finals.values.joinToString(" ") { it.text.trim() }.trim()
                    check(text.isNotEmpty()) { "Missing final caption" }
                    return JSONObject().put("text", text).put("events", events).put("elapsed_ms", elapsed)
                        .put("inference_ms", snapshot.inferenceNanos / 1e6)
                }
                SpeechProcessorState.Running -> Unit
            }
            if (offset == pcm.size) {
                if (!closed) { worker.finish(); closed = true }
                worker.awaitChange(snapshot.revision)
                continue
            }
            // Match CaptionCaptureService's 50 ms reads. The last frame can be short.
            val end = minOf(offset + 800, pcm.size)
            val untilRead = end / 16.0 - elapsed
            if (paced && untilRead > 0) {
                withTimeoutOrNull(kotlin.math.ceil(untilRead).toLong()) { worker.awaitChange(snapshot.revision) }
            } else if (!paced && snapshot.pendingSamples >= 1_600) {
                // At most two reads ahead so the queue's overload guard can still allow drafts.
                // Fast-mode wall times are never live latencies.
                delay(1)
            } else {
                check(worker.tryAccept(pcm.copyOfRange(offset, end))) { "Speech queue rejected input at $offset" }
                offset = end
            }
        }
    }
}
