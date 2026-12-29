package com.sal7one.transiber.caption

import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sal7one.common_jni.audio.PcmWave
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.speech.LiveSpeechProcessor
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.common_jni.speech.SpeechOptions
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.SpeechRuntime
import com.sal7one.common_jni.speech.SpeechSession
import com.sal7one.common_jni.speech.SpeechUpdate
import com.sal7one.common_jni.translation.Ct2Catalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Opt in with scripts/speech/overlay/multilingual_replay.py. Public FLEURS sentence 1746 only. */
@RunWith(AndroidJUnit4::class)
class OverlayMultilingualReplayTest : OverlayPcmReplay() {
    private val profile = SpeechProfile.NEMOTRON_3_5_ASR_0_6B
    private val file = "nemotron-3.5-asr-streaming-0.6b.q8_0.gguf"
    private val digest = "a5c435f294eea8f88ce68dd27b8c3bfea7f777cb2fbba04fcd30eaa555f429ae"
    private val clips = linkedMapOf(
        "en" to "925173d87c5e487be983a9fd9cbd78236a69d00c415a98d5eb2c68fd41b80fbb",
        "ru" to "4b873a4e86121e27af502f33a3d31215ac4bf8207688788c63f8e218b61a249e",
        "ar" to "629fa4fb61fec3096467c3caaf0cb22a1ecc9a0801da2f3864de762e262f0bd7",
        "es" to "67d0fa6a3600890f06cb0769bd710f7ab2f0b15ccc15494de140a1294805e378",
        "zh" to "6de6d3d2a93710769755bd9c4a29f34ee950eb7a1d25bc16d86d53ea71915436",
    )

