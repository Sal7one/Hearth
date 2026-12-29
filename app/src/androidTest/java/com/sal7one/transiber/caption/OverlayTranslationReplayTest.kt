package com.sal7one.transiber.caption

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.audio.PcmWave
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.speech.LiveSpeechProcessor
import com.sal7one.common_jni.speech.SpeechModelPackage
import com.sal7one.common_jni.speech.SpeechOptions
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.SpeechRuntime
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.transiber.byok.CloudConfigStore
import com.sal7one.transiber.caption.history.CaptionHistoryRecorder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Opt in with -e overlayTranslation true -e token UNIQUE [-e pass 2].
 * Copy the four official CT2 files to files/overlay-replay/ct2-models/ct2-small100-int8/
 * in the debug app. Each run opens the pinned translator through normal overlay code.
 * Inputs are simulated ASR finals. Times end at controller publication, before drawing.
 */
@RunWith(AndroidJUnit4::class)
class OverlayTranslationReplayTest : OverlayPcmReplay() {
    private val phrases = listOf(
        listOf("Can you give me", "a hand?"),
        listOf("I left my", "keys on the", "kitchen table."),
        listOf("Please turn off the", "light."),
        listOf("I need to", "book a", "table for two."),
    )
    private val model = "ct2-small100-int8"
    private val cadenceMs = 900L

