package com.sal7one.hearth.bench

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.Ct2TranslationSession
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Runs Hearth's shipped ARM64 CTranslate2 runtime (libtransiber_ct2.so) inside the isolated :run process. */
internal object BenchCt2 {
    fun run(job: JSONObject): ByteArray = runBlocking {
        require(job.optString("acceleration", "cpu") == "cpu") { "CTranslate2 supports only the CPU runtime" }
        val spec = checkNotNull(Ct2Catalog.find(job.getString("modelId"))) { "Unknown CT2 model: ${job.optString("modelId")}" }
        val directory = File(job.getString("model"))
        require(directory.isAbsolute && directory.isDirectory) { "Expected a verified CT2 model directory" }
        val direction = TranslationDirection(job.getString("source"), job.getString("target"))
        require(spec.supports(direction.source, direction.target)) { "${spec.label} does not support ${direction.source} → ${direction.target}" }
        val rounds = job.optInt("rounds", 2)
        val items = job.getJSONArray("items")
        require(rounds > 0 && items.length() > 0) { "Nothing to measure" }
        val sentences = List(items.length()) { items.getString(it) }

        val start = System.nanoTime()
        val session = Ct2TranslationSession.open(directory, spec)
        val loadMs = elapsedMs(start)
        val result = try {
            suspend fun decode(index: Int): String {
                val out = session.translate(sentences[index], direction)
                check(out.isNotBlank()) { "${spec.id} returned no translation for item ${index + 1}" }
                return out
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
                .put("loadMs", loadMs).put("info", session.executionInfo)
        } finally {
            session.close()
        }
        appendProcessStatus(result).toString().toByteArray(Charsets.UTF_8)
    }

    private fun elapsedMs(start: Long) = (System.nanoTime() - start) / 1_000_000.0

    internal fun appendProcessStatus(result: JSONObject): JSONObject {
        val status = runCatching {
            File("/proc/self/status").readLines().associate { it.substringBefore(':') to it.substringAfter(':').trim() }
        }.getOrDefault(emptyMap())
        return result.put("peakMemory", status["VmHWM"]).put("privateMemory", status["RssAnon"])
            .put("cores", status["Cpus_allowed_list"])
    }
}
