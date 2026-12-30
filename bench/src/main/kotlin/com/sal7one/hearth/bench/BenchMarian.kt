package com.sal7one.hearth.bench

import android.content.Context
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.marian.MarianTranslatorEngine
import com.sal7one.common_jni.model.ModelIntegrity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Runs Hearth's shipped Marian ONNX runtime inside the isolated :run process with explicit CPU thread counts. */
internal object BenchMarian {
    fun run(context: Context, job: JSONObject): ByteArray {
        require(job.optString("acceleration", "cpu") == "cpu") { "Marian ONNX supports only the CPU runtime" }
        val directory = File(job.getString("model"))
        require(directory.isAbsolute && directory.isDirectory) { "Expected a verified Marian ONNX directory" }
        val treeSha256 = job.getString("treeSha256")
        ModelIntegrity.inspect(directory, treeSha256)
        val threads = job.optInt("threads", 4)
        val rounds = job.optInt("rounds", 2)
        val items = job.getJSONArray("items")
        require(rounds > 0 && items.length() > 0) { "Nothing to measure" }
        val sentences = List(items.length()) { items.getString(it) }

        CommonJni.init(context)
        check(MarianTranslatorEngine.isRuntimeAvailable) { "Marian ONNX runtime is unavailable in this build" }
        val options = MarianTranslatorEngine.RuntimeOptions(threads = threads)
        val start = System.nanoTime()
        val engine = MarianTranslatorEngine.create(directory.absolutePath, options)
            ?: error(MarianTranslatorEngine.lastError() ?: "Marian translator could not be created")
        val loadMs = elapsedMs(start)
        val result = try {
            fun decode(index: Int): String = when (val outcome = engine.translate(sentences[index])) {
                is MarianTranslatorEngine.Outcome.Translated -> {
                    check(outcome.text.isNotBlank()) { "Marian returned empty translation for item ${index + 1}" }
                    outcome.text
                }
                is MarianTranslatorEngine.Outcome.Failure -> error(outcome.reason)
            }
            decode(0) // Unmeasured warm-up, as in bench_jni.cpp.
            val times = JSONArray()
            val texts = MutableList(sentences.size) { "" }
            var stable = true
            repeat(rounds) { round ->
                val pass = JSONArray()
                for (i in sentences.indices) {
                    val before = System.nanoTime()
                    val text = decode(i)
                    pass.put(elapsedMs(before))
                    if (round > 0 && text != texts[i]) stable = false
                    texts[i] = text
                }
                times.put(pass)
            }
            JSONObject().put("milliseconds", times).put("texts", JSONArray(texts)).put("stable", stable)
                .put("loadMs", loadMs).put("info", "CPU · Marian ONNX · $threads threads · greedy")
        } finally {
            engine.close()
        }
        return BenchCt2.appendProcessStatus(result).toString().toByteArray(Charsets.UTF_8)
    }

    private fun elapsedMs(start: Long) = (System.nanoTime() - start) / 1_000_000.0
}
