package com.sal7one.hearth.bench

import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.hearth.core.models.AndroidGgufSpeechCatalog
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.transiber.models.SpeechDownloads
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class BenchTest {
    @get:Rule val temp = TemporaryFolder()
    private val oldPhone = setOf("fp", "asimd")
    private val dotPhone = oldPhone + setOf("crc32", "atomics", "asimdrdm", "asimddp")
    private val newPhone = dotPhone + "i8mm"
    private fun model(id: String) = Models.all.single { it.id == id }
    private fun run(config: Config, vararg ms: Double, texts: List<String> = listOf("a", "b"), error: String? = null) =
        Run(config, listOf(ms.toList()), texts, error = error)

    @Test fun modelsUseTheAppsPins() {
        val modelSources = File("../app/src/main/java/com/sal7one/transiber/models").listFiles()!!
            .filter { it.name.endsWith("Downloads.kt") || it.name == "SpeechComponents.kt" }
            .joinToString("\n") { it.readText() } +
            File("../docs/models/tinyasr.json").readText() +
            File("../app/src/main/java/com/sal7one/transiber/translation/MarianPackage.kt").readText()

        Models.all.forEach { benchModel ->
            when {
                benchModel.translation != null -> {
                    val spec = TranslationCatalog.models.single { it.id == benchModel.id }
                    assertEquals(listOf(ModelFile("model", spec.fileName, spec.url, spec.bytes, spec.sha256)), benchModel.files)
                }
                benchModel.ct2 != null -> {
                    val spec = checkNotNull(Ct2Catalog.find(benchModel.id))
                    val archive = spec.archive
                    if (archive != null) {
                        assertEquals(listOf(ModelFile("archive", archive.url.substringAfterLast('/'), archive.url, archive.bytes, archive.sha256)), benchModel.files)
                    } else {
                        assertEquals(spec.files.map { ModelFile(it.name, "${spec.id}-${it.name}", it.url, it.bytes, it.sha256) }, benchModel.files)
                    }
                }
                benchModel.marian -> {
                    val tree = checkNotNull(benchModel.treeSha256)
                    assertTrue(benchModel.id, tree in modelSources)
                    benchModel.files.forEach { part ->
                        assertTrue(part.name, part.sha256 in modelSources && "${part.bytes}" in modelSources)
                        assertTrue(part.url, Regex("/resolve/([0-9a-f]{40})/").find(part.url)!!.groupValues[1] in modelSources)
                    }
                }
                else -> benchModel.files.forEach { part ->
                    val speechPin = AndroidGgufSpeechCatalog.find(benchModel.id)?.takeIf { it.sha256 == part.sha256 }?.id
                        ?: GgufSpeechCatalog.all.singleOrNull { entry -> entry.sha256 == part.sha256 }?.id
                        ?: TsttCatalog.models.singleOrNull { entry -> entry.sha256 == part.sha256 }?.id
                    if (speechPin != null) {
                        val app = checkNotNull(SpeechDownloads.find(speechPin))
                        assertEquals(ModelFile("model", app.fileName, app.url, app.bytes, app.sha256), part)
                        return@forEach
                    }
                    if (part.role == "archive") {
                        assertTrue(part.name, part.sha256 in modelSources && "${part.bytes}" in modelSources)
                        assertTrue(part.url, part.url.startsWith("https://"))
                        return@forEach
                    }
                    assertTrue(part.name, part.sha256 in modelSources && part.name in modelSources && "${part.bytes}" in modelSources)
                    assertTrue(part.url, Regex("/resolve/([0-9a-f]{40})/").find(part.url)!!.groupValues[1] in modelSources)
                }
            }
        }
        assertEquals(Models.all.size, Models.all.map { it.id }.toSet().size)
    }

    @Test fun benchAlignsWithEveryMainAppEnglishSpeechAndTranslationEngine() {
        val ids = Models.all.map { it.id }.toSet()

        // Every English-capable model in SpeechDownloads, TsttCatalog, and TinyAsrCatalog is present.
        val expectedEnglishSpeech = SpeechDownloads.all
            .filter { "en" in it.profile.capabilities.sourceLanguages }
            .map { it.profile.id }.toSet() +
            TinyAsrCatalog.packs.filter { "en" in it.languages }.map { it.id } +
            setOf(SpeechProfile.AUDAR_ASR_V1_FLASH.id, SpeechProfile.COHERE_NEMOTRON_SPEAKERS.id)
        for (speechId in expectedEnglishSpeech) {
            assertTrue("Missing main-app English speech model in Bench: $speechId", speechId in ids)
        }

        // Every GGUF translation family in TranslationCatalog is represented.
        val appGgufFamilies = TranslationCatalog.models.map { it.family }.toSet()
        val benchGgufFamilies = Models.all.mapNotNull { it.translation?.family }.toSet()
        assertEquals(appGgufFamilies, benchGgufFamilies)

        // Every English- or Arabic-source CTranslate2 package in Ct2Catalog is present (including Melser v67 EN->ES).
        val expectedCt2 = Ct2Catalog.models.filter { it.supports("en", "ar") || it.supports("en", "es") || it.supports("ar", "en") }.map { it.id }.toSet()
        assertEquals(expectedCt2, Models.all.filter { it.ct2 != null }.map { it.id }.toSet())
        val melser = model("ct2-melser-v67-en-es")
        assertEquals("en", melser.language)
        assertEquals("es", melser.targetLanguage)
        assertEquals("libtransiber_ct2", melser.library)
        assertEquals(listOf(Config(Variant.SHIPPED, 2)), melser.plan(newPhone))

        // Representative Marian ONNX pairs cover EN->AR, AR->EN, EN->ES.
        for ((id, pair) in listOf("marian-en-ar" to ("en" to "ar"), "marian-ar-en" to ("ar" to "en"), "marian-en-es" to ("en" to "es"))) {
            val marian = model(id)
            assertTrue(marian.marian)
            assertEquals(pair.first, marian.language)
            assertEquals(pair.second, marian.targetLanguage)
            assertEquals(listOf(4, 2, 3, 6, 8).map { Config(Variant.SHIPPED, it) }, marian.plan(newPhone, 8))
            assertEquals(listOf(Config(Variant.SHIPPED, 4), Config(Variant.SHIPPED, 2)), marian.planFor(RunMode.QUICK, newPhone, 8))
        }

        // No filename checksum conflicts across the entire USB catalog.
        val seen = mutableMapOf<String, String>()
        for (entry in Models.all) for (file in entry.files) {
            val prev = seen.putIfAbsent(file.name, file.sha256)
            if (prev != null) assertEquals("Conflicting hash for shared filename ${file.name}", prev, file.sha256)
        }

        // Shipped ARM64 native libraries referenced by Bench exist in common-jni.
        val jniLibs = File("../common-jni/src/main/jniLibs/arm64-v8a")
        for (lib in listOf("libtransiber_ct2.so", "libhearth_transcribe_cpp_i8mm_q8.so", "libhearth_nemotron_i8mm_q8.so", "libhearth_tstt.so")) {
            assertTrue("Missing shipped ARM64 library: $lib", File(jniLibs, lib).isFile)
        }
    }

    @Test fun shippedI8mmQ8BuildsRunOnlyForVerifiedQ8Models() {
        for (id in listOf("cohere-transcribe-2.0-nano-q8", "nemotron-3.5-asr-0.6b")) {
            val entry = model(id)
            assertTrue(id, entry.hasShippedI8mmQ8)
            assertTrue(id, Variant.I8MM_Q8 in entry.plan(newPhone).map { it.variant })
            assertFalse(id, Variant.I8MM_Q8 in entry.plan(dotPhone).map { it.variant })
            assertFalse(id, Variant.I8MM_Q8 in entry.plan(oldPhone).map { it.variant })
            assertEquals(id, listOf(Config(Variant.BASELINE, entry.threads), Config(Variant.I8MM_Q8, entry.threads)),
                entry.planFor(RunMode.QUICK, newPhone, 8))
            assertEquals(id, listOf(Config(Variant.BASELINE, entry.threads), Config(Variant.DOTPROD, entry.threads)),
                entry.planFor(RunMode.QUICK, dotPhone, 8))
        }
        for (other in Models.all.filterNot { it.hasShippedI8mmQ8 }) {
            assertFalse(other.id, Variant.I8MM_Q8 in other.plan(newPhone).map { it.variant })
        }
    }

    @Test fun multiFileDirectoryStagingVerifiesCanonicalFilesAndRejectsCorruption() {
        val rawA = "model-bytes".toByteArray()
        val rawB = "spm-bytes".toByteArray()
        fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        val srcDir = temp.newFolder("src")
        val fA = File(srcDir, "marian-test-source.spm").apply { writeBytes(rawA) }
        val fB = File(srcDir, "marian-test-tokenizer.json").apply { writeBytes(rawB) }
        val stagedExpected = ModelIntegrity.stageDirectory(temp.newFolder("ref"), "ref") { sink ->
            sink.addFile("source.spm", fA.inputStream())
            sink.addFile("tokenizer.json", fB.inputStream())
        }
        val treeHash = checkNotNull(stagedExpected.digest).hex
        val partA = ModelFile("source.spm", fA.name, "https://example.org/a", rawA.size.toLong(), sha(rawA))
        val partB = ModelFile("tokenizer.json", fB.name, "https://example.org/b", rawB.size.toLong(), sha(rawB))
        val fakeMarian = BenchModel("marian-test", "Marian Test", Kind.TRANSLATION, listOf(partA, partB),
            "libcommon_jni", language = "en", threads = 4, targetLanguage = "es", marian = true, treeSha256 = treeHash)
        val archives = BenchArchives(temp.newFolder("expanded"))
        runBlocking { archives.prepareFiles(fakeMarian, mapOf(partA to fA, partB to fB)) }
        val dir = checkNotNull(archives.paths(fakeMarian)["model"])
        assertTrue(File(dir, "source.spm").isFile)
        assertTrue(File(dir, "tokenizer.json").isFile)
        // Corrupting a staged file must fail re-verification on next prepareFiles.
        File(dir, "source.spm").writeText("tampered")
        assertThrows(Exception::class.java) {
            runBlocking { archives.prepareFiles(fakeMarian, mapOf(partA to fA, partB to fB)) }
        }
    }

    @Test fun tsttUsesItsOwnPinnedWeightsAndOneDispatchingLibrary() {
        val ids = mapOf(
            "tstt-parakeet-110m" to ("accurate.q8.tstt" to 116518407L),
            "tstt-conformer-small" to ("tiny.q8.tstt" to 13939686L),
            "tstt-cohere-nano-q8" to ("cohere_nano.q8.tstt" to 445565308L),
        )
        val alternatives = Models.all.filter { it.tstt }
        assertEquals(ids.keys, alternatives.map { it.id }.toSet())
        for (model in alternatives) {
            val part = model.files.single()
            assertEquals(ids.getValue(model.id), part.name to part.bytes)
            assertEquals("https://github.com/spelabs-ai/tstt/releases/download/v0.5.0/${part.name}", part.url)
            assertTrue(part.sha256.matches(Regex("[0-9a-f]{64}")))
            assertEquals(1, Models.all.count { m -> m.files.any { it.sha256 == part.sha256 } })
            assertEquals("tstt", model.profile?.backend?.id)
            assertEquals(model.profile, SpeechDownloads.find(model.id)?.profile)
            assertEquals("libhearth_tstt", model.library)
            assertEquals(listOf(4, 2), model.planFor(RunMode.QUICK, oldPhone, 8).map { it.threads })
            assertTrue(model.plan(newPhone).all { it.variant == Variant.BASELINE })
        }
    }

    @Test fun speedupsNeverMixExportsImplementationsOrUnknownLegacyWeights() {
        val standard = Config(Variant.BASELINE, 4)
        val next = Config(Variant.BASELINE, 2)
        val plan = listOf(standard, next)
        val pinned = model("tstt-parakeet-110m").identity
        val base = run(standard, 100.0, 100.0).copy(identity = pinned)
        val faster = run(next, 50.0, 50.0).copy(identity = pinned)
        assertEquals(base, Run.parse(JSONObject(base.json().toString())))
        assertEquals(2.0, Report.rows(plan, listOf(base, faster)).last().speedUp!!, 0.0)
        for (other in listOf(null, pinned.copy(implementation = "other"), model("tstt-cohere-nano-q8").identity)) {
            val rows = Report.rows(plan, listOf(base, faster.copy(identity = other)))
            assertTrue(rows.all { it.speedUp == null })
        }
    }

    @Test fun automaticCpuEnginesNeverTryToLoadNonexistentLibraries() {
        val onnx = Models.all.filter { it.onnx }
        assertEquals(6, onnx.size)
        for (entry in onnx) {
            assertEquals("libhearth_qwen", entry.library)
            assertTrue(entry.plan(newPhone).all { it.variant == Variant.BASELINE })
            assertEquals(listOf(4, 2), entry.planFor(RunMode.QUICK, newPhone, 8).map { it.threads })
        }
        assertEquals(listOf(Config(Variant.BASELINE, null)), model("vosk-small-en-us-0.15").plan(newPhone))
        for (id in listOf("tinyasr-en-es-it-pt", "tinyasr-en-ru-uk", "tinyasr-en-fa", "tinyasr-en-km", "tinyasr-uz")) {
            val tiny = model(id)
            assertEquals("tinyasr", tiny.profile?.backend?.id)
            assertEquals(listOf("model", "frontend"), tiny.files.map { it.role })
            assertTrue(tiny.plan(newPhone).all { it.variant == Variant.BASELINE })
            assertEquals(listOf(4, 2), tiny.planFor(RunMode.QUICK, newPhone, 8).map { it.threads })
        }
    }

    @Test fun parakeetSweepsOnlyThreadsAndCohereQuantizationsHaveDistinctPins() {
        for (id in listOf("parakeet-tdt-ctc-110m", "parakeet-unified-en-0.6b")) {
            val entry = model(id)
            assertEquals("parakeet", entry.profile?.backend?.id)
            assertEquals("libhearth_parakeet", entry.library)
            assertEquals(listOf(4, 2, 3, 6, 8).map { Config(Variant.BASELINE, it) }, entry.plan(newPhone, 8))
            assertEquals(listOf(4, 2), entry.planFor(RunMode.QUICK, newPhone, 8).map { it.threads })
        }
        val four = model("cohere-transcribe-2.0-nano")
        val eight = model("cohere-transcribe-2.0-nano-q8")
        assertEquals(four.library, eight.library)
        assertEquals(four.profile?.backend, eight.profile?.backend)
        assertTrue(four.files.single().sha256 != eight.files.single().sha256)
        assertTrue(four.bytes < eight.bytes)
    }

    @Test fun aPhoneOnlyRunsBuildsItsProcessorSupports() {
        fun variants(id: String, cpu: Set<String>) = model(id).plan(cpu).map { it.variant }.toSet()
        assertEquals(setOf(Variant.BASELINE), variants("owsm-v4-base-102m", oldPhone))
        assertEquals(setOf(Variant.BASELINE, Variant.DOTPROD, Variant.DOTPROD_REPACK), variants("owsm-v4-base-102m", dotPhone))
        assertTrue(Variant.I8MM_REPACK in variants("owsm-v4-base-102m", newPhone))
        assertEquals(setOf(Variant.BASELINE, Variant.DOTPROD, Variant.I8MM, Variant.VULKAN), variants("whisper-tiny-q5_1", newPhone))
    }

    @Test fun plansStartWithTodaysHearthAndRepeatNothing() = Models.all.forEach { model ->
        val plan = model.plan(newPhone)
        assertEquals(model.id, if (model.kind == Kind.TRANSLATION) Variant.SHIPPED else Variant.BASELINE, plan.first().variant)
        assertEquals(model.id, model.threads, plan.first().threads)
        assertEquals(model.id, plan.size, plan.map { it.id }.toSet().size)
        if (model.threads == null) assertTrue(model.id, plan.all { it.threads == null })
        assertTrue(model.id, model.plan(newPhone, cores = 6).drop(1).none { it.threads == 8 && it.variant == Variant.DOTPROD && model.threads != 8 })
    }

    @Test fun speedUpComparesMediansWithToday() {
        val today = Config(Variant.BASELINE, 4); val dot = Config(Variant.DOTPROD, 4)
        val rows = Report.rows(listOf(today, dot), listOf(run(today, 100.0, 300.0), run(dot, 50.0, 150.0, texts = listOf("a", "c")),
            run(dot, 40.0, 160.0, texts = listOf("a", "c")), run(today, 100.0, 300.0)))
        assertEquals(1.0, rows[0].speedUp!!, 0.0)
        assertEquals(2.0, rows[1].speedUp!!, 1e-9)
        assertEquals(1, rows[1].sameTexts)
        assertEquals(2.0, rows[1].slowest!!, 1e-9)
        assertNull("one pass has no spread", Report.rows(listOf(today), listOf(run(today, 1.0, 1.0)))[0].slowest)
        assertTrue(rows[1].steady)
    }

    @Test fun aFailedBuildHasNoSpeed() {
        val today = Config(Variant.BASELINE, 4); val gpu = Config(Variant.VULKAN, 4)
        val rows = Report.rows(listOf(today, gpu), listOf(run(today, 1.0, 1.0), run(gpu, 0.1, 0.1), run(gpu, error = "crashed")))
        assertNull(rows[1].speedUp); assertNull(rows[1].totalMs); assertEquals("crashed", rows[1].error)
        assertNull("no baseline, no claim", Report.rows(listOf(today, gpu), listOf(run(today, error = "x"), run(gpu, 1.0, 1.0)))[1].speedUp)
    }

    @Test fun wordErrorsIgnoreCaseAndPunctuation() {
        assertEquals(0.0, Report.wordErrorRate(listOf("needless to say"), listOf("Needless, to say.")), 0.0)
        assertEquals(0.5, Report.wordErrorRate(listOf("one two three four"), listOf("one too three")), 1e-9)
    }

    @Test fun runsSurviveSaving() {
        val run = Run(Config(Variant.I8MM_Q8, null), listOf(listOf(1.5, 2.0)), listOf("نص"), false, "CPU", 3.0, 4, 5, "0-3", 1, 2, null)
        assertEquals(run, Run.parse(JSONObject(run.json().toString())))
        assertEquals("boom", Run.parse(run.copy(error = "boom").json()).error)
    }

    @Test fun quietClipsAreRaisedAndLoudOnesKept() {
        fun wav(peak: Int) = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(22, 1); putInt(24, 16000); putShort(34, 16); put(36, 'd'.code.toByte()); put(37, 'a'.code.toByte()); put(38, 't'.code.toByte()); put(39, 'a'.code.toByte())
            putInt(16, 16); putInt(40, 4); putShort(44, peak.toShort()); putShort(46, (-peak).toShort())
        }.array()
        assertEquals(29491, Material.pcm(wav(100))[0].toInt())
        assertEquals(20000, Material.pcm(wav(20000))[0].toInt())
    }
}
