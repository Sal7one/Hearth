package com.sal7one.hearth.quest

import com.sal7one.common_jni.model.ModelIntegrityException
import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CancellableTextTranslator
import com.sal7one.common_jni.translation.Ct2Catalog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveModelTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun assetsAreBoundedAndVerifiedBeforePublishingTheDirectory() {
        val spec = checkNotNull(Ct2Catalog.find("ct2-small100-int8"))
        val fixture = spec.copy(files = spec.files.map {
            it.copy(bytes = 3, sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        })
        for (bad in listOf("abd", "abcd")) {
            assertThrows(ModelIntegrityException::class.java) {
                LiveModel.install(folder.root, fixture, {}) { name ->
                    (if (name == fixture.files.last().name) bad else "abc").byteInputStream()
                }
            }
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
        val complete = LiveModel.install(folder.root, fixture, {}) { "abc".byteInputStream() }
        fixture.verify(complete)
        assertEquals(complete, LiveModel.install(folder.root, fixture, {}) { error("Unneeded copy") })
    }

    private class Engine : CancellableTextTranslator {
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<String>()
        val released = CompletableDeferred<Unit>()
        val closes = AtomicInteger()
        override val id = "test"
        override val directions = setOf(TranslationDirection("en", "es"))
        override suspend fun translate(text: String, direction: TranslationDirection): String {
            assertEquals(directions.single(), direction)
            started.complete(Unit)
            return result.await()
        }
        override fun cancel() = Unit
        override fun close() {
            closes.incrementAndGet()
            released.complete(Unit)
        }
    }

    @Test fun cancellationDuringBlockingLoadRetiresTheReturnedHandle() = runBlocking {
        withTimeout(5_000) {
            val engine = Engine()
            val entered = CompletableDeferred<Unit>()
            val resume = CountDownLatch(1)
            val loading = launch {
                LiveModel.acquire {
                    entered.complete(Unit)
                    check(resume.await(4, TimeUnit.SECONDS))
                    engine
                }
                fail("Cancelled model escaped")
            }
            entered.await()
            loading.cancel()
            resume.countDown()
            loading.join()
            engine.released.await()
            assertEquals(1, engine.closes.get())
        }
    }

    @Test fun stoppingTwiceRejectsLateInferenceAndReleasesOnce() = runBlocking {
        withTimeout(5_000) {
            val engine = Engine()
            val model = LiveModel.acquire { engine }
            val turn = async { model.translate("The match starts at seven tonight.", "es") }
            engine.started.await()
            model.close()
            model.close()
            engine.released.await()
            engine.result.complete("El partido comienza a las siete de la noche.")
            assertTrue(runCatching { turn.await() }.exceptionOrNull() is CancellationException)
            assertEquals(1, engine.closes.get())
        }
    }
}
