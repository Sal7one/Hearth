package com.sal7one.hearth.quest

import com.sal7one.common_jni.model.ModelIntegrityException
import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CancellableTextTranslator
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.hearth.core.live.LiveTranslationFailure
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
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

    private class LocalInput(val mic: TestUtterances = TestUtterances()) : LocalLiveInput, LiveInput by mic {
        val ready = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        lateinit var fail: (String) -> Unit
        override fun prepare(scope: CoroutineScope, onFatal: (String) -> Unit) {
            fail = onFatal
            scope.launch {
                try {
                    ready.complete(Unit)
                    awaitCancellation()
                } finally {
                    released.complete(Unit)
                }
            }
        }
    }

    private fun CoroutineScope.live(): HandsFree {
        val type = RoomControls::class.java
        val room = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            check(method.name == "liveLayout" || method.name == "camera")
            null
        } as RoomControls
        return HandsFree(this, room) { 1_000L }
    }

    @Test fun localSpeechPreparesAlongsideTranslationButCaptureWaitsForBoth() = runBlocking {
        withTimeout(5_000) {
            val live = live()
            val input = LocalInput()
            val engine = Engine()
            val translation = CompletableDeferred<Unit>()
            live.start(input, "es", null) {
                translation.await()
                LiveModel.acquire { engine }
            }
            input.ready.await()
            assertFalse(live.microphone)
            translation.complete(Unit)
            while (!live.microphone) yield()
            live.stop()
            input.released.await()
            engine.released.await()
            assertEquals(1, input.mic.stops)
            assertEquals(1, engine.closes.get())
        }
    }

    @Test fun failedSpeechPreparationCancelsTranslationAndCannotStopANewSession() = runBlocking {
        withTimeout(5_000) {
            val live = live()
            val input = LocalInput()
            live.start(input, "es", null) { awaitCancellation() }
            input.ready.await()
            input.fail("Speech failed")
            input.released.await()
            assertFalse(live.active)
            assertFalse(live.microphone)
            assertEquals("Speech failed", live.status)
            val next = LocalInput()
            live.start(next, "es", null) { awaitCancellation() }
            next.ready.await()
            input.fail("Stale failure")
            assertTrue(live.active)
            live.stop()
            next.released.await()
            assertEquals(1, next.mic.stops)
        }
    }

    @Test fun lateTranslationFailureDoesNotStopARapidRestart() = runBlocking {
        withTimeout(5_000) {
            val live = live()
            val first = LocalInput()
            live.start(first, "es", null) {
                try {
                    awaitCancellation()
                } finally {
                    throw LiveTranslationFailure("Old model open failed")
                }
            }
            first.ready.await()
            live.stop()
            val next = LocalInput()
            live.start(next, "es", null) { awaitCancellation() }
            first.released.await()
            next.ready.await()
            assertTrue(live.active)
            live.stop()
            next.released.await()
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
