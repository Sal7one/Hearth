package com.sal7one.common_jni.translation

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.hearth.core.TranslationContentLimitException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import org.junit.Assert.*
import org.junit.Test

class Ct2SessionTest {
    private class Driver : Ct2Runtime {
        var protocol=2;var created=0;var destroyed=0;var cancelled=0;var output="translated"
        var target="";var finish: (() -> Unit)?=null;var failure: Exception?=null
        val inputs=mutableListOf<String>();val targets=mutableListOf<String>()
        var translatePart: ((String) -> String)?=null
        override fun protocolVersion()=protocol
        var runtimeMode = -1
        override fun create(path: ByteArray,mode: Int): Long { runtimeMode = mode; created++;return 42 }
        override fun translate(handle: Long,text: ByteArray,target: ByteArray): ByteArray {
            this.target=target.toString(Charsets.UTF_8);targets+=this.target
            val source=text.toString(Charsets.UTF_8);inputs+=source
            failure?.let { throw it }
            val result=translatePart?.invoke(source) ?: output
            finish?.invoke();return result.toByteArray()
        }
        override fun cancel(handle: Long) { cancelled++ }
        override fun destroy(handle: Long) { destroyed++ }
    }
    private fun fixture(block: (java.io.File,Ct2ModelSpec) -> Unit) {
        val root=Files.createTempDirectory("ct2-session").toFile()
        try {
            val data="model bytes".toByteArray();java.io.File(root,"model.bin").writeBytes(data)
            val hash=MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
            val spec=Ct2Catalog.find("ct2-small100-int8")!!.copy(files=listOf(Ct2File("model.bin",data.size.toLong(),hash,"publisher/test","0".repeat(40))))
            block(root,spec)
        } finally { root.deleteRecursively() }
    }
    @Test fun unknownSpeechDraftUsesOnlyTargetButIsNeverPromotedToAConfirmedTranslation() = fixture { root, spec ->
        val driver = Driver()
        val session = Ct2TranslationSession.openWithRuntime(root, spec, driver)
        runBlocking {
            val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
            val output = kotlinx.coroutines.CompletableDeferred<String>()
            val rejected = kotlinx.coroutines.CompletableDeferred<Unit>()
            val bridge = CaptionTranslationBridge(this, "es", { session },
                { _, _, _ -> error("Unknown source draft became final") }, {},
                progress = { if (it.startsWith("Translator ready")) ready.complete(Unit) })
            try {
                kotlinx.coroutines.withTimeout(5000) {
                    ready.await()
                    assertTrue(bridge.offerUnidentifiedDraft("where are you", { true }) { _, text, _ ->
                        output.complete(text)
                    })
                    assertEquals("translated", output.await())
                    assertTrue(bridge.offer(1, "where are you", null) { rejected.complete(Unit) })
                    rejected.await()
                    assertEquals(listOf("es"), driver.targets)
                    assertEquals(listOf("where are you"), driver.inputs)
                }
            } finally {
                bridge.close()
                bridge.awaitClosed()
            }
        }
    }

    @Test fun quickMtKeepsItsTokenizerAndOnlyUsesInt8ForTestedPairs() = fixture { root, fixture ->
        for (spec in Ct2Catalog.models) {
            val driver = Driver()
            val model = spec.copy(files = fixture.files)
            Ct2TranslationSession.openWithRuntime(root, model, driver).use { session ->
                if (model.id != "ct2-small100-int8") {
                    assertThrows(IllegalArgumentException::class.java) {
                        runBlocking { session.translateUnidentifiedDraft("Hello there", "ar") }
                    }
                }
                if (spec.quickMtInt8 || (spec.tokenizerMode == 0 && spec.storedInt8)) {
                    assertEquals(0, spec.tokenizerMode)
                    assertEquals(6, driver.runtimeMode)
                    assertTrue(session.executionInfo.contains("INT8_FLOAT32"))
                } else {
                    assertEquals(spec.tokenizerMode, driver.runtimeMode)
                    assertEquals(spec.usesInt8Compute, session.executionInfo.contains("INT8_FLOAT32"))
                }
            }
        }
    }

