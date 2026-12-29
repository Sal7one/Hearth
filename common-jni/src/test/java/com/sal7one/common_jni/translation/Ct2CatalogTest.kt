package com.sal7one.common_jni.translation

import com.sal7one.common_jni.speech.TranslationDirection
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class Ct2CatalogTest {
    @Test fun jisrPrecisionVariantsKeepDistinctPackagesAndOneDirectionalFamilyCard() {
        val jisr=Ct2Catalog.models.filter { it.id.startsWith("ct2-jisr-") }
        assertEquals(4,jisr.size)
        assertEquals(2,jisr.map { it.groupId }.distinct().size)
        assertEquals(setOf(2,3,4,5),jisr.map { it.tokenizerMode }.toSet())
        assertTrue(jisr.all { it.downloadEnabled && it.archive != null })
        jisr.forEach { spec ->
            val archive = requireNotNull(spec.archive)
            assertEquals("https://github.com/Sal7one/Hearth/releases/download/v0.27.3/${spec.id}-0.27.3.zip", archive.url)
            assertTrue(archive.bytes > spec.bytes && archive.bytes < 200_000_000L)
            assertTrue(archive.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(spec.files.map { it.name }.containsAll(listOf("model.bin","config.json","shared_vocabulary.json","tokenizer.json","LICENSE","NOTICE")))
            assertEquals(6,spec.files.size)
            assertTrue(spec.bytes < if(spec.precisionLabel=="INT8")60_000_000L else 200_000_000L)
        }
        assertEquals(14,JisrDialects.tags.size)
        assertEquals("apc",JisrDialects.tags["apc"])
        assertEquals("ajp",JisrDialects.tags["ajp"])
        assertEquals("ajp-ps",JisrDialects.tags["ajp-ps"])
    }
    @Test fun directionalPackagesHaveCompletePinsAndSmallLanguageAliases() {
        val en=Ct2Catalog.find("ct2-quickmt-en-ar")!!;val ar=Ct2Catalog.find("ct2-quickmt-ar-en")!!
        assertEquals(363_146_041L,en.bytes);assertEquals(410_561_529L,ar.bytes)
        assertTrue(en.supports("en-US","ar-SA"));assertFalse(en.supports("ar","en"))
        assertTrue(ar.supports("ar","en"));assertFalse(ar.supports("en","ar"))
        val small=Ct2Catalog.find("ct2-small100-int8")!!
        assertEquals(344_075_494L,small.bytes);assertEquals(100,small.sources.size)
        assertTrue(small.supports("tl","ar"));assertFalse(small.supports("auto","ar"))
        assertFalse(small.supports("ar","ar"));assertEquals(9900,small.directions.size)
        Ct2Catalog.models.forEach { spec ->
            assertEquals(spec.files.size,spec.files.map { it.name }.toSet().size)
            spec.files.forEach { assertTrue(it.sha256.matches(Regex("[0-9a-f]{64}")));assertTrue(it.revision.matches(Regex("[0-9a-f]{40}"))) }
        }
    }
    @Test fun melserV67EnEsPinsNestedAssetsStoredInt8AndDirectionOnly() {
        val melser = checkNotNull(Ct2Catalog.find("ct2-melser-v67-en-es"))
        assertEquals("Melser v67 · English → Spanish", melser.label)
        assertEquals("Melser v67 · English → Spanish · INT8", melser.selectionLabel)
        assertEquals("INT8", melser.precisionLabel)
        assertEquals("Apache-2.0", melser.license)
        assertEquals("https://huggingface.co/melser/es-en-translate-tiny-en-es-v67", melser.modelCard)
        assertEquals(0, melser.tokenizerMode)
        assertTrue(melser.storedInt8)
        assertFalse(melser.quickMtInt8)
        assertTrue(melser.usesInt8Compute)
        assertEquals(6, melser.runtimeMode)
        assertTrue(melser.downloadEnabled)
        assertNull(melser.archive)
        assertEquals(73_948_856L, melser.bytes)
        assertEquals(5, melser.files.size)
        assertEquals(
            listOf("model.bin", "config.json", "shared_vocabulary.json", "src.spm.model", "tgt.spm.model"),
            melser.files.map { it.name },
        )
        val expectedPrefix =
            "https://huggingface.co/melser/es-en-translate-tiny-en-es-v67/resolve/43ef953b176c06f4b48fe30f9ce1eb068f917cb9/ctranslate2/tiny-en-es-int8/"
        melser.files.forEach { file ->
            assertEquals("melser/es-en-translate-tiny-en-es-v67", file.repo)
            assertEquals("43ef953b176c06f4b48fe30f9ce1eb068f917cb9", file.revision)
            assertTrue(file.url, file.url.startsWith(expectedPrefix))
        }
        assertEquals(expectedPrefix + "source.spm", melser.files.first { it.name == "src.spm.model" }.url)
        assertEquals(expectedPrefix + "target.spm", melser.files.first { it.name == "tgt.spm.model" }.url)
        assertEquals(setOf("en"), melser.sources)
        assertEquals(setOf("es"), melser.targets)
        assertEquals(setOf(TranslationDirection("en", "es")), melser.directions)
        assertTrue(melser.supports("en", "es"))
        assertTrue(melser.supports("en-US", "es-MX"))
        assertFalse(melser.supports("es", "en"))
        assertFalse(melser.supports("en", "ar"))
        assertFalse(melser.supports("ar", "en"))
        assertFalse(melser.supports("en", "en"))
        assertEquals(
            setOf("ct2-quickmt-en-ar", "ct2-quickmt-ar-en"),
            Ct2Catalog.models.filter { it.quickMtInt8 }.map { it.id }.toSet(),
        )
        assertEquals(
            setOf("ct2-melser-v67-en-es"),
            Ct2Catalog.models.filter { it.storedInt8 }.map { it.id }.toSet(),
        )
    }

    @Test fun missingTruncatedAndSameSizeCorruptionCannotPassPinnedVerification() {
        val root=Files.createTempDirectory("ct2-integrity").toFile()
        try {
            val bytes="valid tokenizer".toByteArray()
            val sha=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            val spec=Ct2Catalog.models.first().copy(files=listOf(Ct2File("config.json",bytes.size.toLong(),sha,"publisher/model","0".repeat(40))))
            assertThrows(IllegalStateException::class.java) { spec.verify(root) }
            val file=java.io.File(root,"config.json");file.writeBytes(bytes);spec.verify(root)
            file.writeBytes(bytes.copyOf(bytes.size-1));assertThrows(IllegalStateException::class.java) { spec.verify(root) }
            file.writeBytes(ByteArray(bytes.size));assertThrows(com.sal7one.common_jni.model.ModelIntegrityException::class.java) { spec.verify(root) }
        } finally { root.deleteRecursively() }
    }
}
