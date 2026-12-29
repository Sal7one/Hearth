package com.sal7one.hearth.bench

/** Timing and output quality are separate conclusions. Each row describes one saved configuration. */
data class Insight(
    val rows: List<Row>,
    val baseline: Row?,
    val fastest: Row?,
    val recommended: Row?,
    val failureCount: Int,
    val passCount: Int,
    val maxThermal: Int,
)

/**
 * Use the saved configurations, even if today's CPU features or available core count differ.
 * A single pass can show a time, but cannot establish a repeatable gain.
 */
fun insightFor(model: BenchModel, runs: List<Run>, references: List<String>): Insight {
    val translation = model.kind == Kind.TRANSLATION
    val original = Config(if (translation) Variant.SHIPPED else Variant.BASELINE, model.threads)
    val groups = runs.groupBy { it.config }
    val passCount = groups.values.maxOfOrNull { it.size } ?: 0
    val thermal = runs.maxOfOrNull { maxOf(it.thermalBefore, it.thermalAfter) } ?: 0
    val speechRefs = if (translation || references.none { Report.words(it).isNotEmpty() }) emptyList() else references
    // Material selects four translation sentences. The speech clips have one reference each.
    val expectedItems = if (translation) 4 else references.size.takeIf { it > 0 }
    val plan = listOf(original) + (groups.keys - original)
    val measured = Report.rows(plan, runs, speechRefs).map { row ->
        val group = groups.getValue(row.config)
        val invalid = row.error ?: when {
            group.any { it.identity != null && it.identity != model.identity } -> "Different engine or model files"
            group.any { run -> run.texts.isEmpty() || run.texts.any { it.isBlank() } } -> "Missing output"
            group.any { run ->
                (expectedItems != null && run.texts.size != expectedItems) ||
                    run.milliseconds.any { it.size != run.texts.size }
            } -> "Incomplete test data"
            else -> null
        }
        if (invalid == null) row else row.copy(totalMs = null, speedUp = null, slowest = null, fastest = null,
            sameTexts = 0, steady = false, wordErrors = null, error = invalid)
    }
    val base = measured.find { it.config == original }
    val basePasses = groups[original].orEmpty()
    val ready = base?.totalMs != null && base.steady && passCount >= 2 && basePasses.size == passCount
    val rounds = basePasses.map { it.milliseconds.size }
    val rows = measured.map { row ->
        if (ready && groups.getValue(row.config).map { it.milliseconds.size } == rounds) row
        else row.copy(speedUp = null, slowest = null, fastest = null)
    }
    val baseline = rows.find { it.config == original }
    val comparable = rows.filter { it.speedUp != null }.takeIf { it.size > 1 }.orEmpty()
    val fastest = comparable.minByOrNull { checkNotNull(it.totalMs) }
    // For speech, harmless punctuation changes are acceptable. Translation has no scored
    // reference in the suite, so only unchanged output qualifies for a recommendation.
    val recommended = comparable.filter { row ->
        val qualityKept = if (translation) row.sameTexts == row.items
        else row.wordErrors != null && baseline?.wordErrors != null && row.wordErrors <= baseline.wordErrors
        row.steady && qualityKept
    }.minByOrNull { checkNotNull(it.totalMs) }
    return Insight(rows, baseline, fastest, recommended, rows.count { it.error != null }, passCount, thermal)
}