    @Test fun fiveLanguages() {
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("overlayLanguages")
        assumeTrue(mode in setOf("auto", "fixed"))
        val token = checkNotNull(args.getString("token")).also { require(it.isNotBlank()) }
        val translatorId = args.getString("translatorModel")?.takeIf { it.isNotBlank() } ?: "ct2-small100-int8"
        val injectionMode = parseInjectionMode(args.getString("injectionMode"))
        val warmSteadyState = args.getString("warmSteadyState") == "true"
        require(!warmSteadyState || (mode == "auto" && injectionMode == INJECTION_PRODUCTION)) {
            "Warm batches require Auto and controller_start_production"
        }
        val context = replayContext()
        val root = context.filesDir
        val dir = if (injectionMode == INJECTION_PRODUCTION) {
            File(root, "speech-models/${profile.id}").also { linkOrCopyWeights(File(root, "nemotron"), it, file) }
        } else File(root, "nemotron")
        val entry = JSONObject().put("path", file).put("bytes", 741548352L).put("sha256", digest)
        File(dir, SpeechModelPackage.MANIFEST).writeText(JSONObject().put("schemaVersion", 1)
            .put("profile", profile.id).put("roles", JSONObject().put("model", file))
            .put("files", JSONArray().put(entry)).toString())
        val translator = checkNotNull(Ct2Catalog.find(translatorId)) { "Unknown CT2 translator: $translatorId" }
        val tuning = SpeechDeliveryPolicy.effective(profile, null)
        val options = SpeechOptions(maxUtteranceMs = tuning.maxUtteranceMs, silenceMs = tuning.silenceMs)
        val audio = clips.mapValues { (lang, sha) ->
            val wav = File(root, "pilot/fleurs-$lang-1746.wav")
            ModelIntegrity.inspect(wav, sha)
            PcmWave.decode(wav.readBytes()).also { check(it.sampleRate == 16_000) }.samples
        }
        val rows = JSONArray()
        val result = JSONObject().put("token", token).put("mode", mode).put("device", Build.MODEL)
            .put("model_sha256", digest).put("translator", translator.id)
            .put("translator_sha256", translator.files.single { it.name == "model.bin" }.sha256)
            .put("injection_mode", injectionMode).put("warm_steady_state", warmSteadyState)
            .put("window_ms", tuning.maxUtteranceMs).put("silence_ms", tuning.silenceMs).put("rows", rows)
        val runtime = SpeechRuntime()
        var firstColdOpenMs: Double? = null
        runBlocking {
            // In fixed mode every clip has a supported explicit (source, target), so missing finals fail.
            val allowUntranslated = mode == "auto"
            // Keep the English->Spanish row separate. Only the four Auto->English rows can share a session.
            val batches = if (warmSteadyState) audio.entries.groupBy { it.key == "en" }.values
                else audio.entries.map { listOf(it) }
            for (batch in batches) {
                val (first, pcm) = batch.first()
                val from = if (mode == "fixed") first else "auto"
                val to = if (first == "en") "es" else "en"
                for ((expected, _) in batch) check(translator.supports(expected, to)) {
                    "${translator.id} does not support $expected -> $to"
                }
                val config = CaptionOverlayConfig(
                    mode = CaptionMode.TRANSLATE, engine = CaptionEngineChoice.NEMOTRON,
                    modelId = profile.id, streamLanguage = from,
                    showPartial = true, target = TranslationTarget.of(to), display = CaptionDisplay.BOTH,
                    localTranslationEnabled = true, localTranslationModelId = translator.id,
                    textTranslationProviderId = "local", useSentenceContext = true,
                    saveCaptionHistory = true, speakCaptions = false,
                )
                val results = if (batch.size > 1) {
                    withContext(Dispatchers.Main.immediate) {
                        withTimeout(240_000L) {
                            playProductionBatch(context, batch.map { it.toPair() }, config, allowUntranslated).second
                        }
                    }
                } else if (injectionMode == INJECTION_PRODUCTION) {
                    withContext(Dispatchers.Main.immediate) {
                        withTimeout(60_000L) {
                            listOf(playProductionSingle(context, pcm, config, allowUntranslated))
                        }
                    }
                } else {
                    val openStart = SystemClock.elapsedRealtimeNanos()
                    val session = runtime.open(dir, options.copy(sourceLanguage = from))
                    val openMs = (SystemClock.elapsedRealtimeNanos() - openStart) / 1e6
                    val worker = LiveSpeechProcessor(session, maxQueuedSamples = 48_000)
                    withContext(Dispatchers.Main.immediate) {
                        withTimeout(45_000L) {
                            play(context, worker, pcm, config, allowUntranslated = allowUntranslated,
                                coldOpenMs = openMs, warmSteadyState = false, injectionMode = INJECTION_HISTORICAL)
                        }
                    }.put("execution", session.executionInfo).let { listOf(it) }
                }
                check(results.size == batch.size)
                for ((index, row) in results.withIndex()) {
                    val expected = batch[index].key
                    if (firstColdOpenMs == null) firstColdOpenMs = row.getDouble("cold_open_ms")
                    rows.put(row.put("id", "fleurs-$expected-1746").put("expected", expected)
                        .put("source_setting", from).put("target", to))
                }
            }
            if (mode == "auto") {
                val session = runtime.open(dir, options)
                try { result.put("continuous_asr", continuous(session, audio)) }
                finally { session.close() }
            }
        }
        result.put("cold_open_ms", firstColdOpenMs ?: JSONObject.NULL)
        File(root, "multilingual.json").writeText(result.toString())
    }

    /** Separate unpaced language-ID probe. No resets, source hints or target-language guidance. */
    private suspend fun continuous(session: SpeechSession, audio: Map<String, ShortArray>): JSONObject {
        val spans = JSONArray()
        val events = JSONArray()
        var offset = 0L
        fun collect(update: SpeechUpdate) {
            check(update.acceptedSamples == offset)
            for (event in update.transcripts) {
                events.put(JSONObject().put("language", event.sourceLanguage ?: JSONObject.NULL)
                    .put("final", event.isFinal).put("utterance", event.utteranceId)
                    .put("audio_end_ms", event.audioEndSamples / 16.0).put("source", event.text))
            }
        }
        for ((lang, pcm) in audio) {
            spans.put(JSONObject().put("expected", lang).put("start_ms", offset / 16.0)
                .put("end_ms", (offset + pcm.size) / 16.0))
            for (chunk in listOf(pcm, ShortArray(24_000))) {
                for (start in chunk.indices step 800) {
                    val frame = chunk.copyOfRange(start, minOf(chunk.size, start + 800))
                    val update = session.accept(frame, offset)
                    offset += frame.size
                    collect(update)
                }
            }
        }
        collect(session.finish())
        return JSONObject().put("clips", spans).put("events", events).put("silence_ms", 1500)
    }
}
