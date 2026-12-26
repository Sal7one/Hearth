package com.sal7one.hearth.bench

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Each model has exactly one complete comparison. Never concatenate two runs or two modes. */
internal data class SavedBenchmarks(
    val runs: Map<String, List<Run>> = emptyMap(),
    val completedAt: Map<String, Long> = emptyMap(),
    val modes: Map<String, RunMode> = emptyMap(),
) {
    fun completed(
        id: String, mode: RunMode, plan: List<Config>, passes: Int, measured: List<Run>, timeMs: Long,
    ): SavedBenchmarks {
        val groups = measured.groupBy { it.config }
        check(groups.keys == plan.toSet()) { "The comparison stopped before all settings were tried." }
        val successful = groups.filterValues { values -> values.none { it.error != null } }
        check(successful.values.all { it.size == passes }) { "Some passes are missing." }
        check(plan.first() in successful && (plan.size == 1 || successful.size > 1)) {
            measured.firstOrNull { it.error != null }?.error ?: "No settings could be compared."
        }
        val valid = successful.values.flatten()
        check(Report.rows(plan, valid).all { it.speedUp != null } && valid.all { run ->
            run.texts.size == run.milliseconds.first().size && run.texts.none(String::isBlank)
        }) { "Some measurements have missing text or invalid timings." }
        return copy(
            runs = runs + (id to measured),
            completedAt = completedAt + (id to timeMs),
            modes = modes + (id to mode),
        )
    }

    // Keep schema 1 and its models object readable by older apps and desktop tools.
    fun json(device: JSONObject): String = JSONObject()
        .put("schema", 1)
        .put("device", device)
        .put("models", JSONObject().apply {
            runs.forEach { (id, values) -> put(id, JSONArray(values.map(Run::json))) }
        })
        .put("completedAt", JSONObject(completedAt))
        .put("modes", JSONObject(modes.mapValues { it.value.name }))
        .toString(1)

    companion object {
        fun parse(raw: String): SavedBenchmarks {
            val saved = JSONObject(raw)
            check(saved.optInt("schema", 1) == 1) { "This report needs a newer version of Bench." }
            val models = saved.getJSONObject("models")
            val results = models.keys().asSequence().associateWith { id ->
                val rows = models.getJSONArray(id)
                List(rows.length()) { Run.parse(rows.getJSONObject(it)) }
            }
            val dates = mutableMapOf<String, Long>()
            val modes = mutableMapOf<String, RunMode>()
            for (id in results.keys) {
                saved.optJSONObject("completedAt")?.optLong(id)?.takeIf { it > 0 }?.let { dates[id] = it }
                val name = saved.optJSONObject("modes")?.optString(id)
                RunMode.entries.find { it.name == name }?.let { modes[id] = it }
            }
            return SavedBenchmarks(results, dates, modes)
        }
    }
}

// Write alongside the destination. Readers (including adb) see either a whole old or a whole new file.
internal fun File.replaceReport(contents: String) {
    val temp = File.createTempFile(name, ".tmp", parentFile)
    try {
        temp.outputStream().use { output ->
            output.write(contents.toByteArray())
            output.fd.sync()
        }
        Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

internal fun benchmarkCatalog() = JSONObject().apply {
    Models.all.forEach { model ->
        put(model.id, JSONObject(model.files.associate { it.name to it.sha256 }))
    }
}.toString(1)
