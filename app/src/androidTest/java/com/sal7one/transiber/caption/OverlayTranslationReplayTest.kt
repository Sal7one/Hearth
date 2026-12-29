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
 * Opt in with -e overlayTranslation true -e token UNIQUE [-e pass 2] [-e translatorModel ID].
 * Copy the official CT2 files to files/overlay-replay/ct2-models/<modelId>/ in the debug app.
 * Inputs are simulated ASR finals or paced PCM. Times end at controller publication, before drawing.
 */
@RunWith(AndroidJUnit4::class)
class OverlayTranslationReplayTest : OverlayPcmReplay() {
    private val phrases = listOf(
        listOf("Can you give me", "a hand?"),
        listOf("I left my", "keys on the", "kitchen table."),
        listOf("Please turn off the", "light."),
        listOf("I need to", "book a", "table for two."),
    )
    private val cadenceMs = 900L

    @Test fun compareSentenceContext() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("overlayTranslation") == "true")
        val token = checkNotNull(args.getString("token")).also { require(it.isNotBlank()) }
        val pass = (args.getString("pass") ?: "1").toInt().also { require(it in 1..6) }
        val modelId = args.getString("translatorModel")?.takeIf { it.isNotBlank() } ?: "ct2-small100-int8"
        val context = replayContext()
        val root = context.filesDir
        val spec = checkNotNull(Ct2Catalog.find(modelId)) { "Unknown CT2 translator: $modelId" }
        val targetLang = if (spec.supports("en", "es")) "es" else spec.targets.first { spec.supports("en", it) }
        val order = listOf(false, true).let { if (pass % 2 == 0) it.reversed() else it }
        val runs = JSONArray()
        runBlocking {
            for (enabled in order) withContext(Dispatchers.Main.immediate) {
                runs.put(withTimeout(60_000L) { replay(context, enabled, modelId, targetLang) })
            }
        }
        File(root, "translation.json").writeText(JSONObject()
            .put("token", token).put("pass", pass).put("device", Build.MODEL)
            .put("model", spec.id).put("model_sha256", spec.files.single { it.name == "model.bin" }.sha256)
            .put("source", "en").put("target", targetLang).put("cadence_ms", cadenceMs)
            .put("injection_mode", "simulated_finals")
            .put("runs", runs).toString())
    }

    private fun config(enabled: Boolean, modelId: String, targetLang: String = "es", speechModelId: String = "") =
        CaptionOverlayConfig(
            mode = CaptionMode.TRANSLATE, engine = CaptionEngineChoice.PARAKEET, modelId = speechModelId,
            streamLanguage = "en", target = TranslationTarget.of(targetLang), display = CaptionDisplay.BOTH,
            localTranslationEnabled = true, localTranslationModelId = modelId, textTranslationProviderId = "local",
            useSentenceContext = enabled, saveCaptionHistory = true, speakCaptions = false,
        )

    /** Real 50 ms PCM reads and both model runtimes. Supports historical injected PCM and production start(). */
    @Test fun combinedOverlay() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("overlayCombined") == "true")
        val token = checkNotNull(args.getString("token")).also { require(it.isNotBlank()) }
        val modelId = args.getString("translatorModel")?.takeIf { it.isNotBlank() } ?: "ct2-small100-int8"
        val injectionMode = parseInjectionMode(args.getString("injectionMode"))
        val warmSteadyState = args.getString("warmSteadyState") == "true"
        require(!warmSteadyState || injectionMode == INJECTION_PRODUCTION) {
            "Warm batches require controller_start_production"
        }
        val context = replayContext()
        val root = context.filesDir
        val profile = SpeechProfile.PARAKEET_110M
        val weights = checkNotNull(GgufSpeechCatalog.find(profile.id))
        val translationModel = checkNotNull(Ct2Catalog.find(modelId)) { "Unknown CT2 translator: $modelId" }
        val targetLang = if (translationModel.supports("en", "es")) "es"
        else translationModel.targets.first { translationModel.supports("en", it) }
        val dir = if (injectionMode == INJECTION_PRODUCTION) {
            File(root, "speech-models/${profile.id}").also { linkOrCopyWeights(File(root, "model"), it, weights.filename) }
        } else File(root, "model")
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
        val clipRows = manifest.readLines().drop(1).map { line ->
            val fields = line.split('\t')
            val wav = File(root, "wavs/${fields.first()}.wav")
            ModelIntegrity.inspect(wav, fields.last())
            val audio = PcmWave.decode(wav.readBytes())
            check(audio.sampleRate == 16_000 && audio.samples.size == fields[2].toInt() * 16)
            fields.first() to audio.samples
        }
        var topColdOpenMs: Double? = null
        runBlocking {
            val replayConfig = config(true, modelId, targetLang, speechModelId = profile.id)
            if (warmSteadyState && injectionMode == INJECTION_PRODUCTION) {
                val results = withContext(Dispatchers.Main.immediate) {
                    withTimeout(240_000L) { playProductionBatch(context, clipRows, replayConfig) }
                }
                topColdOpenMs = results.first.coldOpenMs
                results.second.forEach { rows.put(it) }
            } else {
                for ((index, clip) in clipRows.withIndex()) {
                    val (clipId, samples) = clip
                    val result = if (injectionMode == INJECTION_PRODUCTION) {
                        withContext(Dispatchers.Main.immediate) {
                            withTimeout(60_000L) {
                                playProductionSingle(context, samples, replayConfig)
                            }
                        }
                    } else {
                        val openStart = SystemClock.elapsedRealtimeNanos()
                        val session = runtime.open(dir, options)
                        val openMs = (SystemClock.elapsedRealtimeNanos() - openStart) / 1e6
                        val worker = LiveSpeechProcessor(session, maxQueuedSamples = 48_000)
                        withContext(Dispatchers.Main.immediate) {
                            withTimeout(45_000L) {
                                play(context, worker, samples, replayConfig,
                                    coldOpenMs = openMs, warmSteadyState = false,
                                    injectionMode = INJECTION_HISTORICAL)
                            }
                        }.put("execution", session.executionInfo)
                    }
                    if (index == 0) topColdOpenMs = result.optDouble("cold_open_ms", 0.0)
                    rows.put(result.put("id", clipId))
                }
            }
        }
        check(rows.length() == 7)
        File(root, "combined.json").writeText(JSONObject().put("token", token).put("device", Build.MODEL)
            .put("model_sha256", weights.sha256).put("translator", modelId).put("context", true)
            .put("translator_sha256", translationModel.files.single { it.name == "model.bin" }.sha256)
            .put("source", "en").put("target", targetLang)
            .put("injection_mode", injectionMode)
            .put("cold_open_ms", topColdOpenMs ?: JSONObject.NULL)
            .put("warm_steady_state", warmSteadyState)
            .put("window_ms", tuning.maxUtteranceMs).put("silence_ms", tuning.silenceMs)
            .put("drafts", drafts).put("rows", rows).toString())
    }

    private suspend fun replay(
        context: Context, enabled: Boolean, modelId: String, targetLang: String,
    ): JSONObject = coroutineScope {
        val controller = CaptionEngineController(context)
        val config = config(enabled, modelId, targetLang)
        // Observe actual final commits independently of previews, entirely in memory.
        val commits = linkedMapOf<Long, String>()
        val recorder = CaptionHistoryRecorder(this, { item, valid ->
            val line = item.line
            if (valid() && line.translation.isNotBlank()) {
                check(line.translationLanguage == targetLang)
                check(commits.put(line.id, line.translation) == null) { "Duplicate target commit" }
            }
        }, controller::reportHistoryError)
        controller.historyRecorder = recorder
        recorder.setEnabled(true)
        val clock = SystemClock.elapsedRealtimeNanos()
        fun ms() = (SystemClock.elapsedRealtimeNanos() - clock) / 1e6
        val inputs = JSONArray()
        val translations = JSONArray()
        val stageEvents = JSONArray()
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
                    val metrics = parseTranslationMetrics(state.localTranslationMetrics)
                    stageEvents.put(JSONObject().put("stage", "settlement")
                        .put("at_ms", now).put("settled_at_ms", now)
                        .put("final_source", line.original).put("final_translation", target)
                        .put("queue_wait_ms", metrics.first ?: JSONObject.NULL)
                        .put("inference_ms", metrics.second ?: JSONObject.NULL))
                }
            }
        }
        try {
            val promote = controller.javaClass.declaredMethods.single {
                it.name == "promoteFinal" && it.parameterCount == 4
            }.apply { isAccessible = true }
            val openedAt = ms()
            controller.configure(config)
            val configuredMs = ms() - openedAt
            val warmupStart = ms()
            promote.invoke(controller, "Good morning.", "en", null, 16_000L)
            while (commits.isEmpty()) delay(5)
            val warmupMs = ms() - warmupStart
            val openAndWarmupMs = ms() - openedAt
            val warmupId = commits.keys.single()
            val expected = if (enabled) phrases.map { it.joinToString(" ") } else phrases.flatten()
            // Inject the next final on a fixed cadence even if a previous translation is busy.
            for ((index, part) in phrases.flatten().withIndex()) {
                val before = ms()
                val end = 16_000L + (index + 1) * cadenceMs * 16L
                stageEvents.put(JSONObject().put("stage", "source_event")
                    .put("at_ms", before).put("audio_ms", end / 16.0).put("text", part).put("final", true))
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
                val translated = checkNotNull(commits[line.id]) { "Missing supported final translation for line ${line.id}" }
                check(translated.isNotBlank() && translated == line.translation && translated == seen[line.id])
                finals.put(JSONObject().put("id", line.id).put("source", line.original)
                    .put("translation", translated).put("revisions", revisions[line.id]))
            }
            check(commits.keys.drop(1) == rows.map { it.id })
            JSONObject().put("context", enabled)
                .put("configure_ms", configuredMs).put("warmup_ms", warmupMs)
                .put("open_and_warmup_ms", openAndWarmupMs).put("warm_steady_state", true)
                .put("inputs", inputs).put("translations", translations)
                .put("finals", finals).put("stage_events", stageEvents)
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
    companion object {
        internal const val INJECTION_HISTORICAL = "injected_pcm_historical"
        internal const val INJECTION_PRODUCTION = "controller_start_production"
    }

    protected fun parseInjectionMode(raw: String?): String = when (raw) {
        null, "", INJECTION_HISTORICAL -> INJECTION_HISTORICAL
        INJECTION_PRODUCTION -> INJECTION_PRODUCTION
        else -> error("Unknown injectionMode: $raw")
    }

    protected fun linkOrCopyWeights(sourceDir: File, targetDir: File, filename: String) {
        targetDir.mkdirs()
        val src = File(sourceDir, filename)
        val dst = File(targetDir, filename)
        // ModelIntegrity rejects symlinks. Re-link each run so re-staging also replaces a same-size file.
        java.nio.file.Files.deleteIfExists(dst.toPath())
        runCatching { java.nio.file.Files.createLink(dst.toPath(), src.toPath()) }
            .onFailure { src.copyTo(dst) }
    }

    internal fun parseTranslationMetrics(metrics: String?): Pair<Double?, Double?> {
        if (metrics.isNullOrBlank()) return null to null
        val queue = Regex("""queue\s+(\d+(?:\.\d+)?)\s*ms""").find(metrics)?.groupValues?.get(1)?.toDoubleOrNull()
        val infer = Regex("""infer\s+(\d+(?:\.\d+)?)\s*ms""").find(metrics)?.groupValues?.get(1)?.toDoubleOrNull()
        return queue to infer
    }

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

    internal data class ProductionBatchHeader(val coldOpenMs: Double)

    internal suspend fun playProductionSingle(
        context: Context, pcm: ShortArray, config: CaptionOverlayConfig,
        allowUntranslated: Boolean = false,
    ): JSONObject = coroutineScope {
        val controller = CaptionEngineController(context)
        try {
            val started = CompletableDeferred<Boolean>()
            val openStart = SystemClock.elapsedRealtimeNanos()
            controller.start(config) { ok -> started.complete(ok) }
            check(started.await()) { controller.state.value.error ?: "Production controller.start() failed" }
            val coldOpenMs = (SystemClock.elapsedRealtimeNanos() - openStart) / 1e6
            driveLoadedController(controller, pcm, config, allowUntranslated,
                coldOpenMs = coldOpenMs, warmSteadyState = false, injectionMode = INJECTION_PRODUCTION)
        } finally {
            controller.shutdown()
            controller.awaitReleased()
        }
    }

    internal suspend fun playProductionBatch(
        context: Context, clips: List<Pair<String, ShortArray>>, config: CaptionOverlayConfig,
        allowUntranslated: Boolean = false,
    ): Pair<ProductionBatchHeader, List<JSONObject>> = coroutineScope {
        val controller = CaptionEngineController(context)
        val results = mutableListOf<JSONObject>()
        try {
            val started = CompletableDeferred<Boolean>()
            val openStart = SystemClock.elapsedRealtimeNanos()
            controller.start(config) { ok -> started.complete(ok) }
            check(started.await()) { controller.state.value.error ?: "Production controller.start() failed" }
            val coldOpenMs = (SystemClock.elapsedRealtimeNanos() - openStart) / 1e6
            for ((index, clip) in clips.withIndex()) {
                val (clipId, pcm) = clip
                if (index > 0) {
                    controller.clearTranscript()
                    while (controller.state.value.status == CaptionEngineController.Status.LOADING_MODEL) delay(10)
                }
                val isLast = index == clips.lastIndex
                val row = driveLoadedController(
                    controller, pcm, config, allowUntranslated,
                    coldOpenMs = if (index == 0) coldOpenMs else 0.0,
                    warmSteadyState = index > 0,
                    injectionMode = INJECTION_PRODUCTION,
                    drainWithStop = isLast,
                ).put("id", clipId)
                results += row
            }
            ProductionBatchHeader(coldOpenMs) to results
        } finally {
            controller.shutdown()
            controller.awaitReleased()
        }
    }

    private suspend fun driveLoadedController(
        controller: CaptionEngineController, pcm: ShortArray, config: CaptionOverlayConfig,
        allowUntranslated: Boolean, coldOpenMs: Double, warmSteadyState: Boolean,
        injectionMode: String, drainWithStop: Boolean = true,
    ): JSONObject = coroutineScope {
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
        val stageEvents = JSONArray()
        var firstSource: Double? = null
        var firstTarget: Double? = null
        var finalSource = 0.0
        var finalTarget = 0.0
        var lastSource = ""
        var lastTarget = ""
        var lastHistory = emptyList<CaptionLine>()
        var lastAudioMs = 0.0
        val start = SystemClock.elapsedRealtimeNanos()
        fun ms() = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
        // The sampler, bridge delivery to UI and state collector all run on Main.
        // Attach real worker timings to the accepted request. A superseded draft
        // can have an admission without either a completed decode or a visible target.
        controller.draftObserver = object : CaptionDraftTranslation.Observer {
            private var active: JSONObject? = null

            override fun evaluated(text: String, reason: DraftSkipReason) {
                val eligible = reason == DraftSkipReason.NONE
                stageEvents.put(JSONObject().put("stage", "eligibility").put("at_ms", ms())
                    .put("text", text).put("eligible", eligible)
                    .put("reason", if (eligible) "eligible" else reason.name.lowercase()))
            }

            override fun offered(text: String, admitted: Boolean) {
                val event = JSONObject().put("stage", "admission").put("at_ms", ms())
                    .put("text", text).put("admitted", admitted)
                    .put("reason", if (admitted) "accepted" else "bridge_declined")
                stageEvents.put(event)
                if (admitted) active = event
            }

            override fun completed(text: String, timing: com.sal7one.common_jni.translation.TranslationTiming) {
                active?.takeIf { it.getString("text") == text }
                    ?.put("queue_wait_ms", timing.queueMs)?.put("inference_ms", timing.inferenceMs)
            }
        }
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.state.collect { state ->
                if (allowUntranslated) state.translationNotice?.let { notices += it }
                val failure = state.error ?: state.historyError ?: state.translationNotice?.takeUnless { allowUntranslated }
                check(failure == null) { failure.orEmpty() }
                val now = ms()
                val draft = CaptionPresentation.partial(CaptionReading.snapshot(state, true), config)
                val metrics = parseTranslationMetrics(state.localTranslationMetrics)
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
                        if (old?.original != line.original) {
                            finalSource = now
                            stageEvents.put(JSONObject().put("stage", "source_event")
                                .put("at_ms", now).put("audio_ms", lastAudioMs)
                                .put("text", line.original).put("final", true))
                        }
                        if (line.translation != null && line.translation != old?.translation) {
                            finalTarget = now
                            stageEvents.put(JSONObject().put("stage", "settlement")
                                .put("at_ms", now).put("settled_at_ms", now)
                                .put("final_source", line.original).put("final_translation", line.translation)
                                .put("queue_wait_ms", metrics.first ?: JSONObject.NULL)
                                .put("inference_ms", metrics.second ?: JSONObject.NULL))
                        } else if (!line.previewTranslation.isNullOrBlank() && line.previewTranslation != old?.previewTranslation) {
                            stageEvents.put(JSONObject().put("stage", "visible_preview")
                                .put("at_ms", now).put("preview_text", line.previewTranslation))
                        }
                        record(line.original, line.translation.orEmpty(), true, line.id,
                            line.sourceLanguage, line.previewTranslation)
                    }
                    lastHistory = state.history
                }
                if (draft.original.orEmpty() != lastSource || draft.translation.orEmpty() != lastTarget) {
                    val newSource = draft.original.orEmpty()
                    val newTarget = draft.translation.orEmpty()
                    if (newSource.isNotBlank() && newSource != lastSource) {
                        stageEvents.put(JSONObject().put("stage", "source_event")
                            .put("at_ms", now).put("audio_ms", lastAudioMs)
                            .put("text", newSource).put("final", false))
                    }
                    if (newTarget.isNotBlank() && newTarget != lastTarget) {
                        stageEvents.put(JSONObject().put("stage", "visible_preview")
                            .put("at_ms", now).put("preview_text", newTarget))
                    }
                    lastSource = newSource
                    lastTarget = newTarget
                    if (!draft.empty) record(lastSource, lastTarget, false, -1L, state.partialLanguage)
                }
            }
        }
        try {
            var offset = 0
            while (offset < pcm.size) {
                val end = minOf(offset + 800, pcm.size)
                val wait = kotlin.math.ceil(end / 16.0 - ms()).toLong()
                if (wait > 0) delay(wait)
                lastAudioMs = end / 16.0
                controller.pushAudio(pcm.copyOfRange(offset, end), end - offset)
                offset = end
            }
            val audioEnd = ms()
            val ct2Spec = Ct2Catalog.find(config.localTranslationModelId)
            fun requiresTranslation(line: CaptionLine): Boolean {
                val source = config.streamLanguage.takeIf { it != "auto" } ?: line.sourceLanguage
                val target = config.target.languageTag
                return !allowUntranslated || (source != null && source != target &&
                    (ct2Spec?.supports(source, target) ?: true))
            }
            if (drainWithStop) {
                val drained = CompletableDeferred<Unit>()
                controller.stop { drained.complete(Unit) }
                drained.await()
            } else {
                // Warm steady-state clip boundary: feed 1.6s silence so the utterance endpoints without unloading.
                repeat(32) {
                    delay(50)
                    controller.pushAudio(ShortArray(800), 800)
                }
                // An unfinished sentence may still be waiting for its 5 s join window.
                // Do not close the history sink or clear the next clip until its final is committed.
                withTimeout(15_000L) {
                    while (true) {
                        val state = controller.state.value
                        if (state.partial.isBlank() && state.history.isNotEmpty() && state.history.all { line ->
                                line.id in originals && (!requiresTranslation(line) || line.id in committed)
                            }) break
                        delay(20)
                    }
                }
            }
            recorder.close()
            recorder.job.join()
            val history = controller.state.value.history
            check(history.isNotEmpty()) { "No final source line for replay clip" }
            check(history.size == originals.size)
            for (line in history) {
                if (requiresTranslation(line)) {
                    check(!line.translation.isNullOrBlank()) {
                        "Missing translation for supported final line ${line.id}"
                    }
                }
                check(line.translation == committed[line.id])
                check(line.original == originals[line.id])
            }
            if (!allowUntranslated) check(finalSource > 0 && finalTarget > 0)
            JSONObject().put("audio_ms", pcm.size / 16.0).put("last_input_ms", audioEnd)
                .put("injection_mode", injectionMode)
                .put("cold_open_ms", coldOpenMs).put("warm_steady_state", warmSteadyState)
                .put("first_source_ms", firstSource ?: JSONObject.NULL)
                .put("first_target_ms", firstTarget ?: JSONObject.NULL)
                .put("notices", JSONArray(notices.toList()))
                .put("history", JSONArray(history.map { line ->
                    JSONObject().put("id", line.id).put("language", languages[line.id] ?: JSONObject.NULL)
                        .put("source", originals[line.id]).put("translation", committed[line.id] ?: JSONObject.NULL)
                }))
                .put("final_source_ms", finalSource).put("final_target_ms", finalTarget)
                .put("source", history.joinToString(" ") { it.original })
                .put("translation", history.joinToString(" ") { it.translation.orEmpty() })
                .put("events", events).put("stage_events", stageEvents)
        } finally {
            controller.draftObserver = null
            observer.cancel()
            recorder.close()
        }
    }

    internal suspend fun play(
        context: Context, worker: LiveSpeechProcessor, pcm: ShortArray, config: CaptionOverlayConfig,
        allowUntranslated: Boolean = false, coldOpenMs: Double = 0.0,
        warmSteadyState: Boolean = false, injectionMode: String = INJECTION_HISTORICAL,
    ): JSONObject = coroutineScope {
        val controller = CaptionEngineController(context)
        controller.field("localSpeech", worker)
        try {
            controller.configure(config)
            controller.javaClass.getDeclaredMethod("startPolling").apply { isAccessible = true }.invoke(controller)
            driveLoadedController(controller, pcm, config, allowUntranslated,
                coldOpenMs = coldOpenMs, warmSteadyState = warmSteadyState, injectionMode = injectionMode)
        } finally {
            controller.shutdown()
            controller.awaitReleased()
        }
    }
}
