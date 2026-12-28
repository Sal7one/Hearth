package com.sal7one.transiber.benchmark

import org.junit.Assert.*
import org.junit.Test

class BenchmarkPresetsTest {
    @Test fun englishArm64OffersFastStreamingBalancedAndAccuracyWithoutChangingOtherLanguages() {
        val choices = BenchmarkPresets.forPair("en", "es", supportsArm64Speech = true)
        assertEquals(listOf("parakeet-tdt-ctc-110m", "tinyasr-en-es-it-pt", "parakeet-unified-en-0.6b"),
            choices.map { it.speech?.id })
        assertTrue(BenchmarkPresets.forPair("en", "es", false).none { it.speech?.id?.startsWith("parakeet") == true })
        for (language in listOf("es", "zh", "ru", "ar"))
            assertEquals(BenchmarkPresets.forPair(language, "en", false), BenchmarkPresets.forPair(language, "en", true))
    }

    @Test fun onlySuggestsCatalogModelsSupportingTheSelectedPair() {
        val englishArabic = BenchmarkPresets.forPair("en", "ar")
        assertEquals("moonshine-tiny-en-v2", englishArabic[0].speech?.id)
        assertEquals("marian-en-ar", englishArabic[0].translation?.id)
        assertEquals("hy-mt2-q4", englishArabic[2].translation?.id)
        val russianArabic = BenchmarkPresets.forPair("ru", "ar")
        assertEquals(if (com.sal7one.transiber.models.SpeechArtifactCatalog.find("phonon-2.5") != null)
            "phonon-2.5" else "omnilingual-ctc-300m-v2-int8", russianArabic[0].speech?.id)
        assertEquals("marian-ru-ar-via-en", russianArabic[0].translation?.id)
        assertEquals("qwen3-asr-0.6b", russianArabic[1].speech?.id)
        assertEquals("nemotron-3.5-asr-0.6b", russianArabic[2].speech?.id)
        assertTrue(BenchmarkPresets.forPair("en", "en").all { it.translation == null })
    }

    @Test fun multilingualPhononSuggestionsNeverAdvertiseArabicOrChineseRecognition() {
        listOf("ar", "zh").forEach { source ->
            assertTrue(BenchmarkPresets.forPair(source, "en").none { it.speech?.id == "phonon-2.5" })
        }
        com.sal7one.transiber.models.SpeechArtifactCatalog.find("phonon-2.5")?.let { artifact ->
            assertEquals(25, artifact.languages.size)
            listOf("ru", "el", "mt", "sl").forEach { source ->
                assertEquals(artifact.id, BenchmarkPresets.forPair(source, "ar").first().speech?.id)
            }
        }
    }

    @Test fun comparisonsIgnoreDifferentInputDeviceErrorsAndEmptyOutput() {
        val runs = listOf(
            result("slow-good", 300.0, 0.1, 4),
            result("fast-ok", 100.0, 0.3, 3),
            result("medium-best", 200.0, 0.0, 2),
            result("empty", 1.0, 0.0, 1).copy(texts = listOf("")),
            result("failed", 1.0, 0.0, 1).copy(error = "native failure"),
            result("other-input", 1.0, 0.0, 1).copy(inputHash = "another"),
            result("other-device", 1.0, 0.0, 1).copy(device = "another"),
        )
        val leaders = requireNotNull(BenchmarkComparison.latest(runs, "en", ""))
        assertEquals(3, leaders.candidates.size)
        assertEquals("fast-ok", leaders.fastest?.identity)
        assertEquals("medium-best", leaders.mostAccurate?.identity)
        assertEquals("medium-best", leaders.balanced?.identity)
    }

    @Test fun noReferenceNeverProducesAnAccuracyClaim() {
        val leaders = requireNotNull(BenchmarkComparison.latest(listOf(
            result("one", 100.0, null, 2), result("two", 200.0, null, 1)), "en", ""))
        assertNull(leaders.mostAccurate)
        assertNull(leaders.balanced)
        assertEquals("one", leaders.fastest?.identity)
    }

    @Test fun oldAndNewTimingProtocolsNeverCompete() {
        val new = result("new", 100.0, 0.20, 3).copy(protocolVersion = 2)
        val old = result("old", 10.0, 0.01, 2)
        val leaders = requireNotNull(BenchmarkComparison.latest(listOf(new, old), "en", ""))
        assertEquals(listOf("new"), leaders.candidates.map { it.identity })
        assertEquals(10.0, BenchmarkTableModel.audioSpeed(new)!!, 0.0001)
        assertEquals(2, BenchmarkResult.from(new.json()).protocolVersion)
        val legacy = org.json.JSONObject(old.json().toString()).apply { remove("protocolVersion") }
        assertEquals(1, BenchmarkResult.from(legacy).protocolVersion)
    }

    @Test fun tableSortsTimesAndPutsMissingReferenceLast() {
        val slowAccurate = result("slow-accurate", 300.0, 0.05, 3).copy(loadMs = 10.0)
        val fastUnscored = result("fast-unscored", 100.0, null, 2).copy(loadMs = 30.0)
        val middle = result("middle", 200.0, 0.20, 1).copy(loadMs = 20.0)
        val rows = listOf(slowAccurate, fastUnscored, middle)
        assertEquals(listOf("fast-unscored", "middle", "slow-accurate"),
            BenchmarkTableModel.sorted(rows, BenchmarkTableSort.WARM).map { it.identity })
        assertEquals(listOf("slow-accurate", "middle", "fast-unscored"),
            BenchmarkTableModel.sorted(rows, BenchmarkTableSort.LOAD).map { it.identity })
        assertEquals(listOf("slow-accurate", "middle", "fast-unscored"),
            BenchmarkTableModel.sorted(rows, BenchmarkTableSort.QUALITY).map { it.identity })
        assertEquals(listOf("slow-accurate", "fast-unscored", "middle"),
            BenchmarkTableModel.sorted(rows, BenchmarkTableSort.RECENT).map { it.identity })
        assertEquals(0.95, BenchmarkTableModel.qualityScore(slowAccurate)!!, 0.00001)
        assertNull(BenchmarkTableModel.qualityScore(fastUnscored))
        val translation = slowAccurate.copy(target = "ar", wordErrorRate = null, translationChrf = 0.72)
        assertEquals(0.72, BenchmarkTableModel.qualityScore(translation)!!, 0.00001)
    }

    private fun result(id: String, warm: Double, wer: Double?, timestamp: Long) = BenchmarkResult(
        runId = id, timestamp = timestamp, model = id, identity = id, route = "speech",
        inputHash = "same", source = "en", target = "", audioMs = 1000,
        loadMs = 1.0, computeMs = listOf(warm, warm, warm), texts = listOf("spoken"),
        runtime = "test", firstTextMs = listOf(warm), device = "device", wordErrorRate = wer, referenceText = if (wer == null) null else "spoken",
    )
}
