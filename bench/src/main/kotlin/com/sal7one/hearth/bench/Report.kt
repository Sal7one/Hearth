package com.sal7one.hearth.bench

import org.json.JSONArray
import org.json.JSONObject

/** One finished or failed process. [milliseconds] holds the time of every item in every round. */
data class Run(
    val config: Config, val milliseconds: List<List<Double>> = emptyList(), val texts: List<String> = emptyList(),
    val stable: Boolean = true, val info: String = "", val loadMs: Double = 0.0, val peakMemoryKb: Long = 0,
    val privateMemoryKb: Long = 0, val cores: String = "", val thermalBefore: Int = 0, val thermalAfter: Int = 0, val error: String? = null,
    /** Missing in legacy reports. Never infer old hashes from today's catalogue. */
    val identity: EngineIdentity? = null,
) {
    fun json() = JSONObject().put("config", config.id).put("variant", config.variant.id).put("threads", config.threads ?: JSONObject.NULL)
        .put("milliseconds", JSONArray(milliseconds.map { JSONArray(it) })).put("texts", JSONArray(texts)).put("stable", stable)
        .put("info", info).put("loadMs", loadMs).put("peakMemoryKb", peakMemoryKb).put("privateMemoryKb", privateMemoryKb)
        .put("cores", cores).put("thermalBefore", thermalBefore).put("thermalAfter", thermalAfter).put("error", error ?: JSONObject.NULL)
        .apply {
            identity?.let { put("implementation", it.implementation).put("sha256", JSONObject(it.sha256)) }
        }

    companion object {
        fun parse(json: JSONObject): Run {
            fun strings(key: String) = json.optJSONArray(key)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
            fun kilobytes(key: String) = json.optString(key).filter(Char::isDigit).toLongOrNull() ?: 0
            val config = Config(Variant.entries.first { it.id == json.getString("variant") }, if (json.isNull("threads")) null else json.getInt("threads"))
            val identity = if (json.has("implementation") || json.has("sha256")) {
                val pins = json.getJSONObject("sha256")
                EngineIdentity(json.getString("implementation"), pins.keys().asSequence().associateWith(pins::getString))
            } else null
            return Run(config, json.optJSONArray("milliseconds")?.let { rounds ->
                List(rounds.length()) { r -> rounds.getJSONArray(r).let { items -> List(items.length()) { items.getDouble(it) } } }
            }.orEmpty(), strings("texts"), json.optBoolean("stable", true), json.optString("info"), json.optDouble("loadMs", 0.0),
                json.optLong("peakMemoryKb", 0).takeIf { it > 0 } ?: kilobytes("peakMemory"),
                json.optLong("privateMemoryKb", 0).takeIf { it > 0 } ?: kilobytes("privateMemory"), json.optString("cores"),
                json.optInt("thermalBefore"), json.optInt("thermalAfter"), if (json.isNull("error")) null else json.getString("error"), identity)
        }
    }
}

/** All runs of one configuration against today's Hearth. A null [speedUp] means there is nothing valid to compare. [slowest] and [fastest] need two passes. */
data class Row(
    val config: Config, val totalMs: Double?, val speedUp: Double?, val slowest: Double?, val fastest: Double?,
    val sameTexts: Int, val items: Int, val steady: Boolean, val wordErrors: Double?, val peakMemoryKb: Long, val error: String?,
)

object Report {
    fun median(values: List<Double>): Double = values.sorted().let {
        val low = it[(it.size - 1) / 2]
        low + (it[it.size / 2] - low) / 2
    }

    /** Sum of each item's median, so one interrupted item cannot decide the result. */
    private fun total(runs: List<Run>): Double? {
        val rounds = runs.flatMap { it.milliseconds }
        if (rounds.isEmpty() || runs.any { it.error != null || it.milliseconds.isEmpty() } ||
            rounds.any { it.isEmpty() || it.size != rounds[0].size || it.any { ms -> !ms.isFinite() || ms <= 0 } }) return null
        return rounds[0].indices.sumOf { item -> median(rounds.map { it[item] }) }.takeIf { it.isFinite() }
    }

    fun rows(plan: List<Config>, runs: List<Run>, references: List<String> = emptyList()): List<Row> {
        val byConfig = runs.groupBy { it.config }
        val base = byConfig[plan.firstOrNull() ?: return emptyList()].orEmpty()
        // Legacy runs can still compare with one another. Mixed or partially identified runs cannot.
        val baseTotal = total(base)?.takeIf { runs.all { run -> run.identity == base.first().identity } }
        return plan.filter { it in byConfig }.map { config ->
            val all = byConfig.getValue(config)
            val good = all.filter { it.error == null }
            val failed = all.firstOrNull { it.error != null }?.error
            val time = total(all)
            val speed = if (time != null && baseTotal != null && base.first().milliseconds.first().size == all.first().milliseconds.first().size)
                (baseTotal / time).takeIf { it.isFinite() && it > 0 } else null
            // Each pass against the baseline of the same pass shows how much the phone itself varied.
            val passes = if (speed == null || good.size != base.size) emptyList() else good.zip(base).mapNotNull { (run, reference) ->
                val a = total(listOf(reference)) ?: return@mapNotNull null
                val b = total(listOf(run)) ?: return@mapNotNull null
                (a / b).takeIf { it.isFinite() && it > 0 }
            }
            val texts = good.firstOrNull()?.texts.orEmpty()
            val baseTexts = base.firstOrNull()?.texts.orEmpty()
            Row(config, time, speed, passes.takeIf { it.size > 1 }?.min(), passes.takeIf { it.size > 1 }?.max(),
                texts.zip(baseTexts).count { (a, b) -> a == b }, texts.size, good.all { it.stable } && good.map { it.texts }.distinct().size <= 1,
                if (references.size == texts.size && texts.isNotEmpty()) wordErrorRate(references, texts) else null,
                good.maxOfOrNull { it.peakMemoryKb } ?: 0, failed ?: if (time == null) "Invalid timing data" else null)
        }
    }

    fun words(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}']+"), " ").trim().split(' ').filter(String::isNotEmpty)

    fun wordErrorRate(references: List<String>, texts: List<String>): Double {
        var edits = 0; var total = 0
        references.zip(texts).forEach { (reference, text) ->
            val a = words(reference); val b = words(text)
            var previous = IntArray(b.size + 1) { it }
            a.forEachIndexed { i, word ->
                val current = IntArray(b.size + 1); current[0] = i + 1
                b.forEachIndexed { j, other -> current[j + 1] = minOf(previous[j + 1] + 1, current[j] + 1, previous[j] + if (word == other) 0 else 1) }
                previous = current
            }
            edits += previous.last(); total += a.size
        }
        return if (total == 0) 0.0 else edits.toDouble() / total
    }
}