    @Test fun melserV67OpensInInt8Mode6TranslatesEnEsRejectsReverseAndDrivesCaptionBridge() = fixture { root, fixture ->
        val spec = checkNotNull(Ct2Catalog.find("ct2-melser-v67-en-es"))
        assertEquals(0, spec.tokenizerMode)
        assertTrue(spec.storedInt8)
        assertFalse(spec.quickMtInt8)
        assertTrue(spec.usesInt8Compute)
        val driver = Driver().apply { output = "Hola mundo" }
        val model = spec.copy(files = fixture.files)
        Ct2TranslationSession.openWithRuntime(root, model, driver).use { session ->
            assertEquals(6, driver.runtimeMode)
            assertEquals("ct2-melser-v67-en-es", session.id)
            assertTrue(session.executionInfo.contains("INT8_FLOAT32"))
            assertFalse(session.executionInfo.contains("· ar"))
            assertEquals(setOf(TranslationDirection("en", "es")), session.captionDirections("es"))
            assertTrue(session.captionDirections("en").isEmpty())
            assertEquals("Hola mundo", runBlocking { session.translate("Hello world", TranslationDirection("en", "es")) })
            assertEquals("es", driver.target)
            assertEquals(listOf("Hello world"), driver.inputs)
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { session.translate("Hola", TranslationDirection("es", "en")) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { session.translate("مرحبا", TranslationDirection("ar", "en")) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { session.translateUnidentifiedDraft("Hello", "es") }
            }
            runBlocking {
                val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
                val delivered = kotlinx.coroutines.CompletableDeferred<Pair<Long, String>>()
                val unsupportedFailed = kotlinx.coroutines.CompletableDeferred<Unit>()
                val bridge = CaptionTranslationBridge(
                    this, "es", { session },
                    { id, text, _ -> delivered.complete(id to text) },
                    {},
                    progress = { if (it.startsWith("Translator ready")) ready.complete(Unit) },
                )
                try {
                    kotlinx.coroutines.withTimeout(5000) {
                        ready.await()
                        assertFalse(bridge.offerUnidentifiedDraft("Hello there", { true }) { _, _, _ ->
                            error("Melser must never run unidentified drafts")
                        })
                        assertTrue(bridge.offer(7L, "Good morning", "en"))
                        assertEquals(7L to "Hola mundo", delivered.await())
                        assertTrue(bridge.offer(8L, "Bonjour", "fr") { unsupportedFailed.complete(Unit) })
                        unsupportedFailed.await()
                    }
                } finally {
                    bridge.close()
                    bridge.awaitClosed()
                }
            }
        }
        assertEquals(1, driver.destroyed)
    }

    @Test fun emptyOutputAndActualRuntimeDeadlineErrorsAreNotSuccessfulTranslations() = fixture { root,spec ->
        val driver=Driver();val session=Ct2TranslationSession.openWithRuntime(root,spec,driver)
        try {
            driver.output=" "
            assertThrows(EmptyTranslationOutputException::class.java) {
                runBlocking { session.translate("hello", TranslationDirection("en", "ar")) }
            }
            for (message in listOf("CT2 returned no translation", "CT2 returned empty text")) {
                driver.failure = RuntimeException(message)
                val empty = assertThrows(EmptyTranslationOutputException::class.java) {
                    runBlocking { session.translate("hello", TranslationDirection("en", "ar")) }
                }
                assertEquals(message, empty.message)
            }
            driver.failure=IllegalStateException("CT2 translation exceeded 20 seconds")
            val error=assertThrows(IllegalStateException::class.java) { runBlocking { session.translate("hello",TranslationDirection("en","ar")) } }
            assertEquals("CT2 translation exceeded 20 seconds",error.message)
        } finally { session.close() }
        assertEquals(1,driver.destroyed)
    }

    @Test fun standaloneDecorationSkipsInferenceButLanguageAndNumbersStillUseTheModel() = fixture { root,spec ->
        val driver = Driver()
        Ct2TranslationSession.openWithRuntime(root, spec, driver).use { session ->
            val direction = TranslationDirection("en", "ar")
            for (source in listOf("☐", "؟", " ⚙️ ", "🔎", "…")) {
                assertEquals(source, runBlocking { session.translate(source, direction) })
            }
            assertTrue(driver.inputs.isEmpty())
            for (source in listOf("Save ☑", "٢٥", "\uD840\uDC00")) {
                assertEquals("translated", runBlocking { session.translate(source, direction) })
            }
            assertEquals(listOf("Save ☑", "٢٥", "\uD840\uDC00"), driver.inputs)
            assertThrows(TranslationContentLimitException::class.java) {
                runBlocking { session.translate("☐".repeat(3001), direction) }
            }
        }
    }
    @Test fun cancelledLateNativeResultIsSuppressedAndCloseRetiresExactlyOnce() = fixture { root,spec ->
        val driver=Driver();val session=Ct2TranslationSession.openWithRuntime(root,spec,driver)
        driver.finish={session.cancel()}
        assertThrows(IllegalStateException::class.java) { runBlocking { session.translate("hello",TranslationDirection("en","ar")) } }
        assertEquals(1,driver.cancelled)
        session.close();session.close();session.cancel();assertEquals(1,driver.destroyed)
    }
    @Test fun nativeLanguageAliasesAndProtocolAreValidatedWithoutLoadingAStaleRuntime() = fixture { root,spec ->
        val driver=Driver()
        Ct2TranslationSession.openWithRuntime(root,spec,driver).use { session ->
            runBlocking { session.translate("hello",TranslationDirection("en","fil")) }
            assertEquals("tl",driver.target)
        }
        val old=Driver().apply { protocol=0 }
        assertThrows(IllegalStateException::class.java) { Ct2TranslationSession.openWithRuntime(root,spec,old) }
        assertEquals(0,old.created)
    }
    @Test fun jisrDialectIsFrozenPerSessionAndCannotChangeTranslationDirection() = fixture { root,fixture ->
        for (mode in listOf(2,4)) {
            val spec=fixture.copy(tokenizerMode=mode,sources=setOf("en"),targets=setOf("ar"))
            val driver=Driver()
            Ct2TranslationSession.openWithRuntime(root,spec,driver,"ars").use { session ->
                runBlocking { session.translate("Hello",TranslationDirection("en","ar")) }
                assertEquals("ars",driver.target)
                assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { session.translate("مرحبا",TranslationDirection("ar","en")) }
                }
            }
            assertEquals(1,driver.destroyed)
            assertThrows(IllegalArgumentException::class.java) { Ct2TranslationSession.openWithRuntime(root,spec,Driver(),"ar-SA") }
        }
        val old=Driver().apply { protocol=1 }
        assertThrows(IllegalStateException::class.java) { Ct2TranslationSession.openWithRuntime(root,fixture,old) }
        assertEquals(0,old.created)
    }

