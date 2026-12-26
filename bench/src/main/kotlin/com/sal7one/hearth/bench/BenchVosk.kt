package com.sal7one.hearth.bench

import android.content.Context
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.engine.vosk.VoskEngine
import com.sal7one.common_jni.model.LanguageConfig
import com.sal7one.common_jni.model.SttConfig
import com.sal7one.common_jni.model.SttEngineType
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The same PCM16 batch path as Hearth's Android LocalBenchmarkRunner. CPU baseline only. */
internal object BenchVosk {
    // VoskDownloads.kt, model-tree-sha256-v1 for the extracted small-en-us-0.15 directory.
    const val TREE_SHA256 = "1855931c4d84fa0f731a5a7906c1356837335d49ee7f2ca6a6a32389bac7f8e8"

    fun run(context: Context, job: JSONObject): ByteArray = runBlocking {
        require(job.optString("acceleration", "cpu") == "cpu") { "Vosk supports only the CPU baseline" }
        val directory = File(job.getString("model"))
        require(directory.isAbsolute && directory.isDirectory) { "Expected an extracted Vosk model directory" }
        val rounds = job.optInt("rounds", 2)
        val items = job.getJSONArray("items")
        require(rounds > 0 && items.length() > 0) { "Nothing to measure" }
        val clips = List(items.length()) { index ->
            val bytes = File(items.getString(index)).readBytes()
            require(bytes.isNotEmpty() && bytes.size % 2 == 0) { "Invalid PCM16 clip ${index + 1}" }
            ShortArray(bytes.size / 2).also {
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
            }
        }
        CommonJni.init(context)
        check(VoskEngine.isAvailable()) { VoskEngine.getLibraryError() ?: "Vosk is unavailable in this build" }
        val engine = VoskEngine()
        val config = SttConfig.forBatch().copy(language = LanguageConfig.Specific("en"), modelSha256 = TREE_SHA256)
        val result = try {
            val start = System.nanoTime()
            engine.initialize(directory.absolutePath, config).getOrThrow()
            val loadMs = elapsedMs(start)

            // Each call resets the recognizer and joins endpoint results and the final tail once.
            // Partial hypotheses are revisions and must never be appended to the scored text.
            suspend fun decode(index: Int): String {
                val output = engine.transcribeBatch(clips[index], SttConfig.SAMPLE_RATE_16K).getOrThrow()
                check(output.engineUsed == SttEngineType.VOSK) { "Expected an explicit Vosk transcript" }
                check(output.fullText.isNotBlank()) { "Vosk returned no text for clip ${index + 1}" }
                return output.fullText
            }

            decode(0) // Unmeasured warm-up, as in bench_jni.cpp.
            val times = JSONArray()
            val texts = MutableList(clips.size) { "" }
            var stable = true
            repeat(rounds) { round ->
                val pass = JSONArray()
                for (i in clips.indices) {
                    val before = System.nanoTime()
                    val text = decode(i)
                    pass.put(elapsedMs(before))
                    if (round > 0 && text != texts[i]) stable = false
                    texts[i] = text
                }
                times.put(pass)
            }
            JSONObject().put("milliseconds", times).put("texts", JSONArray(texts)).put("stable", stable)
                .put("loadMs", loadMs).put("info", "Vosk small-en-us-0.15 · CPU · PCM16 batch")
        } finally {
            engine.release()
        }
        // Use the same Linux fields and units as the native workers. VmHWM survives release.
        val status = runCatching {
            File("/proc/self/status").readLines().associate { it.substringBefore(':') to it.substringAfter(':').trim() }
        }.getOrDefault(emptyMap())
        result.put("peakMemory", status["VmHWM"]).put("privateMemory", status["RssAnon"])
            .put("cores", status["Cpus_allowed_list"]).toString().toByteArray(Charsets.UTF_8)
    }

    private fun elapsedMs(start: Long) = (System.nanoTime() - start) / 1_000_000.0
}
