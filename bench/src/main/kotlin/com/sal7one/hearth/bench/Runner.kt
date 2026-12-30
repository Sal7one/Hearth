package com.sal7one.hearth.bench

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What gets measured: Hearth's public benchmark clips and sentences, with the publisher's transcripts. */
class Material(context: Context) {
    val clips: List<String>
    val sentences: List<String>
    private val sentencesBySource: Map<String, List<String>>
    val audioSeconds: Double
    init {
        val all = cases(context)
        val english = all.filter { it.getString("source") == "en" }
        val spoken = spoken(english)
        var samples = 0
        clips = spoken.map { case ->
            val pcm = context.assets.open(case.getString("audio")).use { pcm(it.readBytes()) }
            samples += pcm.size
            val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(pcm) }.array()
            File(context.cacheDir, case.getString("id") + ".pcm").apply { writeBytes(bytes) }.path
        }
        audioSeconds = samples / 16000.0
        sentences = english.filter { it.optString("target") == "ar" }.map { it.getString("text") }.take(4)
        val arabic = all.filter { it.getString("source") == "ar" && it.optString("target") == "en" }
            .map { it.getString("text") }.take(4)
        sentencesBySource = mapOf("en" to sentences, "ar" to arabic)
    }

    fun sentencesFor(source: String): List<String> =
        sentencesBySource[source] ?: error("No bundled translation sentences for source language $source")

    companion object {
        private fun cases(context: Context): List<JSONObject> {
            val cases = JSONObject(context.assets.open("benchmark-suite.json").bufferedReader().readText()).getJSONArray("cases")
            return List(cases.length()) { cases.getJSONObject(it) }
        }
        private fun english(context: Context) = cases(context).filter { it.getString("source") == "en" }
        private fun spoken(cases: List<JSONObject>) = cases.filter { it.has("audio") && !it.isNull("audio") }
        /** The publisher's transcripts, in the order of [clips]. */
        fun references(context: Context) = spoken(english(context)).map { it.getString("reference") }

        /** Mono 16 kHz PCM16 only. Quiet clips fall under the engines' silence gate, so all get the same peak. */
        fun pcm(wav: ByteArray): ShortArray {
            val data = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
            require(data.getShort(22).toInt() == 1 && data.getInt(24) == 16000 && data.getShort(34).toInt() == 16) { "Expected mono 16 kHz PCM16" }
            var at = 12
            while (data.getInt(at) != 0x61746164) at += 8 + data.getInt(at + 4) // "data"
            val samples = ShortArray(minOf(data.getInt(at + 4), wav.size - at - 8) / 2) { data.getShort(at + 8 + it * 2) }
            val peak = samples.maxOf { kotlin.math.abs(it.toInt()) } / 32768.0
            if (peak in 0.0001..0.5) for (i in samples.indices) samples[i] = (samples[i] * 0.9 / peak).toInt().coerceIn(-32768, 32767).toShort()
            return samples
        }
    }
}

/** Runs one configuration in a new process and turns every way it can end into a [Run]. */
class Runner(private val context: Context, private val store: ModelStore, private val material: Material) {
    private val power = context.getSystemService(PowerManager::class.java)
    fun thermal() = if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else 0

    fun request(model: BenchModel, config: Config, rounds: Int): JSONObject {
        val variant = config.variant
        val suffix = if (variant == Variant.BASELINE || variant == Variant.SHIPPED) "" else "_${variant.id}"
        val paths = store.paths(model)
        val job = JSONObject().put("model", paths["model"]?.path.orEmpty()).put("rounds", rounds).put("threads", config.threads ?: 4)
            .put("acceleration", if (variant.gpu) variant.id else "cpu").put("cache", File(context.cacheDir, "opencl").apply { mkdirs() }.path)
        when (model.kind) {
            Kind.VOSK -> job.put("kind", "vosk")
            Kind.SPEECH -> {
                // Omnilingual takes a token file. Qwen takes a directory of individually verified files.
                val tokenDirs = paths.filterKeys { it.startsWith("tokenizer/") }.values.map { it.parent }.distinct()
                require(tokenDirs.size <= 1) { "Tokenizer files must share one directory" }
                job.put("kind", "speech").put("library", model.library + suffix + ".so").put("backend", model.profile!!.backend.id)
                    .put("language", model.language).put("frontend", paths["frontend"]?.path.orEmpty())
                    .put("encoder", paths["encoder"]?.path.orEmpty()).put("decoder", paths["decoder"]?.path.orEmpty())
                    .put("tokenizer", paths["tokenizer"]?.path ?: tokenDirs.singleOrNull().orEmpty())
            }
            Kind.WHISPER -> job.put("kind", "whisper").put("language", model.language)
                .put("modelSha256", model.files.single().sha256)
                .put("library", if (suffix.isEmpty()) "" else model.library + suffix + ".so")
                // The matrix build reuses the dot-product plugin source, and so its entry point.
                .put("symbol", if (variant.gpu) "hearth_whisper_vulkan_api_v1" else "hearth_whisper_dotprod_api_v1")
            Kind.TRANSLATION -> when {
                model.ct2 != null -> job.put("kind", "ct2").put("modelId", model.ct2.id)
                    .put("source", model.language).put("target", checkNotNull(model.targetLanguage))
                model.marian -> job.put("kind", "marian").put("treeSha256", checkNotNull(model.treeSha256))
                    .put("source", model.language).put("target", checkNotNull(model.targetLanguage))
                variant == Variant.SHIPPED || variant.gpu -> job.put("kind", "shipped").put("library", model.library + suffix + ".so")
                    .put("symbol", when (variant) { Variant.VULKAN -> "LocalTranslationVulkanNative"; Variant.OPENCL -> "LocalTranslationOpenClNative"; else -> "LocalTranslationNative" })
                else -> job.put("kind", "translation").put("library", "libhearth_bench_translation_${variant.id}.so")
            }
        }
        val spec = model.translation
        val items = when {
            spec != null -> material.sentencesFor(model.language).map { spec.prompt(it, model.language, checkNotNull(model.targetLanguage)) }
            model.kind == Kind.TRANSLATION -> material.sentencesFor(model.language)
            else -> material.clips
        }
        return job.put("promptMode", spec?.promptMode ?: 0).put("items", JSONArray(items))
    }

