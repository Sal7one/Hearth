package com.sal7one.common_jni.speech

import com.sal7one.common_jni.createTestSymlink
import kotlinx.coroutines.*
import com.sal7one.hearth.core.models.AndroidGgufSpeechCatalog
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SpeechFoundationTest {
    private fun packageDir(): File {
        val root = Files.createTempDirectory("speech-package").toFile()
        File(root, "model.gguf").writeBytes("GGUF-fixture".toByteArray())
        manifest(root)
        return root
    }
    private fun manifest(root: File): JSONObject {
        val model = File(root, "model.gguf")
        val sha = MessageDigest.getInstance("SHA-256").digest(model.readBytes()).joinToString("") { "%02x".format(it) }
        return JSONObject().put("schemaVersion", 1).put("profile", "nemotron-3.5-asr-0.6b")
            .put("roles", JSONObject().put("model", "model.gguf"))
            .put("files", JSONArray().put(JSONObject().put("path", "model.gguf").put("bytes", model.length()).put("sha256", sha)))
            .also { File(root, SpeechModelPackage.MANIFEST).writeText(it.toString()) }
    }
    private inline fun withPackage(body: (File) -> Unit) {
        val root = packageDir()
        try { body(root) } finally { root.deleteRecursively() }
    }
    private fun rejects(part: String, block: () -> Unit) {
        try { block(); fail("Expected rejection: $part") } catch (e: Exception) { assertTrue(e.toString(), e.toString().contains(part)) }
    }

    @Test fun verifiedPackageResolvesModelAndHash() = withPackage { root ->
        val pkg = SpeechModelPackage.verify(root)
        assertEquals(SpeechProfile.NEMOTRON_3_5_ASR_0_6B, pkg.profile)
        assertEquals(File(root, "model.gguf").absolutePath, pkg.path("model"))
        assertEquals(64, pkg.manifestSha256.length)
        assertEquals(12, pkg.sizeBytes)
        assertFalse(pkg.allowI8mm)
    }
    @Test fun onlyTheTwoPublisherDigestsOptIntoPackedQ8() {
        for (profile in listOf(SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8, SpeechProfile.NEMOTRON_3_5_ASR_0_6B)) {
            val pin = checkNotNull(AndroidGgufSpeechCatalog.find(profile.id))
            assertTrue(SpeechModelPackage.isPackedQ8(profile, pin.bytes, pin.sha256))
            assertFalse(SpeechModelPackage.isPackedQ8(profile, pin.bytes, "0".repeat(64)))
            assertFalse(SpeechModelPackage.isPackedQ8(profile, pin.bytes - 1, pin.sha256))
            assertFalse(SpeechModelPackage.isPackedQ8(SpeechProfile.COHERE_TRANSCRIBE_2_NANO, pin.bytes, pin.sha256))
        }
    }
    @Test fun customNemotronCannotEnablePackedQ8ThroughItsManifest() = withPackage { root ->
        val json = manifest(root).put("allowI8mm", true)
        File(root, SpeechModelPackage.MANIFEST).writeText(json.toString())
        val driver = FakeDriver()
        runBlocking { SpeechRuntime { driver }.open(root).close() }
        assertFalse(driver.config!!.getBoolean("allowI8mm"))
    }
    @Test fun pinnedGgufProfilesRejectSubstitutedWeightsEvenWhenTheManifestMatches() = withPackage { root ->
        for (profile in listOf(SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN,
            SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8)) {
            val pin = checkNotNull(GgufSpeechCatalog.find(profile.id))
            assertEquals(profile, SpeechProfile.fromId(pin.id))
            assertEquals(profile.capabilities.sourceLanguages, pin.languages)
            // The package uses a custom filename and the digest of the actual fixture.
            val json = manifest(root).put("profile", profile.id)
            val file = File(root, SpeechModelPackage.MANIFEST)
            file.writeText(json.toString())
            rejects("Wrong GGUF") { SpeechModelPackage.verify(root) }
            // A correct published size alone must not authorize this file.
            json.getJSONArray("files").getJSONObject(0).put("bytes", pin.bytes)
            file.writeText(json.toString())
            rejects("Wrong GGUF") { SpeechModelPackage.verify(root) }
            // A forged published digest still has to match the actual bytes.
            json.getJSONArray("files").getJSONObject(0).put("sha256", pin.sha256)
            file.writeText(json.toString())
            rejects("wrong size") { SpeechModelPackage.verify(root) }
        }
        // Existing custom Nano imports retain their original profile and integrity checks.
        val original = SpeechProfile.COHERE_TRANSCRIBE_2_NANO
        File(root, SpeechModelPackage.MANIFEST).writeText(manifest(root).put("profile", original.id).toString())
        assertEquals(original, SpeechModelPackage.verify(root).profile)
    }
    @Test fun parakeetResolvesEnglishOnCpuWithoutPromisingPartialResults() {
        val driver = FakeDriver().apply {
            probeResponse = """{"available":true,"revision":"fixture","backend":"parakeet","acceleration":"cpu","abiVersion":2,"speakerLabelLimit":0}"""
        }
        val runtime = SpeechRuntime { driver }
        for (profile in listOf(SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN)) {
            assertEquals(SpeechBackend.PARAKEET, profile.backend)
            assertEquals("en", profile.runtimeSourceLanguage("auto"))
            assertEquals("en", profile.runtimeSourceLanguage("en_US"))
            assertEquals(setOf("en"), profile.capabilities.sourceLanguages)
            assertTrue(profile.capabilities.sourceLanguageHints.isEmpty())
            assertEquals(SpeechStreamingKind.UTTERANCE_WINDOWED, profile.capabilities.streaming)
            assertFalse(profile.capabilities.partialResults)
            SpeechOptions(numThreads = 4).validate(profile)
            rejects("source-language") { SpeechOptions(sourceLanguage = "es").validate(profile) }
            assertTrue(runtime.availability(profile).available)
            assertEquals("parakeet" to "cpu", driver.probed)
            assertFalse(runtime.availability(profile, SpeechAcceleration.VULKAN).available)
            assertFalse(runtime.availability(profile, SpeechAcceleration.OPENCL).available)
        }
    }
    @Test fun corruptionIsNotAcceptedAsAWorkingModel() = withPackage { root ->
        File(root, "model.gguf").writeText("GGUF-altered")
        rejects("SHA-256") { SpeechModelPackage.verify(root) }
    }
    @Test fun tsttCatalogUsesCpuFinalsAndOnlyCohereAcceptsLanguageHints() {
        val driver = FakeDriver().apply {
            probeResponse = """{"available":true,"revision":"fixture","backend":"tstt","acceleration":"cpu","abiVersion":2,"speakerLabelLimit":0}"""
        }
        val runtime = SpeechRuntime { driver }
        assertEquals(setOf("tstt-parakeet-110m", "tstt-conformer-small", "tstt-cohere-nano-q8"),
            TsttCatalog.models.map { it.id }.toSet())
        assertNull(TsttCatalog.find(SpeechProfile.PARAKEET_110M.id))
        for (profile in SpeechProfile.entries.filter { it.backend == SpeechBackend.TSTT }) {
            val pin = checkNotNull(TsttCatalog.find(profile.id))
            assertEquals(profile, pin.profile)
            assertTrue(pin.filename.endsWith(".tstt"))
            assertTrue(pin.url.endsWith("/v0.5.0/${pin.filename}"))
            assertTrue(runtime.availability(profile).available)
            assertEquals("tstt" to "cpu", driver.probed)
            assertFalse(runtime.availability(profile, SpeechAcceleration.VULKAN).available)
            assertFalse(runtime.availability(profile, SpeechAcceleration.OPENCL).available)
            assertEquals(SpeechStreamingKind.UTTERANCE_WINDOWED, profile.capabilities.streaming)
            assertFalse(profile.capabilities.partialResults)
            SpeechOptions(sourceLanguage = "en", numThreads = 4).validate(profile)
            if (profile == SpeechProfile.TSTT_COHERE_NANO_Q8) {
                assertEquals(SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8.capabilities, profile.capabilities)
                assertEquals(14, pin.languages.size)
                assertEquals("es", profile.runtimeSourceLanguage("es-MX"))
                assertTrue(profile.acceptsSource("zh"))
                assertFalse(profile.acceptsSource("ru"))
                rejects("source-language") { SpeechOptions().validate(profile) }
            } else {
                assertEquals(setOf("en"), pin.languages)
                assertTrue(profile.capabilities.sourceLanguageHints.isEmpty())
                assertEquals("en", profile.runtimeSourceLanguage("auto"))
                rejects("source-language") { SpeechOptions(sourceLanguage = "es").validate(profile) }
            }
        }
    }

    @Test fun tsttImportRejectsRenamedSwappedAndForgedModelsBeforeNativeCreation() = withPackage { root ->
        val file = File(root, SpeechModelPackage.MANIFEST)
        for (pin in TsttCatalog.models) {
            val json = manifest(root).put("profile", pin.id)
            fun reject(message: String) {
                file.writeText(json.toString())
                rejects(message) { SpeechModelPackage.verify(root) }
            }
            reject("one pinned tstt")
            val roles = json.getJSONObject("roles").put("model", pin.filename)
            val entry = json.getJSONArray("files").getJSONObject(0).put("path", pin.filename)
            reject("Wrong tstt model")
            entry.put("bytes", pin.bytes)
            reject("Wrong tstt model")
            entry.put("sha256", pin.sha256)
            reject("wrong size")
            roles.put("encoder", pin.filename)
            reject("one pinned tstt")
            roles.remove("encoder")
            json.getJSONArray("files").put(entry)
            reject("one pinned tstt")
        }
        // Forging both manifest and length for the smallest export must fail its digest.
        val pin = checkNotNull(TsttCatalog.find("tstt-conformer-small"))
        val json = manifest(root).put("profile", pin.id)
        json.getJSONObject("roles").put("model", pin.filename)
        json.getJSONArray("files").getJSONObject(0).put("path", pin.filename)
            .put("bytes", pin.bytes).put("sha256", pin.sha256)
        file.writeText(json.toString())
        java.io.RandomAccessFile(File(root, pin.filename), "rw").use { it.setLength(pin.bytes) }
        val driver = FakeDriver()
        rejects("SHA-256") { runBlocking { SpeechRuntime { driver }.open(root) } }
        assertNull(driver.config)
    }
    @Test fun rejectsUndeclaredSidecars() = withPackage { root ->
        File(root, "encoder.data").writeText("unverified")
        rejects("undeclared") { SpeechModelPackage.verify(root) }
    }
    @Test fun rejectsTraversalEvenWhenDigestIsCorrect() = withPackage { root ->
        val j = manifest(root)
        j.getJSONArray("files").getJSONObject(0).put("path", "../model.gguf")
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        rejects("relative") { SpeechModelPackage.verify(root) }
    }
    @Test fun rejectsMissingAndDuplicateAssets() = withPackage { root ->
        val j = manifest(root)
        j.getJSONArray("files").put(j.getJSONArray("files").getJSONObject(0))
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        rejects("Duplicate") { SpeechModelPackage.verify(root) }
        manifest(root); File(root, "model.gguf").delete()
        rejects("missing") { SpeechModelPackage.verify(root) }
    }
    @Test fun rejectsSymbolicLinks() = withPackage { root ->
        createTestSymlink(File(root, "alias"), File(root, "model.gguf"))
        rejects("Symbolic") { SpeechModelPackage.verify(root) }
    }
    @Test fun moonshineRequiresItsThreeDeclaredRolesAndRejectsOtherLanguages() = withPackage { root ->
        val j = manifest(root).put("profile", "moonshine-tiny-en-v2")
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        rejects("roles") { SpeechModelPackage.verify(root) }
        j.put("roles", JSONObject().put("model", "model.gguf").put("encoder", "model.gguf").put("decoder", "model.gguf"))
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        assertEquals(SpeechProfile.MOONSHINE_TINY_EN, SpeechModelPackage.verify(root).profile)
        SpeechOptions(sourceLanguage = "en").validate(SpeechProfile.MOONSHINE_TINY_EN)
        rejects("source-language") { SpeechOptions(sourceLanguage = "ru").validate(SpeechProfile.MOONSHINE_TINY_EN) }
    }
    @Test fun monolingualMoonshineProfilesResolveAutoBeforeNativeAndRejectWrongSource() = withPackage { root ->
        val expected = mapOf(
            "moonshine-tiny-en-v2" to "en", "moonshine-base-en-v2" to "en",
            "moonshine-base-ar-v2" to "ar", "moonshine-base-es-v2" to "es",
            "moonshine-tiny-ja-v2" to "ja", "moonshine-tiny-ko-v2" to "ko",
            "moonshine-base-ja-v2" to "ja", "moonshine-base-uk-v2" to "uk",
            "moonshine-base-vi-v2" to "vi", "moonshine-base-zh-v2" to "zh",
        )
        expected.forEach { (id, source) ->
            val j = manifest(root).put("profile", id).put("roles", JSONObject()
                .put("model", "model.gguf").put("encoder", "model.gguf").put("decoder", "model.gguf"))
            File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
            val profile = SpeechModelPackage.verify(root).profile
            assertEquals(source, profile.fixedSourceLanguage)
            assertEquals(setOf(source), profile.capabilities.sourceLanguages)
            assertTrue(profile.capabilities.sourceLanguageHints.isEmpty())
            assertTrue(profile.capabilities.languages.all { !it.canForce })
            assertEquals(SpeechStreamingKind.UTTERANCE_WINDOWED, profile.capabilities.streaming)
            assertFalse(profile.capabilities.partialResults)
            val wrongSource = if (source == "en") "ar" else "en"
            rejects("source-language") { SpeechOptions(sourceLanguage = wrongSource).validate(profile) }
            val driver = FakeDriver()
            runBlocking {
                val session = SpeechRuntime { driver }.open(root)
                try {
                    assertEquals("moonshine", driver.config!!.getString("backend"))
                    assertEquals(source, driver.config!!.getString("language"))
                    assertEquals(File(root, "model.gguf").absolutePath, driver.config!!.getString("decoder"))
                } finally { session.close() }
            }
            assertEquals(1, driver.destroyed.get())
        }
    }

    @Test fun transcribePsyKeepsRoutingDeclarationsSeparateFromLanguageDetection() = withPackage { root ->
        val j = manifest(root).put("profile", "transcribepsy-250m-eu-sub-q8")
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        val profile = SpeechModelPackage.verify(root).profile
        assertEquals(SpeechProfile.TRANSCRIBEPSY_250M_EU_SUB, profile)
        assertEquals(setOf("en", "nl", "fr", "de", "it", "pl", "pt", "es"), profile.capabilities.sourceLanguages)
        assertEquals(SpeechStreamingKind.UTTERANCE_WINDOWED, profile.capabilities.streaming)
        assertFalse(profile.capabilities.partialResults)
        assertTrue(profile.capabilities.configurableThreads)
        assertTrue(profile.capabilities.languages.all { !it.canForce })
        assertEquals("auto", profile.runtimeSourceLanguage("auto"))
        assertNull(profile.fixedSourceLanguage)
        SpeechOptions(sourceLanguage = "fr", numThreads = 2).validate(profile)
        rejects("source-language") { SpeechOptions(sourceLanguage = "ar").validate(profile) }
        val driver = FakeDriver()
        runBlocking {
            val session = SpeechRuntime { driver }.open(root, SpeechOptions(sourceLanguage = "fr", numThreads = 2))
            try {
                assertEquals("transcribepsy", driver.config!!.getString("backend"))
                assertEquals("fr", driver.config!!.getString("language"))
                assertEquals(2, driver.config!!.getInt("numThreads"))
            } finally { session.close() }
        }
        assertEquals(1, driver.destroyed.get())
    }
    @Test fun transcribePsyRejectsAHashedFileThatIsNotGguf() = withPackage { root ->
        File(root, "model.gguf").writeText("ONNX-fixture")
        val j = manifest(root).put("profile", "transcribepsy-250m-eu-sub-q8")
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        rejects("requires a GGUF") { SpeechModelPackage.verify(root) }
    }
    @Test fun newMultilingualProfilesVerifyCompleteGgufPackagesAndTruthfulLanguageControl() = withPackage { root ->
        val profiles = listOf(SpeechProfile.COHERE_ARABIC_07_2026, SpeechProfile.FUNASR_MLT_NANO_2512, SpeechProfile.VOXTRAL_MINI_REALTIME_2602)
        profiles.forEach { profile ->
            File(root, SpeechModelPackage.MANIFEST).writeText(manifest(root).put("profile", profile.id).toString())
            assertEquals(profile, SpeechModelPackage.verify(root).profile)
            assertTrue(profile.capabilities.sourceLanguages.containsAll(setOf("ar", "en")))
            assertEquals(SpeechStreamingKind.UTTERANCE_WINDOWED, profile.capabilities.streaming)
            val language = if (profile == SpeechProfile.VOXTRAL_MINI_REALTIME_2602) "auto" else "ar"
            SpeechOptions(sourceLanguage = language, acceleration = SpeechAcceleration.VULKAN).validate(profile)
            rejects("acceleration") { SpeechOptions(sourceLanguage = language, acceleration = SpeechAcceleration.OPENCL).validate(profile) }
        }
        assertFalse(SpeechProfile.COHERE_ARABIC_07_2026.acceptsSource("auto"))
        assertTrue(SpeechProfile.VOXTRAL_MINI_REALTIME_2602.acceptsSource("ar"))
        assertTrue(SpeechProfile.VOXTRAL_MINI_REALTIME_2602.capabilities.partialResults)
        assertTrue(SpeechProfile.VOXTRAL_MINI_REALTIME_2602.capabilities.sourceLanguageHints.isEmpty())
        rejects("source-language") { SpeechOptions().validate(SpeechProfile.COHERE_ARABIC_07_2026) }
        rejects("source-language") { SpeechOptions(sourceLanguage = "xx").validate(SpeechProfile.VOXTRAL_MINI_REALTIME_2602) }
        File(root, "model.gguf").writeText("ONNXfixture")
        File(root, SpeechModelPackage.MANIFEST).writeText(manifest(root).put("profile", SpeechProfile.COHERE_ARABIC_07_2026.id).toString())
        rejects("requires a GGUF") { SpeechModelPackage.verify(root) }
    }
    @Test fun speechGpuSelectionIsExplicitAndPreservesResolvedExecutionInformation() = withPackage { root ->
        File(root, SpeechModelPackage.MANIFEST).writeText(manifest(root).put("profile", "transcribepsy-250m-eu-sub-q8").toString())
        assertEquals(SpeechAcceleration.CPU, SpeechOptions().acceleration)
        SpeechProfile.entries.filter { it.backend !in setOf(SpeechBackend.TRANSCRIBEPSY, SpeechBackend.COHERE, SpeechBackend.COHERE_V2, SpeechBackend.FUNASR_MLT, SpeechBackend.VOXTRAL_REALTIME) }.forEach { profile ->
            rejects("Unsupported speech backend acceleration") { SpeechOptions(acceleration = SpeechAcceleration.VULKAN).validate(profile) }
        }
        runBlocking {
            val driver = FakeDriver().apply { execution = "TranscribePsy · mel: CPU · encoder: Vulkan0 · decoder: Vulkan0" }
            val session = SpeechRuntime { driver }.open(root, SpeechOptions(acceleration = SpeechAcceleration.VULKAN))
            try {
                assertEquals("vulkan", driver.config!!.getString("acceleration"))
                assertEquals(driver.execution, session.executionInfo)
                assertEquals("", driver.config!!.getString("gpuCacheDirectory"))
            } finally { session.close() }
            assertEquals(1, driver.destroyed.get())
            val openCl = FakeDriver()
            val cache = File(root.parentFile, root.name + "-gpu-cache")
            try {
                SpeechRuntime { openCl }.open(root, SpeechOptions(acceleration = SpeechAcceleration.OPENCL,
                    gpuCacheDirectory = cache)).close()
                assertTrue(cache.isDirectory)
                assertEquals(cache.canonicalPath, openCl.config!!.getString("gpuCacheDirectory"))
            } finally { cache.deleteRecursively() }
        }
    }
    @Test fun executionInfoFailuresReleaseTheAllocatedSpeechHandleExactlyOnce() = withPackage { root ->
        runBlocking {
            for (empty in listOf(false, true)) {
                val driver = FakeDriver().apply {
                    if (empty) execution = "" else infoFailure = IllegalStateException("GPU driver diagnostics failed")
                }
                try { SpeechRuntime { driver }.open(root); fail("Expected diagnostic failure") }
                catch (e: IllegalStateException) {
                    assertTrue(e.message.orEmpty().contains(if (empty) "empty execution" else "GPU driver"))
                }
                assertEquals(1, driver.destroyed.get())
            }
        }
    }

    @Test fun qwenRequiresEveryTokenizerAsset() = withPackage { root ->
        val j = manifest(root).put("profile", "qwen3-asr-0.6b")
            .put("roles", JSONObject().put("frontend", "model.gguf").put("encoder", "model.gguf").put("decoder", "model.gguf").put("tokenizer", "tokenizer"))
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        rejects("tokenizer") { SpeechModelPackage.verify(root) }
    }
    @Test fun omnilingualPackageAndDeclaredSourceAreDistinctFromLanguageForcing() = withPackage { root ->
        File(root, "model.int8.onnx").writeBytes("onnx-fixture".toByteArray())
        File(root, "tokens.txt").writeText("a 1\n")
        val entries = JSONArray()
        listOf("model.int8.onnx", "tokens.txt").forEach { name ->
            val file = File(root, name)
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            entries.put(JSONObject().put("path", name).put("bytes", file.length()).put("sha256", sha))
        }
        File(root, "model.gguf").delete()
        val manifest = JSONObject().put("schemaVersion", 1).put("profile", "omnilingual-ctc-300m-v2-int8")
            .put("roles", JSONObject().put("model", "model.int8.onnx").put("tokenizer", "tokens.txt"))
            .put("files", entries)
        File(root, SpeechModelPackage.MANIFEST).writeText(manifest.toString())
        assertEquals(SpeechProfile.OMNILINGUAL_CTC_300M_V2, SpeechModelPackage.verify(root).profile)
        val capabilities = SpeechProfile.OMNILINGUAL_CTC_300M_V2.capabilities
        assertTrue(capabilities.sourceLanguageHints.isEmpty())
        assertTrue(capabilities.languages.all { !it.canForce })
        SpeechOptions(sourceLanguage = "ar").validate(SpeechProfile.OMNILINGUAL_CTC_300M_V2)
        rejects("source-language") { SpeechOptions(sourceLanguage = "he").validate(SpeechProfile.OMNILINGUAL_CTC_300M_V2) }
        File(root, "tokens.txt").delete()
        rejects("missing") { SpeechModelPackage.verify(root) }
    }
    @Test fun phononPackageRequiresTransducerRolesAndStaysEnglishOnly() = withPackage { root ->
        File(root, "tokens.txt").writeText("a 1\n")
        File(root, "encoder.int8.onnx").writeBytes("onnx-encoder-fixture".toByteArray())
        File(root, "decoder.int8.onnx").writeBytes("onnx-decoder-fixture".toByteArray())
        File(root, "joiner.int8.onnx").writeBytes("onnx-joiner-fixture".toByteArray())
        val entries = JSONArray()
        listOf("tokens.txt", "encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx").forEach { name ->
            val file = File(root, name)
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            entries.put(JSONObject().put("path", name).put("bytes", file.length()).put("sha256", sha))
        }
        File(root, "model.gguf").delete()
        val manifest = JSONObject().put("schemaVersion", 1).put("profile", "phonon-2")
            .put("roles", JSONObject().put("model", "tokens.txt").put("frontend", "joiner.int8.onnx")
                .put("encoder", "encoder.int8.onnx").put("decoder", "decoder.int8.onnx"))
            .put("files", entries)
        File(root, SpeechModelPackage.MANIFEST).writeText(manifest.toString())
        assertEquals(SpeechProfile.PHONON_2, SpeechModelPackage.verify(root).profile)
        val capabilities = SpeechProfile.PHONON_2.capabilities
        assertEquals(setOf("en"), capabilities.sourceLanguages)
        assertTrue(capabilities.languages.none { it.canForce })
        assertEquals("en", SpeechProfile.PHONON_2.fixedSourceLanguage)
        assertEquals("en", SpeechProfile.PHONON_2.runtimeSourceLanguage("auto"))
        assertTrue(capabilities.configurableThreads)
        assertFalse(capabilities.partialResults)
        SpeechOptions(sourceLanguage = "en").validate(SpeechProfile.PHONON_2)
        SpeechOptions().validate(SpeechProfile.PHONON_2)
        rejects("source-language") { SpeechOptions(sourceLanguage = "ru").validate(SpeechProfile.PHONON_2) }
        val missingDecoder = JSONObject(manifest.toString()).put("roles", JSONObject().put("model", "tokens.txt").put("frontend", "joiner.int8.onnx").put("encoder", "encoder.int8.onnx"))
        File(root, SpeechModelPackage.MANIFEST).writeText(missingDecoder.toString())
        rejects("roles") { SpeechModelPackage.verify(root) }
    }

    @Test fun phonon25PackageUsesTheSameTransducerContractWithTwentyFiveDeclaredSources() = withPackage { root ->
        val names = listOf("tokens.txt", "encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx")
        val entries = JSONArray()
        names.forEach { name ->
            val file = File(root, name).apply { writeText("verified-$name-fixture") }
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            entries.put(JSONObject().put("path", name).put("bytes", file.length()).put("sha256", sha))
        }
        File(root, "model.gguf").delete()
        val manifest = JSONObject().put("schemaVersion", 1).put("profile", "phonon-2.5")
            .put("roles", JSONObject().put("model", "tokens.txt").put("frontend", "joiner.int8.onnx")
                .put("encoder", "encoder.int8.onnx").put("decoder", "decoder.int8.onnx"))
            .put("files", entries)
        File(root, SpeechModelPackage.MANIFEST).writeText(manifest.toString())
        val parsed = SpeechModelPackage.verify(root)
        assertEquals(SpeechProfile.PHONON_2_5, parsed.profile)
        assertEquals(SpeechBackend.PHONON, parsed.profile.backend)
        val codes = "en es fr de it pt nl pl ru uk ro cs sk bg hr sv da fi et lv lt hu sl mt el".split(' ').toSet()
        assertEquals(25, codes.size)
        assertEquals(codes, parsed.profile.capabilities.sourceLanguages)
        assertTrue(parsed.profile.capabilities.sourceLanguageHints.isEmpty())
        assertTrue(parsed.profile.capabilities.languages.none { it.canForce })
        assertNull(parsed.profile.fixedSourceLanguage)
        assertEquals("auto", parsed.profile.runtimeSourceLanguage("auto"))
        assertEquals("ru", parsed.profile.runtimeSourceLanguage("ru-RU"))
        SpeechOptions().validate(parsed.profile)
        codes.forEach { SpeechOptions(sourceLanguage = it).validate(parsed.profile) }
        rejects("source-language") { SpeechOptions(sourceLanguage = "ar").validate(parsed.profile) }
        rejects("source-language") { SpeechOptions(sourceLanguage = "zh").validate(parsed.profile) }
        File(root, "joiner.int8.onnx").appendText("changed")
        rejects("missing") { SpeechModelPackage.verify(root) }
    }
    @Test fun rejectsFractionalSchemaAndAssetSizes() = withPackage { root ->
        val j = manifest(root).put("schemaVersion", 1.5)
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        rejects("schema") { SpeechModelPackage.verify(root) }
        j.put("schemaVersion", 1).getJSONArray("files").getJSONObject(0).put("bytes", 12.5)
        File(root, SpeechModelPackage.MANIFEST).writeText(j.toString())
        rejects("integer") { SpeechModelPackage.verify(root) }
    }
    @Test fun recognizersNeverAdvertiseTranslation() {
        SpeechProfile.entries.forEach { assertTrue(it.capabilities.translationTargets.isEmpty()) }
        assertFalse(SpeechProfile.QWEN3_ASR_0_6B.capabilities.partialResults)
        assertTrue(SpeechProfile.NEMOTRON_3_5_ASR_0_6B.capabilities.partialResults)
    }
    @Test fun validatesBackendSpecificOptions() {
        SpeechOptions().validate(SpeechProfile.QWEN3_ASR_0_6B)
        SpeechProfile.QWEN3_ASR_0_6B.capabilities.languages.forEach {
            assertTrue(it.canForce)
            SpeechOptions(sourceLanguage = it.code).validate(SpeechProfile.QWEN3_ASR_0_6B)
        }
        rejects("source-language") { SpeechOptions(sourceLanguage = "ur").validate(SpeechProfile.QWEN3_ASR_0_6B) }
        rejects("thread") { SpeechOptions(numThreads = 8).validate(SpeechProfile.NEMOTRON_3_5_ASR_0_6B) }
        rejects("rightContext") { SpeechOptions(rightContext = 2).validate(SpeechProfile.NEMOTRON_3_5_ASR_0_6B) }
        rejects("20ms") { SpeechOptions(maxUtteranceMs = 1001).validate(SpeechProfile.QWEN3_ASR_0_6B) }
        rejects("source-language") { SpeechOptions(sourceLanguage = "he").validate(SpeechProfile.NEMOTRON_3_5_ASR_0_6B) }
        assertEquals("ru-RU", SpeechLanguage.nemoLocale("ru"))
        assertEquals("zh-CN", SpeechLanguage.nemoLocale("Chinese"))
        assertEquals("ar-AR", SpeechLanguage.nemoLocale("ar"))
    }

    @Test fun startupStagesPreserveOwnershipWhenObserverFailsAfterAllocation() = withPackage { root ->
        val driver = FakeDriver()
        val stages = mutableListOf<String>()
        runBlocking {
            try {
                SpeechRuntime { driver }.open(root, onStage = { stage ->
                    stages += stage
                    if (stage == "native recognizer created") error("diagnostic storage failed")
                })
                fail("Expected observer failure")
            } catch (e: IllegalStateException) { assertEquals("diagnostic storage failed", e.message) }
        }
        assertEquals(listOf("verifying package files", "creating native recognizer", "native recognizer created"), stages)
        assertEquals(1, driver.destroyed.get())
    }

    @Test fun invalidPackageReportsVerificationBeforeAnyNativeAllocation() = withPackage { root ->
        File(root, "model.gguf").writeText("bad")
        val driver = FakeDriver()
        val stages = mutableListOf<String>()
        runBlocking {
            try { SpeechRuntime { driver }.open(root, onStage = { stages += it }); fail("Expected verification error") }
            catch (e: IllegalArgumentException) { assertTrue(e.message.orEmpty().contains("wrong size")) }
        }
        assertEquals(listOf("verifying package files"), stages)
        assertNull(driver.config)
        assertEquals(0, driver.destroyed.get())
    }

    private class FakeDriver : SpeechDriver {
        val destroyed = AtomicInteger()
        var onCreate: (() -> Unit)? = null
        var onPush: (() -> Unit)? = null
        var failPush: Throwable? = null
        var quiet = false
        var sentence = "same sentence"
        var tail = "tail"
        var infoFailure: Throwable? = null
        var execution = "CPU · fixture"
        var offset = 0L
        var id = 0
        var config: JSONObject? = null
        val audio = mutableListOf<Short>()
        var probeResponse = """{"available":false,"revision":"","error":"dlopen 原因"}"""
        var probed: Pair<String, String>? = null
        override fun probeRuntime(backend: String, acceleration: String): String {
            probed = backend to acceleration
            return probeResponse
        }
        override fun create(config: String): Long { this.config = JSONObject(config); onCreate?.invoke(); return 1 }
        override fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String? {
            onPush?.invoke(); failPush?.let { throw it }
            assertEquals(offset, sampleOffset)
            val copy = buffer.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in byteOffset until byteOffset + byteCount step 2) audio.add(copy.getShort(i))
            offset += byteCount / 2
            return if (quiet) null else update(sentence)
        }
        fun update(text: String) = JSONObject().put("acceptedSamples", offset).put("events", JSONArray().put(JSONObject()
            .put("text", text).put("language", "ru-RU").put("utteranceId", ++id).put("revision", 1)
            .put("final", true).put("audioEndSamples", offset))).toString()
        override fun finish(handle: Long) = update(tail)
        override fun reset(handle: Long) { offset = 0 }
        override fun destroy(handle: Long) { destroyed.incrementAndGet() }
        override fun executionInfo(handle: Long): String { infoFailure?.let { throw it }; return execution }
    }
    @Test fun cohere2RequiresSpokenLanguageAndOnlyPairedSessionsExtractSpeakerLabels() = runBlocking {
        assertEquals(SpeechBackend.COHERE_V2, SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8.backend)
        assertEquals(SpeechProfile.COHERE_TRANSCRIBE_2_NANO.capabilities, SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8.capabilities)
        for (profile in SpeechProfile.entries.filter { it.backend == SpeechBackend.COHERE_V2 }) {
            assertFalse(profile.acceptsSource("auto"))
            assertFalse(profile.acceptsSource("ru"))
            assertTrue(profile.acceptsSource("ar"))
            assertEquals(14, profile.capabilities.sourceLanguages.size)
            SpeechOptions(sourceLanguage = "en", acceleration = SpeechAcceleration.VULKAN).validate(profile)
            val driver = FakeDriver().apply { sentence = "[S8] hello" }
            val session = SpeechSession(driver, 1, profile)
            try {
                val event = session.accept(shortArrayOf(1), 0).transcripts.single()
                if (profile == SpeechProfile.COHERE_NEMOTRON_SPEAKERS) {
                    assertEquals(8, event.speaker)
                    assertEquals("hello", event.text)
                    driver.sentence = "[S9] invalid"
                    assertTrue(runCatching { session.accept(shortArrayOf(2), 1) }.exceptionOrNull()
                        ?.message.orEmpty().contains("speaker label"))
                } else {
                    assertNull(event.speaker)
                    assertEquals(driver.sentence, event.text)
                }
            } finally { session.close() }
        }
    }

    @Test fun missingRuntimePreservesLoaderReason() {
        val availability = SpeechRuntime { FakeDriver() }.availability(SpeechBackend.NEMOTRON_3_5)
        assertFalse(availability.available); assertEquals("dlopen 原因", availability.error)
    }
    @Test fun probeChecksSelectedAdapterAndReportsLabelsOnlyForPairedProfile() {
        val driver = FakeDriver()
        val runtime = SpeechRuntime { driver }
        val paired = SpeechProfile.COHERE_NEMOTRON_SPEAKERS
        assertFalse(runtime.availability(paired, SpeechAcceleration.OPENCL).available)
        assertNull(driver.probed)
        val metadata = JSONObject().put("available", true).put("backend", "cohere_v2")
            .put("acceleration", "vulkan").put("abiVersion", 2).put("revision", "pinned").put("speakerLabelLimit", 8)
        driver.probeResponse = metadata.toString()
        val result = runtime.availability(paired, SpeechAcceleration.VULKAN)
        assertEquals("cohere_v2" to "vulkan", driver.probed)
        assertTrue(result.available)
        assertEquals(2, result.abiVersion)
        assertEquals(8, result.speakerLabelLimit)
        assertEquals(0, runtime.availability(SpeechProfile.COHERE_TRANSCRIBE_2_NANO, SpeechAcceleration.VULKAN).speakerLabelLimit)
        assertFalse(runtime.availability(paired).available) // A Vulkan response cannot satisfy a CPU probe.
        driver.probeResponse = metadata.put("acceleration", "cpu").put("speakerLabelLimit", 0).toString()
        assertFalse(runtime.availability(paired).available)
        assertTrue(runtime.availability(SpeechBackend.COHERE_V2).available)
        assertFalse(runtime.availability(SpeechProfile.NEMOTRON_3_5_ASR_0_6B).available)
        driver.probeResponse = "{"
        assertFalse(runtime.availability(paired).available)
        assertFalse(SpeechRuntime { throw UnsatisfiedLinkError("missing JNI") }.availability(paired).available)
    }
    @Test fun quietBlocksAdvanceTheClockAndDoNotHideTheNextFinal() = runBlocking {
        val driver = FakeDriver().apply { quiet = true }
        val session = SpeechSession(driver, 1, SpeechProfile.NEMOTRON_3_5_ASR_0_6B)
        try {
            assertTrue(session.accept(shortArrayOf(-1, 2, -3), 0).transcripts.isEmpty())
            assertEquals(4L, session.accept(shortArrayOf(4), 3).acceptedSamples)
            driver.quiet = false
            val update = session.accept(shortArrayOf(5, 6), 4)
            assertEquals(6L, update.acceptedSamples)
            assertEquals("same sentence", update.transcripts.single().text)
            assertEquals(shortArrayOf(-1, 2, -3, 4, 5, 6).toList(), driver.audio)
            session.reset()
            driver.quiet = true
            assertEquals(1L, session.accept(shortArrayOf(0), 0).acceptedSamples)
            assertEquals("tail", session.finish().transcripts.single().text)
        } finally { session.close() }
    }

    @Test fun pcmSilenceSignedSamplesAndRepeatedFinalsSurvive() = runBlocking {
        val d = FakeDriver(); val s = SpeechSession(d, 1, SpeechProfile.NEMOTRON_3_5_ASR_0_6B)
        try {
            val a = s.accept(shortArrayOf(Short.MIN_VALUE, 0, Short.MAX_VALUE), 0)
            val b = s.accept(shortArrayOf(0, 0), 3)
            assertEquals(listOf(Short.MIN_VALUE, 0.toShort(), Short.MAX_VALUE, 0.toShort(), 0.toShort()), d.audio)
            assertEquals(a.transcripts[0].text, b.transcripts[0].text)
            assertNotEquals(a.transcripts[0].utteranceId, b.transcripts[0].utteranceId)
            assertEquals("ru", a.transcripts[0].sourceLanguage)
            assertEquals("tail", s.finish().transcripts.single().text)
        } finally { s.close(); s.close() }
        assertEquals(1, d.destroyed.get())
    }
    @Test fun discontinuityRequiresExplicitReset() = runBlocking {
        val d = FakeDriver(); val s = SpeechSession(d, 1, SpeechProfile.NEMOTRON_3_5_ASR_0_6B)
        try {
            s.accept(shortArrayOf(1), 0)
            try { s.accept(shortArrayOf(1), 2); fail() } catch (_: IllegalArgumentException) {}
            s.reset()
            assertEquals(1, s.accept(shortArrayOf(1), 0).acceptedSamples)
        } finally { s.close() }
    }
    @Test fun nativeFailureRemainsVerbatimAndDoesNotTurnIntoSuccess() = runBlocking {
        val d = FakeDriver(); val error = IllegalStateException("Ort graph 原因 🧪"); d.failPush = error
        val s = SpeechSession(d, 1, SpeechProfile.QWEN3_ASR_0_6B)
        try {
            try { s.accept(shortArrayOf(1), 0); fail() } catch (e: Exception) { assertEquals(error.message, e.message) }
            try { s.finish(); fail() } catch (e: Exception) { assertEquals(error.message, e.message) }
        } finally { s.close() }
    }
    @Test fun cancelledLoadReleasesAllocatedHandle() = runBlocking {
        val root = packageDir(); val d = FakeDriver()
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        d.onCreate = { started.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        try {
            val loading = launch(Dispatchers.Default) { SpeechRuntime { d }.open(root) }
            assertTrue(started.await(5, TimeUnit.SECONDS)); loading.cancel(); release.countDown(); loading.join()
            assertEquals(1, d.destroyed.get())
        } finally { release.countDown(); root.deleteRecursively() }
    }
    @Test fun boundedWorkerFailsLoudlyAndSuppressesLateResults() = runBlocking {
        val d = FakeDriver(); val started = CountDownLatch(1); val release = CountDownLatch(1)
        d.onPush = { started.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        val p = LiveSpeechProcessor(SpeechSession(d, 1, SpeechProfile.NEMOTRON_3_5_ASR_0_6B), 320)
        try {
            assertTrue(p.tryAccept(ShortArray(320)))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertFalse(p.tryAccept(shortArrayOf(1)))
            val state = p.state.value as SpeechProcessorState.Failed
            assertTrue(state.error.message!!.contains("cannot keep up"))
            release.countDown()
            withTimeout(5000) { while (d.destroyed.get() == 0) delay(10) }
            assertTrue(p.snapshot().finals.isEmpty())
        } finally { release.countDown(); p.close() }
        assertEquals(1, d.destroyed.get())
    }
    @Test fun clearDiscardsInFlightAndQueuedAudioWithoutReloadingRecognizer() = runBlocking {
        val d = FakeDriver(); val started = CountDownLatch(1); val release = CountDownLatch(1)
        d.onPush = { started.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        val p = LiveSpeechProcessor(SpeechSession(d, 1, SpeechProfile.NEMOTRON_3_5_ASR_0_6B))
        try {
            assertTrue(p.tryAccept(shortArrayOf(1)))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertTrue(p.tryAccept(shortArrayOf(2)))
            val resetting = async(start = CoroutineStart.UNDISPATCHED) { p.reset() }
            assertFalse(p.tryAccept(shortArrayOf(3)))
            release.countDown(); withTimeout(5000) { resetting.await() }
            assertEquals(0, d.destroyed.get())
            assertTrue(p.snapshot().finals.isEmpty())
            assertEquals(listOf<Short>(1), d.audio)
            assertTrue(p.tryAccept(shortArrayOf(4)))
            withTimeout(5000) { while (p.snapshot().processedSamples != 1L) delay(10) }
            assertEquals(listOf<Short>(1, 4), d.audio)
            assertEquals(SpeechProcessorState.Running, p.state.value)
            p.reset(); assertEquals(0L, p.snapshot().submittedSamples)
        } finally { release.countDown(); p.close() }
        assertEquals(1, d.destroyed.get())
    }

    @Test fun stopDuringResetCannotLeakOrHangTheResetCaller() = runBlocking {
        val d = FakeDriver(); val started = CountDownLatch(1); val release = CountDownLatch(1)
        d.onPush = { started.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        val p = LiveSpeechProcessor(SpeechSession(d, 1, SpeechProfile.QWEN3_ASR_0_6B))
        try {
            assertTrue(p.tryAccept(shortArrayOf(1)))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val resetting = async(start = CoroutineStart.UNDISPATCHED) { runCatching { p.reset() } }
            val closing = launch(start = CoroutineStart.UNDISPATCHED) { p.close() }
            release.countDown()
            withTimeout(5000) { closing.join(); assertTrue(resetting.await().isFailure) }
            assertEquals(1, d.destroyed.get())
        } finally { release.countDown(); p.close() }
    }

    @Test fun immediateStopAlwaysReleasesLoadedModel() = runBlocking {
        repeat(30) {
            val d = FakeDriver()
            val p = LiveSpeechProcessor(SpeechSession(d, 1, SpeechProfile.QWEN3_ASR_0_6B))
            p.close(); p.close()
            assertEquals(1, d.destroyed.get())
            assertTrue(p.snapshot().finals.isEmpty())
        }
    }
    @Test fun invalidFirstFrameReleasesWithoutWaitingForOwnerStop() = runBlocking {
        val d = FakeDriver()
        val p = LiveSpeechProcessor(SpeechSession(d, 1, SpeechProfile.NEMOTRON_3_5_ASR_0_6B))
        try {
            assertFalse(p.tryAccept(shortArrayOf()))
            assertTrue(p.state.value is SpeechProcessorState.Failed)
            withTimeout(5000) { while (d.destroyed.get() == 0) delay(10) }
            assertEquals(1, d.destroyed.get())
        } finally { p.close() }
    }
    @Test fun speakerFeedsCoalesceShortReadsPreserveOffsetsAndFlushTheShortTail() = runBlocking {
        val driver = FakeDriver().apply { sentence = "[S8] words"; tail = "[S1] end" }
        val worker = LiveSpeechProcessor(SpeechSession(driver, 1, SpeechProfile.COHERE_NEMOTRON_SPEAKERS))
        try {
            assertTrue(worker.tryAccept(ShortArray(790) { 42 }))
            assertEquals(790, worker.snapshot().pendingSamples)
            worker.reset()
            val expected = ShortArray(6501) { it.toShort() }
            val source = expected.copyOf()
            assertTrue(worker.tryAccept(source, 800))
            source.fill(-1)
            assertTrue(worker.tryAccept(expected.copyOfRange(800, expected.size)))
            worker.finish()
            withTimeout(5000) { while (worker.state.value == SpeechProcessorState.Running) delay(10) }
            val snapshot = worker.snapshot()
            assertEquals(SpeechProcessorState.Finished, snapshot.state)
            assertEquals(0, snapshot.pendingSamples)
            assertEquals(6501L, snapshot.processedSamples)
            assertEquals(expected.toList(), driver.audio)
            assertEquals(listOf(3200L, 6400L, 6501L, 6501L), snapshot.finals.map { it.audioEndSamples })
            assertEquals(listOf(8, 8, 8, 1), snapshot.finals.map { it.speaker })
        } finally { worker.close() }
    }

    @Test fun workerDrainsFinalsExactlyOnceAndFlushesTail() = runBlocking {
        val d = FakeDriver(); val p = LiveSpeechProcessor(SpeechSession(d, 1, SpeechProfile.NEMOTRON_3_5_ASR_0_6B))
        try {
            assertTrue(p.tryAccept(shortArrayOf(1, 2, 99, 99), 2))
            assertTrue(p.tryAccept(shortArrayOf(0, 0)))

            p.finish(); assertFalse(p.tryAccept(shortArrayOf(1)))
            withTimeout(5000) { while (p.state.value == SpeechProcessorState.Running) delay(10) }
            assertEquals(SpeechProcessorState.Finished, p.state.value)
            val snapshot = p.snapshot()
            assertEquals(4L, snapshot.submittedSamples)
            assertEquals(listOf("same sentence", "same sentence", "tail"), snapshot.finals.map { it.text })
            assertTrue(p.snapshot().finals.isEmpty())
            assertNotNull(p.snapshot().realTimeFactor)
        } finally { p.close() }
    }
}