    @Test fun compareSentenceContext() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("overlayTranslation") == "true")
        val token = checkNotNull(args.getString("token")).also { require(it.isNotBlank()) }
        val pass = (args.getString("pass") ?: "1").toInt().also { require(it in 1..6) }
        val context = replayContext()
        val root = context.filesDir
        val spec = checkNotNull(Ct2Catalog.find(model))
        check(spec.supports("en", "es"))
        val order = listOf(false, true).let { if (pass % 2 == 0) it.reversed() else it }
        val runs = JSONArray()
        runBlocking {
            for (enabled in order) withContext(Dispatchers.Main.immediate) {
                runs.put(withTimeout(60_000L) { replay(context, enabled) })
            }
        }
        File(root, "translation.json").writeText(JSONObject()
            .put("token", token).put("pass", pass).put("device", Build.MODEL)
            .put("model", spec.id).put("model_sha256", spec.files.single { it.name == "model.bin" }.sha256)
            .put("source", "en").put("target", "es").put("cadence_ms", cadenceMs)
            .put("runs", runs).toString())
    }

    private fun config(enabled: Boolean) = CaptionOverlayConfig(
            mode = CaptionMode.TRANSLATE, engine = CaptionEngineChoice.PARAKEET, streamLanguage = "en",
            target = TranslationTarget.of("es"), display = CaptionDisplay.BOTH, localTranslationEnabled = true,
            localTranslationModelId = model, textTranslationProviderId = "local",
            useSentenceContext = enabled, saveCaptionHistory = true, speakCaptions = false,
        )

    /** Real 50 ms PCM reads and both model runtimes. No microphone, network, or rendered frames. */
    @Test fun combinedOverlay() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("overlayCombined") == "true")
        val token = checkNotNull(args.getString("token")).also { require(it.isNotBlank()) }
        val context = replayContext()
        val root = context.filesDir
        val profile = SpeechProfile.PARAKEET_110M
        val weights = checkNotNull(GgufSpeechCatalog.find(profile.id))
        val translationModel = checkNotNull(Ct2Catalog.find(model))
        val dir = File(root, "model")
        val entry = JSONObject().put("path", weights.filename).put("bytes", weights.bytes).put("sha256", weights.sha256)
        File(dir, SpeechModelPackage.MANIFEST).writeText(JSONObject().put("schemaVersion", 1)
            .put("profile", weights.id).put("roles", JSONObject().put("model", weights.filename))
            .put("files", JSONArray().put(entry)).toString())
        val manifest = File(root, "manifest.tsv")
        ModelIntegrity.inspect(manifest, "48cc60ca274bbbdb55302aa17622b785bb129dd3c47306c9bb44220ca3f5bf5d")
        val tuning = SpeechDeliveryPolicy.effective(profile, null)
        val drafts = SpeechDeliveryPolicy.output(profile, tuning) == SpeechDeliveryOutput.PREVIEWS
        val options = SpeechOptions(sourceLanguage = "en", maxUtteranceMs = tuning.maxUtteranceMs,
            silenceMs = tuning.silenceMs, parakeetDrafts = drafts)
        val rows = JSONArray()
        val runtime = SpeechRuntime()
        runBlocking {
            for (line in manifest.readLines().drop(1)) {
                val fields = line.split('\t')
                val wav = File(root, "wavs/${fields.first()}.wav")
                ModelIntegrity.inspect(wav, fields.last())
                val audio = PcmWave.decode(wav.readBytes())
                check(audio.sampleRate == 16_000 && audio.samples.size == fields[2].toInt() * 16)
                val session = runtime.open(dir, options)
                val worker = LiveSpeechProcessor(session, maxQueuedSamples = 48_000)
                val result = withContext(Dispatchers.Main.immediate) {
                    withTimeout(45_000L) { play(context, worker, audio.samples, config(true)) }
                }
                rows.put(result.put("id", fields.first()).put("execution", session.executionInfo))
            }
        }
        check(rows.length() == 7)
        File(root, "combined.json").writeText(JSONObject().put("token", token).put("device", Build.MODEL)
            .put("model_sha256", weights.sha256).put("translator", model).put("context", true)
            .put("translator_sha256", translationModel.files.single { it.name == "model.bin" }.sha256)
            .put("window_ms", tuning.maxUtteranceMs).put("silence_ms", tuning.silenceMs)
            .put("drafts", drafts).put("rows", rows).toString())
    }

    private suspend fun replay(context: Context, enabled: Boolean): JSONObject = coroutineScope {
        val controller = CaptionEngineController(context)
        val config = config(enabled)
        // Observe actual final commits independently of previews, entirely in memory.
        val commits = linkedMapOf<Long, String>()
        val recorder = CaptionHistoryRecorder(this, { item, valid ->
            val line = item.line
            if (valid() && line.translation.isNotBlank()) {
                check(line.translationLanguage == "es")
                check(commits.put(line.id, line.translation) == null) { "Duplicate target commit" }
            }
        }, controller::reportHistoryError)
        controller.historyRecorder = recorder
        recorder.setEnabled(true)
        val clock = SystemClock.elapsedRealtimeNanos()
        fun ms() = (SystemClock.elapsedRealtimeNanos() - clock) / 1e6
        val inputs = JSONArray()
        val translations = JSONArray()
        val seen = mutableMapOf<Long, String>()
        val revisions = mutableMapOf<Long, Int>()
        val lastInput = mutableMapOf<Long, Double>()
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.state.collect { state ->
                check(state.translationNotice == null) { state.translationNotice.orEmpty() }
                check(state.historyError == null) { state.historyError.orEmpty() }
                for (line in state.history) {
                    val target = line.translation ?: continue
                    val start = lastInput[line.id] ?: continue
                    if (seen.put(line.id, target) == target) continue
                    val now = ms()
                    val revision = (revisions[line.id] ?: 0) + 1
                    revisions[line.id] = revision
                    translations.put(JSONObject().put("id", line.id).put("revision", revision)
                        .put("at_ms", now).put("after_input_ms", now - start)
                        .put("source", line.original).put("translation", target))
                }
            }
        }
        try {
            val promote = controller.javaClass.declaredMethods.single {
                it.name == "promoteFinal" && it.parameterCount == 4
            }.apply { isAccessible = true }
            val openedAt = ms()
            controller.configure(config)
            promote.invoke(controller, "Good morning.", "en", null, 16_000L)
            while (commits.isEmpty()) delay(5)
            val warmupMs = ms() - openedAt
            val warmupId = commits.keys.single()
            val expected = if (enabled) phrases.map { it.joinToString(" ") } else phrases.flatten()
            // Inject the next final on a fixed cadence even if a previous translation is busy.
            for ((index, part) in phrases.flatten().withIndex()) {
                val before = ms()
                val end = 16_000L + (index + 1) * cadenceMs * 16L
                promote.invoke(controller, part, "en", null, end)
                val row = controller.state.value.history.last()
                val ccMs = ms() - before
                check(CaptionPresentation.line(row, config).original?.endsWith(part) == true)
                lastInput[row.id] = before
                inputs.put(JSONObject().put("id", row.id).put("input", part)
                    .put("at_ms", before).put("cc_ms", ccMs).put("source", row.original))
                if (index + 1 < phrases.sumOf { it.size }) delay(cadenceMs)
            }
            val rows = controller.state.value.history.filter { it.id != warmupId }
            check(rows.map { it.original } == expected) { "Unexpected source boundaries: $rows" }
            while (commits.size < expected.size + 1 || seen.size < expected.size) delay(5)
            val finals = JSONArray()
            for (line in controller.state.value.history.filter { it.id != warmupId }) {
                val translated = checkNotNull(commits[line.id])
                check(translated.isNotBlank() && translated == line.translation && translated == seen[line.id])
                finals.put(JSONObject().put("id", line.id).put("source", line.original)
                    .put("translation", translated).put("revisions", revisions[line.id]))
            }
            check(commits.keys.drop(1) == rows.map { it.id })
            JSONObject().put("context", enabled).put("open_and_warmup_ms", warmupMs)
                .put("inputs", inputs).put("translations", translations).put("finals", finals)
        } finally {
            observer.cancel()
            controller.shutdown()
            recorder.close()
            controller.awaitReleased()
        }
    }
}