    @Test fun articleRequestUsesBoundedPartsWithoutLosingSourceOrChangingTargetAlias() = fixture { root,spec ->
        val driver=Driver()
        val source="Coffee brewing needs fresh water. ".repeat(75).trim()
        Ct2TranslationSession.openWithRuntime(root,spec,driver).use { session ->
            val output=runBlocking { session.translate(source,TranslationDirection("en","fil")) }
            assertTrue(driver.inputs.size>1)
            assertTrue(driver.inputs.all { it.length<=320 })
            assertEquals(source,driver.inputs.joinToString(""))
            assertTrue(driver.targets.all { it=="tl" })
            assertEquals(List(driver.inputs.size) { "translated" }.joinToString(" "),output)
        }
        assertEquals(1,driver.destroyed)
    }

    @Test fun contentLimitRetriesKeepJisrDialectAndPublishOnlyAfterAllPartsComplete() = fixture { root,fixture ->
        val spec=fixture.copy(tokenizerMode=2,sources=setOf("en"),targets=setOf("ar"))
        val driver=Driver()
        val completed=mutableListOf<String>()
        driver.translatePart={ source ->
            if(source.length>80) throw RuntimeException("CT2 translation exceeded its output token limit; incomplete text was not published")
            completed+=source
            "مكتمل"
        }
        Ct2TranslationSession.openWithRuntime(root,spec,driver,"ars").use { session ->
            val source="x".repeat(600)
            val output=runBlocking { session.translate(source,TranslationDirection("en","ar")) }
            assertEquals(source,completed.joinToString(""))
            assertTrue(driver.targets.all { it=="ars" })
            assertEquals(List(completed.size) { "مكتمل" }.joinToString(" "),output)
        }
        assertEquals(1,driver.destroyed)
    }

    @Test fun unrecoverableContentLimitRetainsActualNativeError() = fixture { root,spec ->
        val native=RuntimeException("CT2 translation exceeded its output token limit; incomplete text was not published")
        val driver=Driver().apply { failure=native }
        Ct2TranslationSession.openWithRuntime(root,spec,driver).use { session ->
            val error=assertThrows(TranslationContentLimitException::class.java) {
                runBlocking { session.translate("small source",TranslationDirection("en","ar")) }
            }
            assertEquals(
                "CT2 could not translate this text within its content limits; choose a smaller text region",
                error.message,
            )
            // withContext may recover the coroutine stack by copying the typed exception
            // and linking the original as its cause. The actual native object must survive.
            val causes=generateSequence(error.cause) { it.cause }.take(8).toList()
            assertSame(native,causes.lastOrNull())
            assertEquals(1,driver.inputs.size)
        }
    }

    @Test fun coroutineCancellationAfterNativeCallSuppressesResultAndStopsRemainingParts() = fixture { root,spec ->
        val driver=Driver()
        Ct2TranslationSession.openWithRuntime(root,spec,driver).use { session ->
            assertThrows(CancellationException::class.java) {
                runBlocking {
                    val job=currentCoroutineContext()[Job]!!
                    driver.finish={ job.cancel(CancellationException("screen request replaced")) }
                    session.translate("x".repeat(600),TranslationDirection("en","ar"))
                }
            }
            assertEquals(1,driver.inputs.size)
            assertEquals(0,driver.cancelled)
        }
        assertEquals(1,driver.destroyed)
    }
}