    suspend fun run(model: BenchModel, config: Config, rounds: Int): Run {
        val before = thermal()
        val answer = try {
            execute(request(model, config, rounds).toString().toByteArray())
        } catch (e: CancellationException) {
            // Stop is user input. Cancellation also inherits IllegalStateException on Android.
            throw e
        } catch (e: IllegalStateException) {
            JSONObject().put("error", e.message)
        }
        answer.put("variant", config.variant.id).put("threads", config.threads ?: JSONObject.NULL)
        val run = Run.parse(answer).copy(thermalBefore = before, thermalAfter = thermal(), identity = model.identity)
        // An engine that recognizes nothing is fast for the wrong reason.
        return if (run.error == null && run.texts.any { it.isBlank() }) run.copy(error = "Returned no text for ${run.texts.count { it.isBlank() }} of ${run.texts.size} items") else run
    }

    private suspend fun execute(request: ByteArray): JSONObject = withContext(Dispatchers.Main) {
        val died = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Bundle?>()
        val replies = Messenger(Handler(Looper.getMainLooper()) { answer.complete(it.data); true })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                try {
                    binder.linkToDeath({ died.complete(Unit); answer.complete(null) }, 0)
                    Messenger(binder).send(Message.obtain().apply { replyTo = replies; data = Bundle().apply { putByteArray(RunService.REQUEST, request) } })
                } catch (e: android.os.RemoteException) { died.complete(Unit); answer.complete(null) }
            }
            override fun onServiceDisconnected(name: ComponentName) { died.complete(Unit); answer.complete(null) }
        }
        val started = System.currentTimeMillis()
        check(context.bindService(Intent(context, RunService::class.java), connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)) { "Android refused to start the measuring process" }
        val result = try { withTimeoutOrNull(TIMEOUT) { answer.await() ?: Bundle.EMPTY } } finally { context.unbindService(connection) }
        // The next run must not reuse this process.
        if (withTimeoutOrNull(10_000) { died.await() } == null) killRunProcess()
        when {
            result == null -> error("Stopped after ${TIMEOUT / 60_000} minutes")
            result.getByteArray(RunService.RESULT) != null -> JSONObject(String(result.getByteArray(RunService.RESULT)!!))
            else -> error(result.getString(RunService.FAILURE) ?: exitReason(started))
        }
    }
    private suspend fun killRunProcess() {
        val activity = context.getSystemService(ActivityManager::class.java)
        activity.runningAppProcesses.orEmpty().filter {
            it.uid == android.os.Process.myUid() && it.processName == "${context.packageName}:run"
        }.forEach { android.os.Process.killProcess(it.pid) }
        delay(500)
    }
    private suspend fun exitReason(since: Long): String {
        if (Build.VERSION.SDK_INT >= 30) {
            delay(500) // Android writes the record a moment after the process ends.
            val info = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .firstOrNull { it.processName.endsWith(":run") && it.timestamp >= since }
            if (info != null) when (info.reason) {
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> return "Android closed it: the phone ran out of memory"
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> return "The engine crashed. ${info.description.orEmpty()}".trim()
                else -> return "The process ended early (reason ${info.reason}, status ${info.status}). ${info.description.orEmpty()}".trim()
            }
        }
        return "The process ended early"
    }
    private companion object { const val TIMEOUT = 20 * 60_000L }
}

/** Facts needed to read the numbers later: which chip, which instructions, and whether this is a real phone. */
object Device {
    val features: Set<String> by lazy {
        runCatching {
            File("/proc/cpuinfo").readLines().firstOrNull { it.startsWith("Features") }
                ?.substringAfter(':')?.trim()?.split(' ')?.toSet().orEmpty()
        }.getOrDefault(emptySet())
    }
    val emulator = Build.HARDWARE in setOf("ranchu", "goldfish", "cutf_cvm") || Build.SUPPORTED_ABIS.first().startsWith("x86")
    val name = "${Build.MANUFACTURER} ${Build.MODEL}"
    val chip = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
    /** Fastest clock of each core in MHz, which shows how many large and small cores there are. */
    val cores: List<Int> by lazy {
        List(Runtime.getRuntime().availableProcessors()) { core ->
            runCatching { File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toInt() / 1000 }.getOrDefault(0)
        }
    }
    fun json() = JSONObject().put("name", name).put("chip", chip).put("android", Build.VERSION.RELEASE).put("emulator", emulator)
        .put("coresMHz", JSONArray(cores)).put("features", JSONArray(features.toList())).put("build", Build.DISPLAY)
}