/** Shared by isolated FOSS Debug instrumented replays. Never accesses the normal user profile. */
abstract class OverlayPcmReplay {
    protected fun replayContext(): Context {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(app.packageName == "com.sal7one.transiber.debug")
        CommonJni.init(app)
        val root = File(app.filesDir, "overlay-replay")
        return object : ContextWrapper(app) {
            override fun getFilesDir() = root
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("overlay-replay-$name", mode)
        }
    }

    private fun CaptionEngineController.field(name: String, value: Any) {
        javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
    }

    internal fun CaptionEngineController.configure(config: CaptionOverlayConfig) {
        field("currentConfig", config)
        field("resolvedSpokenLanguage", config.streamLanguage)
        field("activeRoute", captionTranslationRoute(config, CloudConfigStore.SttMode.BATCH))
        @Suppress("UNCHECKED_CAST")
        val stateFlow = javaClass.getDeclaredField("_state").apply { isAccessible = true }
            .get(this) as MutableStateFlow<CaptionEngineController.State>
        stateFlow.value = state.value.copy(status = CaptionEngineController.Status.RUNNING)
        configureLocalTranslation(config)
    }

    internal suspend fun play(
        context: Context, worker: LiveSpeechProcessor, pcm: ShortArray, config: CaptionOverlayConfig,
        allowUntranslated: Boolean = false,
    ): JSONObject = coroutineScope {
        val controller = CaptionEngineController(context)
        controller.field("localSpeech", worker)
        val committed = linkedMapOf<Long, String>()
        val originals = linkedMapOf<Long, String>()
        val languages = linkedMapOf<Long, String?>()
        val notices = linkedSetOf<String>()
        val recorder = CaptionHistoryRecorder(this, { write, valid ->
            val line = write.line
            check(valid() && controller.state.value.history.any { it.id == line.id }) { "Saved a draft" }
            if (line.original.isNotBlank()) {
                originals[line.id] = line.original
                languages[line.id] = line.sourceLanguage
            }
            if (line.translation.isNotBlank()) check(committed.put(line.id, line.translation) == null)
        }, controller::reportHistoryError)
        controller.historyRecorder = recorder
        recorder.setEnabled(true)
        val events = JSONArray()
        var firstSource: Double? = null
        var firstTarget: Double? = null
        var finalSource = 0.0
        var finalTarget = 0.0
        var lastSource = ""
        var lastTarget = ""
        var lastHistory = emptyList<CaptionLine>()
        var start = SystemClock.elapsedRealtimeNanos()
        fun ms() = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.state.collect { state ->
                if (allowUntranslated) state.translationNotice?.let { notices += it }
                val failure = state.error ?: state.historyError ?: state.translationNotice?.takeUnless { allowUntranslated }
                check(failure == null) { failure.orEmpty() }
                val now = ms()
                val draft = CaptionPresentation.partial(CaptionReading.snapshot(state, true), config)
                fun record(source: String, target: String, settled: Boolean, id: Long,
                           language: String?, preview: String? = null) {
                    if (source.isNotBlank() && firstSource == null) firstSource = now
                    if ((target.isNotBlank() || !preview.isNullOrBlank()) && firstTarget == null) firstTarget = now
                    events.put(JSONObject().put("at_ms", now).put("line", id).put("settled_source", settled)
                        .put("source", source).put("translation", target)
                        .put("language", language ?: JSONObject.NULL).put("preview_translation", preview))
                }
                if (state.history != lastHistory) {
                    for (line in state.history) {
                        val old = lastHistory.firstOrNull { it.id == line.id }
                        if (line == old) continue
                        if (old?.original != line.original) finalSource = now
                        if (line.translation != null && line.translation != old?.translation) finalTarget = now
                        record(line.original, line.translation.orEmpty(), true, line.id,
                            line.sourceLanguage, line.previewTranslation)
                    }
                    lastHistory = state.history
                }
                if (draft.original.orEmpty() != lastSource || draft.translation.orEmpty() != lastTarget) {
                    lastSource = draft.original.orEmpty()
                    lastTarget = draft.translation.orEmpty()
                    if (!draft.empty) record(lastSource, lastTarget, false, -1L, state.partialLanguage)
                }
            }
        }
        try {
            controller.configure(config)
            controller.javaClass.getDeclaredMethod("startPolling").apply { isAccessible = true }.invoke(controller)
            start = SystemClock.elapsedRealtimeNanos()
            var offset = 0
            while (offset < pcm.size) {
                val end = minOf(offset + 800, pcm.size)
                val wait = kotlin.math.ceil(end / 16.0 - ms()).toLong()
                if (wait > 0) delay(wait)
                controller.pushAudio(pcm.copyOfRange(offset, end), end - offset)
                offset = end
            }
            val audioEnd = ms()
            val drained = CompletableDeferred<Unit>()
            controller.stop { drained.complete(Unit) }
            drained.await()
            recorder.close()
            recorder.job.join()
            val history = controller.state.value.history
            check(history.size == originals.size)
            if (!allowUntranslated) check(history.isNotEmpty() && history.size == committed.size)
            for (line in history) {
                if (!allowUntranslated) check(!line.translation.isNullOrBlank())
                check(line.translation == committed[line.id])
                check(line.original == originals[line.id])
            }
            if (!allowUntranslated) check(finalSource > 0 && finalTarget > 0)
            JSONObject().put("audio_ms", pcm.size / 16.0).put("last_input_ms", audioEnd)
                .put("first_source_ms", firstSource ?: JSONObject.NULL).put("first_target_ms", firstTarget ?: JSONObject.NULL)
                .put("notices", JSONArray(notices.toList()))
                .put("history", JSONArray(history.map { line ->
                    JSONObject().put("id", line.id).put("language", languages[line.id] ?: JSONObject.NULL)
                        .put("source", originals[line.id]).put("translation", committed[line.id] ?: JSONObject.NULL)
                }))
                .put("final_source_ms", finalSource).put("final_target_ms", finalTarget)
                .put("source", history.joinToString(" ") { it.original })
                .put("translation", history.joinToString(" ") { it.translation.orEmpty() })
                .put("events", events)
        } finally {
            observer.cancel()
            controller.shutdown()
            recorder.close()
            controller.awaitReleased()
        }
    }
}
