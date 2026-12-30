package com.sal7one.hearth.bench

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsTest {
    private val model = Models.all.first { it.kind == Kind.WHISPER }
    private val refs = listOf("Where are the keys?", "On the table.")
    private val original = Run(Config(Variant.BASELINE, model.threads), listOf(listOf(200.0, 300.0)), refs)
    private val faster = original.copy(config = Config(Variant.DOTPROD, 4), milliseconds = listOf(listOf(100.0, 150.0)))
    private fun compare(vararg runs: Run) = insightFor(model, runs.toList(), refs)

    @Test fun oldResultsKeepRealOrderAndFailuresEvenIfThePlanChanged() {
        val gpu = Run(Config(Variant.VULKAN, 8), error = "Worker crashed", thermalAfter = 2)
        val saved = listOf(faster, gpu, original, original, faster)
        val result = insightFor(model, saved.map { Run.parse(JSONObject(it.json().toString())) }, refs)
        assertEquals(listOf(original.config, faster.config, gpu.config), result.rows.map { it.config })
        assertEquals(2.0, result.recommended!!.speedUp!!, 1e-9)
        assertEquals(2, result.passCount)
        assertEquals(2, result.maxThermal)
        assertEquals(1, result.failureCount)
        assertEquals("Worker crashed", result.rows.last().error)
        assertNull(result.rows.last().speedUp)
    }

    @Test fun missingUnfinishedAndInvalidBaselinesCannotCreateSpeedups() {
        val empty = compare()
        assertTrue(empty.rows.isEmpty())
        assertEquals(0, empty.passCount)
        val firstPass = compare(original, faster)
        assertEquals(250.0, firstPass.rows.last().totalMs!!, 1e-9)
        val cases = listOf(
            firstPass, compare(faster, faster), compare(original, faster, faster),
            compare(original.copy(config = Config(Variant.BASELINE, 3)), faster, faster),
            compare(original, faster, faster, original.copy(error = "late failure")),
            compare(original, faster, faster, original.copy(stable = false)),
            compare(original, faster, faster, original.copy(milliseconds = listOf(listOf(1.0)))),
            compare(original, faster, faster, original.copy(texts = listOf("only one"))),
        ) + listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).map { invalid ->
            compare(original, faster, faster, original.copy(milliseconds = listOf(listOf(100.0, invalid))))
        }
        cases.forEach { result ->
            assertTrue(result.rows.all { it.speedUp == null && it.fastest == null && it.slowest == null })
            assertNull(result.fastest)
            assertNull(result.recommended)
        }
    }

    @Test fun incompleteOrEmptyOutputsNeverWin() {
        val partial = compare(original, faster, original)
        assertNull(partial.rows.last().speedUp)
        assertNull(partial.fastest)
        val result = compare(original, faster, faster.copy(texts = listOf("", "table")), original)
        assertEquals(1, result.failureCount)
        assertNull(result.rows.last().totalMs)
        assertNull(result.rows.last().wordErrors)
        assertNull(result.recommended)
    }

    @Test fun timingsAloneCannotEstablishAccuracy() {
        val saved = listOf(original, faster, faster, original)
        val result = insightFor(model, saved, emptyList())
        assertEquals(faster.config, result.fastest!!.config)
        assertNull(result.recommended)
        assertTrue(result.rows.all { it.wordErrors == null })
        assertNull(insightFor(model, saved, listOf("", "")).recommended)
    }

    @Test fun fastestAndRecommendedMayDifferOnErrorsOrInstability() {
        val changed = faster.copy(texts = listOf("Where are the trees?", refs.last()))
        val safe = faster.copy(config = Config(Variant.DOTPROD, 2), milliseconds = listOf(listOf(140.0, 160.0)),
            texts = listOf("Where are the keys", refs.last()))
        val result = compare(original, changed, safe, safe, changed, original)
        assertEquals(changed.config, result.fastest!!.config)
        val recommended = checkNotNull(result.recommended)
        assertEquals(safe.config, recommended.config)
        assertEquals(1, recommended.sameTexts)
        assertEquals(0.0, recommended.wordErrors!!, 1e-9)
        val unstable = compare(original, faster, faster.copy(texts = safe.texts), original)
        assertFalse(unstable.fastest!!.steady)
        assertEquals(original.config, unstable.recommended!!.config)
    }

    @Test fun translationsUseShippedAsTheBaselineAndRequireUnchangedText() {
        val translator = Models.all.first { it.translation != null }
        val shipped = Run(Config(Variant.SHIPPED, translator.threads), listOf(List(4) { 200.0 }), List(4) { "نص" })
        val altered = Run(Config(Variant.BASELINE, translator.threads), listOf(List(4) { 100.0 }), List(4) { "نص جديد" })
        val saved = listOf(altered, shipped, shipped, altered)
        val result = insightFor(translator, saved, refs)
        assertEquals(shipped.config, result.baseline!!.config)
        assertEquals(altered.config, result.fastest!!.config)
        assertEquals(shipped.config, result.recommended!!.config)
        assertTrue(result.rows.all { it.wordErrors == null })
        assertNull(insightFor(translator, listOf(altered, altered), refs).baseline)

        // Single-config CT2 (Melser v67 EN->ES) reports a baseline time with no false speedup.
        val melser = Models.all.single { it.id == "ct2-melser-v67-en-es" }
        val melserRun = Run(Config(Variant.SHIPPED, 2), listOf(List(4) { 40.0 }), List(4) { "Hola" }, identity = melser.identity)
        val melserInsight = insightFor(melser, listOf(melserRun, melserRun), refs)
        assertEquals(160.0, melserInsight.baseline!!.totalMs!!, 1e-9)
        assertNull(melserInsight.recommended)
        assertEquals(0, melserInsight.failureCount)

        // Marian ONNX compares thread counts against SHIPPED-t4 and requires identical text.
        val marian = Models.all.single { it.id == "marian-en-es" }
        val t4 = Run(Config(Variant.SHIPPED, 4), listOf(List(4) { 100.0 }), List(4) { "Hola" }, identity = marian.identity)
        val t2 = Run(Config(Variant.SHIPPED, 2), listOf(List(4) { 50.0 }), List(4) { "Hola" }, identity = marian.identity)
        val marianInsight = insightFor(marian, listOf(t4, t2, t2, t4), refs)
        assertEquals(2.0, marianInsight.recommended!!.speedUp!!, 1e-9)
        assertEquals(Config(Variant.SHIPPED, 2), marianInsight.recommended!!.config)
    }
}
