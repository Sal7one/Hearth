package com.sal7one.hearth.bench

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BenchSessionTest {
    @get:Rule val folder = TemporaryFolder()
    private val cpu = setOf("crc32", "atomics", "asimdrdm", "asimddp", "i8mm")
    private val base = Config(Variant.BASELINE, 4)
    private val fast = Config(Variant.DOTPROD, 4)
    private val plan = listOf(base, fast)
    private fun sample(config: Config) = Run(config, listOf(listOf(10.0)), listOf("hello"))

    @Test fun modesRetainTheSameReferenceAcrossAllModels() {
        for (model in Models.all) {
            val full = model.plan(cpu, 8)
            assertEquals(full, model.planFor(RunMode.FULL, cpu, 8))
            assertEquals(full.filterNot { it.variant.gpu }, model.planFor(RunMode.CPU, cpu, 8))
            val quick = when {
                model.ct2 != null -> listOf(Config(Variant.SHIPPED, 2))
                model.marian -> listOf(Config(Variant.SHIPPED, 4), Config(Variant.SHIPPED, 2))
                model.hasShippedI8mmQ8 -> listOf(full.first(), Config(Variant.I8MM_Q8, model.threads))
                model.cpuThreadsOnly -> listOf(base, Config(Variant.BASELINE, 2))
                model.archive != null -> full.take(2)
                else -> listOf(full.first(), Config(Variant.DOTPROD, model.threads))
            }
            assertEquals(model.id, quick, model.planFor(RunMode.QUICK, cpu, 8))
        }
    }

    @Test fun quickUsesOnlyAvailableCpuSettingsOnOlderPhones() {
        val whisper = Models.all.first { it.kind == Kind.WHISPER }
        val fixed = Models.all.first { it.threads == null }
        val ggufTranslation = Models.all.first { it.translation != null }
        val ct2Translation = Models.all.first { it.ct2 != null }
        val marianTranslation = Models.all.first { it.marian }
        assertEquals(listOf(Config(Variant.BASELINE, whisper.threads), base), whisper.planFor(RunMode.QUICK, emptySet(), 4))
        assertEquals(listOf(Config(Variant.BASELINE, null)), fixed.planFor(RunMode.QUICK, emptySet(), 4))
        assertEquals(listOf(Variant.SHIPPED, Variant.BASELINE), ggufTranslation.planFor(RunMode.QUICK, emptySet(), 4).map { it.variant })
        assertEquals(listOf(Config(Variant.SHIPPED, 2)), ct2Translation.planFor(RunMode.QUICK, emptySet(), 4))
        assertEquals(listOf(Config(Variant.SHIPPED, 4), Config(Variant.SHIPPED, 2)), marianTranslation.planFor(RunMode.QUICK, emptySet(), 4))
    }

    @Test fun replacingALegacyResultKeepsOtherModelsWithoutInventingDates() {
        val old = listOf(sample(base))
        val legacy = JSONObject(SavedBenchmarks(mapOf("a" to old, "b" to old)).json(JSONObject()))
        legacy.remove("completedAt")
        legacy.remove("modes")
        val file = folder.newFile("results.json")
        file.writeText(legacy.toString())
        val saved = SavedBenchmarks.parse(file.readText())
        val attempts = listOf(base, fast, fast, base).map(::sample)
        val updated = saved.completed("a", RunMode.QUICK, plan, 2, attempts, 123L)
        file.replaceReport(updated.json(JSONObject()))
        val actual = SavedBenchmarks.parse(file.readText())
        assertEquals(mapOf("a" to attempts, "b" to old), actual.runs)
        assertEquals(mapOf("a" to 123L), actual.completedAt)
        assertEquals(mapOf("a" to RunMode.QUICK), actual.modes)
        assertEquals(listOf(file), folder.root.listFiles()!!.toList())
    }

    @Test fun failedComparisonsCannotReplaceSavedResults() {
        val saved = SavedBenchmarks().completed("a", RunMode.QUICK, plan, 1, plan.map(::sample), 1L)
        val failures = listOf(
            listOf(sample(base)),
            listOf(sample(base), sample(fast), sample(fast)),
            listOf(sample(base), sample(base), Run(fast, error = "unavailable")),
            listOf(Run(base, error = "crash"), sample(fast), sample(fast)),
            listOf(sample(base), sample(base), sample(fast), Run(fast)),
        )
        for (attempts in failures) {
            assertThrows(IllegalStateException::class.java) {
                saved.completed("a", RunMode.CPU, plan, 2, attempts, 2L)
            }
        }
        assertEquals(mapOf("a" to 1L), saved.completedAt)
    }

    @Test fun optionalGpuFailureIsRetainedAlongsideValidComparisons() {
        val gpu = Config(Variant.VULKAN, 4)
        val runs = plan.map(::sample) + Run(gpu, error = "unavailable")
        val saved = SavedBenchmarks().completed("a", RunMode.FULL, plan + gpu, 1, runs, 42L)
        assertEquals(runs, saved.runs["a"])
    }

    @Test fun usbCatalogMatchesTheAppIncludingMultiFileModels() {
        val catalog = JSONObject(benchmarkCatalog())
        assertEquals(Models.all.size, catalog.length())
        for (model in Models.all) {
            val files = catalog.getJSONObject(model.id)
            assertEquals(model.files.size, files.length())
            for (file in model.files) assertEquals(file.sha256, files.getString(file.name))
        }
    }
}
