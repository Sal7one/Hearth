package com.sal7one.common_jni.translation

import com.sal7one.common_jni.speech.TranslationDirection
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class CaptionTranslationBridgeTest {
    @Test fun jisrSkipsAnEntirelyForeignScriptAndContinuesWithTheNextFinal() = runBlocking {
        val source = TranslationDirection("en", "ar")
        val seen = CopyOnWriteArrayList<String>()
        val notices = CopyOnWriteArrayList<String>()
        val finished = CompletableDeferred<Long>()
        val translator = object : CancellableTextTranslator {
            override val id = "ct2-jisr-50m-en-ar-int8"
            override val directions = setOf(source)
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                seen += text
                return "translated"
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val bridge = CaptionTranslationBridge(this, "ar", { translator },
            { id, _, _ -> finished.complete(id) }, { if (it != null) notices += it })
        try {
            assertTrue(bridge.offer(1, "안녕하세요 세계.", "en"))
            assertTrue(bridge.offer(2, "They said 안녕하세요 세계.", "en"))
            assertEquals(2L, withTimeout(3000) { finished.await() })
            assertEquals(listOf("They said 안녕하세요 세계."), seen)
            assertTrue(notices.single().contains("another script"))
            for (text in listOf("Hello", "مرحبا بالعالم", "9:30", "東京", "Москва 서울", "한글 test"))
                assertFalse(TranslationSourceEvidence.outsideJisrScripts(text))
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    private class Fake(override val id: String = "test") : CancellableTextTranslator {
        override val directions = setOf(TranslationDirection("ru", "ar"), TranslationDirection("fil", "ar"))
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        var cancelled = false; var closed = false; var calls = 0
        override suspend fun translate(text: String, direction: TranslationDirection): String {
            calls++; entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            return "translated:$text"
        }
        override fun cancel() { cancelled = true }
        override fun close() { closed = true }
    }

    private class SlowNetwork : NetworkCaptionTranslator {
        override val id = "network"
        override val directions = setOf(TranslationDirection("ru", "ar"))
        val started = CompletableDeferred<Unit>()
        val interrupted = CompletableDeferred<Unit>()
        var retired = false
        override suspend fun translate(text: String, direction: TranslationDirection): String {
            check(!retired)
            if (text == "slow") {
                started.complete(Unit)
                try { awaitCancellation() } finally { interrupted.complete(Unit) }
            }
            return text
        }
        override fun cancel() { retired = true }
        override fun close() { retired = true }
    }

    @Test fun onlyAnIdleLoadedLocalCt2ModelCanTranslateDrafts() = runBlocking {
        val remote = object : NetworkCaptionTranslator by SlowNetwork() { override val id = "ct2-network" }
        for (translator in listOf(Fake(), remote, Fake("ct2-small100-int8").apply { release.complete(Unit) })) {
            val load = CompletableDeferred<Unit>()
            val ready = CompletableDeferred<Unit>()
            val events = Channel<String>(Channel.UNLIMITED)
            val bridge = CaptionTranslationBridge(this, "ar", { load.await(); translator },
                { _, _, _ -> fail("Draft leaked to final callback") }, { events.trySend("notice") },
                progress = { if (it.startsWith("Translator ready")) ready.complete(Unit) })
            try {
                fun draft() = bridge.offerDraft("hello", "ru", { true }) { _, text, _ -> events.trySend(text) }
                assertFalse(draft())
                load.complete(Unit)
                withTimeout(3000) { ready.await() }
                if (translator.id == "ct2-small100-int8") {
                    assertFalse(bridge.offerDraft("hello", "ru", { false }) { _, _, _ -> fail("Invalid draft") })
                    assertTrue(draft())
                    assertEquals("translated:hello", withTimeout(3000) { events.receive() })
                } else assertFalse(draft())
                assertFalse(bridge.hasPendingWork)
            } finally { load.complete(Unit); bridge.close(); bridge.awaitClosed() }
            assertTrue(events.tryReceive().isFailure)
        }
    }

    @Test fun finalsDisplaceOrPromoteSpeculativeWorkAndResetForgetsIt() = runBlocking {
        for (mode in listOf("changed", "same", "reset")) {
            val fake = Fake("ct2-small100-int8")
            val ready = CompletableDeferred<Unit>()
            val events = Channel<String>(Channel.UNLIMITED)
            val bridge = CaptionTranslationBridge(this, "ar", { fake },
                { id, value, _ -> events.trySend("$id $value") }, { if (it != null) events.trySend(it) },
                capacity = 1, progress = { if (it.startsWith("Translator ready")) ready.complete(Unit) })
            try {
                fun draft() = bridge.offerDraft("same", "ru", { true }) { _, _, _ -> events.trySend("stale") }
                withTimeout(3000) { ready.await() }
                assertTrue(draft())
                withTimeout(3000) { fake.entered.await() }
                assertFalse(bridge.hasPendingWork)
                assertFalse(draft())
                if (mode == "reset") {
                    bridge.reset()
                    assertFalse(draft())
                }
                val finalText = if (mode == "changed") "changed" else "same"
                assertTrue(bridge.offer(3, finalText, "ru"))
                assertTrue(bridge.hasPendingWork)
                assertFalse(draft())
                fake.release.complete(Unit)
                withTimeout(3000) {
                    assertEquals("3 translated:$finalText", events.receive())
                    while (bridge.hasPendingWork) yield()
                }
                assertEquals(if (mode == "same") 1 else 2, fake.calls)
                assertFalse(fake.cancelled)
                assertTrue(events.tryReceive().isFailure)
            } finally { fake.release.complete(Unit); bridge.close(); bridge.awaitClosed() }
        }
    }

    @Test fun confirmedLocalDraftReusesOnlyTheExactInputAndLanguageWithinOneTimeline() = runBlocking {
        val fake = Fake("ct2-small100-int8").apply { release.complete(Unit) }
        val ready = CompletableDeferred<Unit>()
        val results = Channel<String>(Channel.UNLIMITED)
        val bridge = CaptionTranslationBridge(this, "ar", { fake },
            { id, value, _ -> results.trySend("$id $value") }, { if (it != null) results.trySend(it) },
            progress = { if (it.startsWith("Translator ready")) ready.complete(Unit) },
            reuseLocalTranslations = true)
        try {
            withTimeout(3000) { ready.await() }
            assertTrue(bridge.offerDraft("same", "ru", { true }) { _, value, _ -> results.trySend("draft $value") })
            assertEquals("draft translated:same", withTimeout(3000) { results.receive() })
            suspend fun confirm(id: Long, text: String, source: String, calls: Int) {
                assertTrue(bridge.offer(id, text, source))
                assertEquals("$id translated:$text", withTimeout(3000) { results.receive() })
                assertEquals(calls, fake.calls)
            }
            confirm(1, "same", "ru", 1)
            confirm(2, "same", "fil", 2)
            confirm(3, "same sentence", "ru", 3)
            bridge.reset()
            confirm(4, "same", "ru", 4)
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun networkResetCancelsOnlyTheObsoleteCall() = runBlocking {
        val remote = SlowNetwork()
        val events = Channel<String>(3)
        val bridge = CaptionTranslationBridge(this, "ar", { remote },
            { _, value, _ -> events.trySend(value) }, { if (it != null) events.trySend(it) })
        try {
            assertTrue(bridge.offer(1, "slow", "ru"))
            withTimeout(3000) { remote.started.await() }
            bridge.reset()
            assertTrue(bridge.offer(2, "current", "ru"))
            withTimeout(3000) {
                remote.interrupted.await()
                assertEquals("current", events.receive())
            }
            assertFalse(remote.retired)
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun sentenceRevisionCancelsOnlyItsNetworkCallAndKeepsItsPlace() = runBlocking {
        val remote = SlowNetwork()
        val events = Channel<String>(Channel.UNLIMITED)
        val bridge = CaptionTranslationBridge(this, "ar", { remote },
            { _, value, _ -> events.trySend(value) }, { if (it != null) events.trySend(it) }, capacity = 1)
        try {
            assertTrue(bridge.offer(10, "slow", "ru") { events.trySend("obsolete failure") })
            withTimeout(3000) { remote.started.await() }
            assertTrue(bridge.offer(11, "next", "ru"))
            assertTrue(bridge.offer(10, "completed sentence", "ru"))
            withTimeout(3000) {
                remote.interrupted.await()
                assertEquals("completed sentence", events.receive())
                assertEquals("next", events.receive())
                while (bridge.hasPendingWork) yield()
            }
            assertFalse(remote.retired)
            assertTrue(events.tryReceive().isFailure)
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun revisionsReplaceAFullQueueDuringPreparationWithoutCrowdingOutOtherLines() = runBlocking {
        val load = CompletableDeferred<Unit>()
        val fake = Fake().apply { release.complete(Unit) }
        val events = Channel<String>(Channel.UNLIMITED)
        val bridge = CaptionTranslationBridge(this, "ar", { load.await(); fake },
            { id, text, _ -> events.trySend("$id $text") }, { if (it != null) events.trySend(it) }, capacity = 2)
        try {
            assertTrue(bridge.offer(1, "first", "ru"))
            assertTrue(bridge.offer(2, "second", "ru"))
            repeat(10) { assertTrue(bridge.offer(1, "revision $it", "ru")) }
            load.complete(Unit)
            withTimeout(3000) {
                assertEquals("1 translated:revision 9", events.receive())
                assertEquals("2 translated:second", events.receive())
                while (bridge.hasPendingWork) yield()
            }
            assertEquals(2, fake.calls)
            assertTrue(events.tryReceive().isFailure)
        } finally { load.complete(Unit); bridge.close(); bridge.awaitClosed() }
    }

    @Test fun anInvalidatedQueuedPreviewMakesRoomForAFinal() = runBlocking {
        val load = CompletableDeferred<Unit>()
        val fake = Fake().apply { release.complete(Unit) }
        val events = Channel<String>(Channel.UNLIMITED)
        val bridge = CaptionTranslationBridge(this, "ar", { load.await(); fake },
            { _, text, _ -> events.trySend(text) }, { if (it != null) events.trySend(it) }, capacity = 1)
        try {
            var valid = true
            assertTrue(bridge.offer(1, "obsolete", "ru", valid = { valid }) { _, _, _ -> fail("Old preview") })
            valid = false
            assertTrue(bridge.offer(2, "final", "ru"))
            load.complete(Unit)
            assertEquals("translated:final", withTimeout(3000) { events.receive() })
            assertEquals(1, fake.calls)
        } finally { load.complete(Unit); bridge.close(); bridge.awaitClosed() }
    }

    @Test fun aRunningNativePreviewCanBeRevisedOrPromotedWithoutRetiringTheModel() = runBlocking {
        for (finalText in listOf("unchanged", "revised sentence")) {
            val fake = Fake()
            val events = Channel<String>(Channel.UNLIMITED)
            val bridge = CaptionTranslationBridge(this, "ar", { fake },
                { _, value, _ -> events.trySend(value) }, { if (it != null) events.trySend(it) }, capacity = 1)
            try {
                assertTrue(bridge.offer(1, "unchanged", "ru", valid = { true },
                    onFailure = { events.trySend("obsolete failure") }) { _, _, _ -> events.trySend("stale preview") })
                withTimeout(3000) { fake.entered.await() }
                assertTrue(bridge.offer(2, "next", "ru"))
                assertTrue(bridge.offer(1, finalText, "ru"))
                fake.release.complete(Unit)
                withTimeout(3000) {
                    assertEquals("translated:$finalText", events.receive())
                    assertEquals("translated:next", events.receive())
                    while (bridge.hasPendingWork) yield()
                }
                assertEquals(if (finalText == "unchanged") 2 else 3, fake.calls)
                assertFalse(fake.cancelled)
                assertTrue(events.tryReceive().isFailure)
            } finally { fake.release.complete(Unit); bridge.close(); bridge.awaitClosed() }
        }
    }

    @Test fun onlyTheCurrentRevisionSignalsTranslationFailure() = runBlocking {
        for (failedAtLoad in listOf(false, true)) {
            val load = CompletableDeferred<Unit>()
            val events = Channel<String>(Channel.UNLIMITED)
            val bridge = CaptionTranslationBridge(this, "ar", {
                load.await()
                if (failedAtLoad) error("could not open")
                Fake()
            }, { _, _, _ -> fail("Unexpected translation") }, { if (it != null) events.trySend(it) })
            try {
                assertTrue(bridge.offer(1, "old", "ja") { events.trySend("old failure") })
                assertTrue(bridge.offer(1, "joined", "ja") { events.trySend("current failure") })
                load.complete(Unit)
                withTimeout(3000) {
                    assertTrue(events.receive().contains(if (failedAtLoad) "could not open" else "ja → ar"))
                    assertEquals("current failure", events.receive())
                    while (bridge.hasPendingWork) yield()
                }
                assertTrue(events.tryReceive().isFailure)
            } finally { load.complete(Unit); bridge.close(); bridge.awaitClosed() }
        }
    }

    @Test fun networkDeadlineAbortsOneCallAndKeepsTranslating() = runBlocking {
        val remote = SlowNetwork()
        val events = Channel<String>(3)
        val bridge = CaptionTranslationBridge(this, "ar", { remote },
            { _, value, _ -> events.trySend(value) }, { if (it != null) events.trySend(it) },
            clock = { 0L }, maxAgeMs = 100L)
        try {
            assertTrue(bridge.offer(1, "slow", "ru"))
            withTimeout(3000) {
                remote.interrupted.await()
                assertTrue(events.receive().contains("timed out"))
                assertTrue(bridge.offer(2, "current", "ru"))
                assertEquals("current", events.receive())
            }
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun bridgePreparesOnlyTheSelectedTargetOnceBeforeAnyFinal() = runBlocking {
        val prepared = CompletableDeferred<String>()
        var requests = 0
        val translator = object : CancellableTextTranslator {
            override val id = "single-target"
            override val directions: Set<TranslationDirection> get() = error("Requested every pair")
            override fun captionDirections(target: String): Set<TranslationDirection> {
                requests++
                prepared.complete(target)
                return setOf(TranslationDirection("en", target))
            }
            override suspend fun translate(text: String, direction: TranslationDirection) = "ok"
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val emitted = Channel<Long>(2)
        val bridge = CaptionTranslationBridge(this, "ar", { translator }, { id, _, _ -> emitted.trySend(id) }, {})
        try {
            assertEquals("ar", withTimeout(3000) { prepared.await() })
            repeat(2) {
                assertTrue(bridge.offer(it.toLong(), "test", "en"))
                assertEquals(it.toLong(), withTimeout(3000) { emitted.receive() })
            }
            assertEquals(1, requests)
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun repeatsKeepIdsAndResetForgetsThePreviousTimeline() = runBlocking {
        for (reuse in listOf(true, false)) {
            val fake = Fake().apply { release.complete(Unit) }
            val ids = Channel<Long>(4)
            val bridge = CaptionTranslationBridge(this, "ar", { fake }, { id, _, _ -> ids.trySend(id) }, {},
                reuseLocalTranslations = reuse)
            try {
                suspend fun submit(id: Long, source: String) {
                    assertTrue(bridge.offer(id, "hello", source))
                    assertEquals(id, withTimeout(3000) { ids.receive() })
                }
                submit(1, "ru")
                submit(2, "ru")
                submit(3, "fil")
                assertEquals(if (reuse) 2 else 3, fake.calls)
                bridge.reset()
                submit(4, "ru")
                assertEquals(if (reuse) 3 else 4, fake.calls)
            } finally { bridge.close(); bridge.awaitClosed() }
        }
    }

    @Test fun failedLocalTranslationDoesNotPoisonTheNextAttempt() = runBlocking {
        val events = Channel<String>(3)
        var calls = 0
        val fake = object : CancellableTextTranslator {
            override val id = "local"
            override val directions = setOf(TranslationDirection("ru", "ar"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                if (++calls == 1) error("failed inference")
                return "ok"
            }
            override fun cancel() {}
            override fun close() {}
        }
        val bridge = CaptionTranslationBridge(this, "ar", { fake }, { _, text, _ -> events.trySend(text) },
            { if (it != null) events.trySend(it) }, reuseLocalTranslations = true)
        try {
            for ((index, expected) in listOf("failed inference", "ok", "ok").withIndex()) {
                assertTrue(bridge.offer(index.toLong(), "привет", "ru"))
                assertEquals(expected, withTimeout(3000) { events.receive() })
            }
            assertEquals(2, calls)
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun queueIsBoundedAndAttachesToStableIds() = runBlocking {
        val fake = Fake(); val outputs = CopyOnWriteArrayList<Long>(); val errors = CopyOnWriteArrayList<String>()
        val complete = CompletableDeferred<Unit>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake }, { id, _, _ -> outputs.add(id); if(outputs.size == 2) complete.complete(Unit) }, { it?.let(errors::add) }, capacity = 1)
        try {
            assertTrue(bridge.offer(10, "first", "ru-RU")); withTimeout(3000) { fake.entered.await() }
            assertTrue(bridge.offer(11, "second", "ru")); assertFalse(bridge.offer(12, "overflow", "ru"))
            assertTrue(errors.any { "queue is full" in it })
            fake.release.complete(Unit); withTimeout(3000) { complete.await() }
            assertEquals(listOf(10L, 11L), outputs.toList())
        } finally { bridge.close(); fake.release.complete(Unit); bridge.awaitClosed() }
        assertTrue(fake.closed)
    }
    @Test fun disablingCancelsInferenceAndDiscardsLateResult() = runBlocking {
        val fake = Fake(); val outputs = CopyOnWriteArrayList<Long>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake }, { id, _, _ -> outputs.add(id) }, {})
        bridge.offer(1, "test", "ru"); withTimeout(3000) { fake.entered.await() }
        bridge.close(); assertTrue(fake.cancelled)
        fake.release.complete(Unit); bridge.awaitClosed()
        assertTrue(outputs.isEmpty()); assertTrue(fake.closed); assertFalse(bridge.offer(2, "late", "ru"))
    }
    @Test fun unknownAndUnsupportedSourcesAreNotGuessed() = runBlocking {
        val fake = Fake(); val errors = CopyOnWriteArrayList<String>(); val ready = CompletableDeferred<Unit>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake }, { _, _, _ -> fail("Unexpected translation") }, { if(it != null) { errors.add(it); if(errors.size == 2) ready.complete(Unit) } })
        bridge.offer(1, "mixed", "mul"); bridge.offer(2, "unsupported", "ja")
        withTimeout(3000) { ready.await() }; bridge.close(); bridge.awaitClosed()
        assertEquals(0, fake.calls); assertTrue(errors.any { "unknown or mixed" in it }); assertTrue(errors.any { "ja → ar" in it })
    }
    @Test fun autoCapableTranslatorReceivesUnknownSourceWithoutGuessing() = runBlocking {
        val autoCall = CompletableDeferred<Pair<String, String>>()
        val output = CompletableDeferred<String>()
        val translator = object : CancellableTextTranslator {
            override val id = "provider-auto"
            override val directions = emptySet<TranslationDirection>()
            override val supportsAutoSource = true
            override suspend fun translate(text: String, direction: TranslationDirection): String =
                throw AssertionError("Explicit translation was not expected")
            override suspend fun translateAuto(text: String, target: String): String {
                autoCall.complete(text to target)
                return "translated:$text"
            }
            override fun cancel() {}
            override fun close() {}
        }
        val bridge = CaptionTranslationBridge(this, "ar", { translator },
            { _, text, _ -> output.complete(text) }, { error -> if (error != null) fail(error) })
        try {
            assertTrue(bridge.offer(23, "Bonjour", null))
            assertEquals("Bonjour" to "ar", withTimeout(3000) { autoCall.await() })
            assertEquals("translated:Bonjour", withTimeout(3000) { output.await() })
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun missingNemotronLanguageCanStillTranslateCyrillicThroughTheSelectedRoute() = runBlocking {
        val fake = Fake().apply { release.complete(Unit) }
        val translated = CompletableDeferred<Long>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake }, { id, _, _ -> translated.complete(id) }, {})
        try {
            assertTrue(bridge.offer(17, "Это русская речь", null))
            assertEquals(17L, withTimeout(3000) { translated.await() })
            assertEquals(1, fake.calls)
        } finally { bridge.close(); bridge.awaitClosed() }
    }
    @Test fun broadModelKeepsUnknownSharedScriptsCcAndPreservesExplicitScriptTarget() = runBlocking {
        val calls = CopyOnWriteArrayList<TranslationDirection>()
        val unknown = CompletableDeferred<String>()
        val output = CompletableDeferred<Long>()
        val engine = object : CancellableTextTranslator {
            override val id = "index-translate-2b-q4"
            override val directions = TranslationCatalog.find(id).directions
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                calls.add(direction)
                return "translated"
            }
            override fun cancel() {}
            override fun close() {}
        }
        val bridge = CaptionTranslationBridge(this, "sr-Latn", { engine },
            { id, _, _ -> output.complete(id) }, { if (it != null) unknown.complete(it) })
        try {
            bridge.offer(1, "هذه جملة عربية", null)
            assertTrue(withTimeout(3000) { unknown.await() }.contains("unknown or mixed"))
            assertTrue(calls.isEmpty())
            bridge.offer(2, "هذه جملة عربية", "ar-SA")
            assertEquals(2L, withTimeout(3000) { output.await() })
            assertEquals(listOf(TranslationDirection("ar", "sr-Latn")), calls.toList())
        } finally { bridge.close(); bridge.awaitClosed() }
    }
    @Test fun staleInferenceDoesNotPublish() = runBlocking {
        val fake = Fake(); var now = 0L; val noticed = CompletableDeferred<String>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake }, { _, _, _ -> fail("Stale result") }, { if(it != null) noticed.complete(it) }, clock = { now }, maxAgeMs = 100)
        bridge.offer(1, "test", "ru"); withTimeout(3000) { fake.entered.await() }; now = 101
        fake.release.complete(Unit); assertTrue(withTimeout(3000) { noticed.await() }.contains("too late"))
        bridge.close(); bridge.awaitClosed()
    }
    @Test fun cancellationDuringLoadClosesModel() = runBlocking {
        val started = CompletableDeferred<Unit>(); val load = CompletableDeferred<Unit>(); val fake = Fake()
        val bridge = CaptionTranslationBridge(this, "ar", { started.complete(Unit); load.await(); fake }, { _, _, _ -> fail("Cancelled load") }, {})
        bridge.offer(1, "test", "ru"); withTimeout(3000) { started.await() }; bridge.close(); load.complete(Unit)
        bridge.awaitClosed(); assertTrue(fake.closed); assertEquals(0, fake.calls)
    }
    @Test fun startupDoesNotExpireTheFirstCaptionAndModelOpensOnlyOnce() = runBlocking {
        val loading = CompletableDeferred<Unit>(); val finishLoad = CompletableDeferred<Unit>()
        val fake = Fake(); fake.release.complete(Unit)
        var now = 0L; var opens = 0
        val output = CompletableDeferred<Long>()
        val bridge = CaptionTranslationBridge(this, "ar", {
            opens++; loading.complete(Unit); finishLoad.await(); fake
        }, { id, _, _ -> output.complete(id) }, {}, clock = { now }, maxAgeMs = 100)
        loading.await(); bridge.offer(9, "Русский текст", "ru-RU")
        now = 1000; finishLoad.complete(Unit)
        assertEquals(9L, withTimeout(3000) { output.await() })
        bridge.close(); bridge.awaitClosed(); assertEquals(1, opens)
    }
    @Test fun resetDiscardsInFlightAndQueuedCaptionsWithoutReloadingModel() = runBlocking {
        val fake = Fake(); val outputs = CopyOnWriteArrayList<Long>()
        val done = CompletableDeferred<Unit>(); var opens = 0
        val bridge = CaptionTranslationBridge(this, "ar", { opens++; fake }, { id, _, _ ->
            outputs.add(id); done.complete(Unit)
        }, {}, capacity = 1)
        try {
            bridge.offer(1, "old in flight", "ru")
            withTimeout(3000) { fake.entered.await() }
            assertTrue(bridge.hasPendingWork)
            assertTrue(bridge.offer(2, "old queued", "ru"))
            bridge.reset()
            assertFalse(bridge.hasPendingWork)
            assertFalse(fake.cancelled); assertFalse(fake.closed)
            assertTrue(bridge.offer(3, "new video", "ru"))
            assertTrue(bridge.hasPendingWork)
            fake.release.complete(Unit)
            withTimeout(3000) { done.await(); while (bridge.hasPendingWork) yield() }
            assertEquals(listOf(3L), outputs.toList())
            assertEquals(2, fake.calls); assertEquals(1, opens)
        } finally { bridge.close(); fake.release.complete(Unit); bridge.awaitClosed() }
    }

    @Test fun resetWhileLoadingKeepsOneLoadAndOnlyNewTimeline() = runBlocking {
        val started = CompletableDeferred<Unit>(); val finishLoad = CompletableDeferred<Unit>()
        val fake = Fake().also { it.release.complete(Unit) }
        val outputs = CopyOnWriteArrayList<Long>(); val done = CompletableDeferred<Unit>()
        var opens = 0
        val bridge = CaptionTranslationBridge(this, "ar", {
            opens++; started.complete(Unit); finishLoad.await(); fake
        }, { id, _, _ -> outputs.add(id); done.complete(Unit) }, {})
        try {
            withTimeout(3000) { started.await() }
            bridge.offer(1, "old", "ru"); assertTrue(bridge.hasPendingWork)
            bridge.reset(); bridge.reset(); assertFalse(bridge.hasPendingWork)
            bridge.offer(2, "current", "ru"); finishLoad.complete(Unit)
            withTimeout(3000) { done.await(); while (bridge.hasPendingWork) yield() }
            assertEquals(listOf(2L), outputs.toList())
            assertEquals(1, opens); assertEquals(1, fake.calls)
        } finally { bridge.close(); finishLoad.complete(Unit); bridge.awaitClosed() }
    }

    @Test fun resetSuppressesOldInferenceErrorAndAllowsNewRequest() = runBlocking {
        val fake = Fake(); val errors = CopyOnWriteArrayList<String>()
        val done = CompletableDeferred<Unit>()
        val translator = object : CancellableTextTranslator by fake {
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                if (text == "old") {
                    fake.entered.complete(Unit)
                    withContext(NonCancellable) { fake.release.await() }
                    error("old native failure")
                }
                return "new translation"
            }
        }
        val bridge = CaptionTranslationBridge(this, "ar", { translator }, { id, _, _ ->
            assertEquals(2L, id); done.complete(Unit)
        }, { it?.let(errors::add) })
        try {
            bridge.offer(1, "old", "ru"); withTimeout(3000) { fake.entered.await() }
            bridge.reset(); bridge.offer(2, "new", "ru"); fake.release.complete(Unit)
            withTimeout(3000) { done.await(); while (bridge.hasPendingWork) yield() }
            assertTrue(errors.isEmpty())
        } finally { bridge.close(); fake.release.complete(Unit); bridge.awaitClosed() }
    }

    @Test fun pendingWorkClearsAfterRejectedDirectionAndClose() = runBlocking {
        val fake = Fake(); val rejected = CompletableDeferred<Unit>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake }, { _, _, _ -> fail("Unexpected translation") }, {
            if (it != null) rejected.complete(Unit)
        })
        bridge.offer(1, "unknown source", "mul")
        withTimeout(3000) { rejected.await(); while (bridge.hasPendingWork) yield() }
        bridge.offer(2, "accepted", "ru"); withTimeout(3000) { fake.entered.await() }
        assertTrue(bridge.hasPendingWork)
        bridge.close(); assertFalse(bridge.hasPendingWork)
        bridge.reset(); assertFalse(bridge.offer(3, "closed", "ru"))
        fake.release.complete(Unit); bridge.awaitClosed()
    }

    @Test fun closingOneBridgeDoesNotCancelOrPublishIntoAnother() = runBlocking {
        val first = Fake(); val second = Fake()
        val done = CompletableDeferred<String>()
        val retired = CaptionTranslationBridge(this, "ar", { first }, { _, _, _ -> fail("Retired result") }, {})
        val active = CaptionTranslationBridge(this, "ar", { second }, { _, text, _ -> done.complete(text) }, {})
        try {
            retired.offer(1, "old page", "ru"); active.offer(1, "new page", "ru")
            withTimeout(3000) { first.entered.await(); second.entered.await() }
            retired.close(); first.release.complete(Unit); retired.awaitClosed()
            assertTrue(first.closed); assertFalse(second.cancelled); assertFalse(second.closed)
            second.release.complete(Unit)
            assertEquals("translated:new page", withTimeout(3000) { done.await() })
        } finally {
            retired.close(); active.close(); first.release.complete(Unit); second.release.complete(Unit)
            retired.awaitClosed(); active.awaitClosed()
        }
    }

    @Test fun completedLineReportsPreparationQueueAndInferenceSeparately() = runBlocking {
        val now = AtomicLong(0)
        val releaseLoad = CompletableDeferred<Unit>()
        val result = CompletableDeferred<TranslationTiming>()
        val progress = CopyOnWriteArrayList<String>()
        val fake = Fake()
        val bridge = CaptionTranslationBridge(this, "ar", {
            releaseLoad.await(); fake
        }, { _, _, stages -> result.complete(stages) }, {}, clock = now::get, progress = progress::add)
        try {
            bridge.offer(5, "hello", "ru")
            now.set(50); releaseLoad.complete(Unit)
            withTimeout(3000) { fake.entered.await() }
            now.set(65)
            fake.release.complete(Unit)
            val stages = withTimeout(3000) { result.await() }
            assertEquals(50L, stages.preparationMs)
            assertEquals(0L, stages.queueMs)
            assertEquals(15L, stages.inferenceMs)
            assertEquals(65L, stages.totalMs)
            withTimeout(3000) { while (bridge.hasPendingWork) yield() }
            assertTrue(progress.last().startsWith("Translating ru → ar"))
        } finally { bridge.close(); releaseLoad.complete(Unit); fake.release.complete(Unit); bridge.awaitClosed() }
    }

    @Test fun inferenceFailureRestoresReadyProgressAndKeepsRealError() = runBlocking {
        val progress = CopyOnWriteArrayList<String>()
        val error = CompletableDeferred<String>()
        val translator = object : CancellableTextTranslator {
            override val id = "broken"
            override val directions = setOf(TranslationDirection("zh", "en"))
            override suspend fun translate(text: String, direction: TranslationDirection): String =
                throw IllegalStateException("native decoder failed")
            override fun cancel() {}
            override fun close() {}
        }
        val bridge = CaptionTranslationBridge(this, "en", { translator }, { _, _, _ -> fail("No result expected") },
            { if (it != null) error.complete(it) }, progress = progress::add)
        try {
            assertTrue(bridge.offer(4, "中文", "zh"))
            assertEquals("native decoder failed", withTimeout(3000) { error.await() })
            withTimeout(3000) { while (bridge.hasPendingWork) yield() }
            assertEquals("Translator ready", progress.last())
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun sameLanguageFinalIsExplicitPassThroughWithoutInferenceOrFailure() = runBlocking {
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val translator = object : CancellableTextTranslator {
            override val id = "ct2-small100-int8"
            override val directions = setOf(TranslationDirection("en", "es"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                calls.incrementAndGet()
                fail("Same-language final must never invoke translator.translate")
                return ""
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val ready = CompletableDeferred<Unit>()
        val progress = CopyOnWriteArrayList<String>()
        val notices = CopyOnWriteArrayList<String>()
        val failures = Channel<Long>(Channel.UNLIMITED)
        val bridge = CaptionTranslationBridge(this, "es", { translator },
            { _, _, _ -> fail("Same-language final must not deliver a fabricated translation") },
            { if (it != null) notices += it },
            progress = {
                progress += it
                if (it.startsWith("Translator ready")) ready.complete(Unit)
            })
        try {
            withTimeout(3000) { ready.await() }
            assertTrue(bridge.offer(10L, "¿Cómo estás?", "es-ES", onFailure = { failures.trySend(10L) }))
            withTimeout(3000) { while (bridge.hasPendingWork) yield() }
            assertEquals(0, calls.get())
            assertTrue("Same-language pass-through must not call onFailure", failures.tryReceive().isFailure)
            assertTrue("Same-language pass-through must not emit an error notice", notices.isEmpty())
            assertEquals("Translator ready · waiting for a completed caption", progress.last())
        } finally { bridge.close(); bridge.awaitClosed() }
    }

    @Test fun inFlightFailingDraftNeverSilentlyPromotesOrDropsIdenticalFinal() = runBlocking {
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val draftEntered = CompletableDeferred<Unit>()
        val releaseDraft = CompletableDeferred<Unit>()
        val draftThrewBarrier = CompletableDeferred<Unit>()
        val draftThrew = java.util.concurrent.atomic.AtomicBoolean(false)
        val offeredFinal = java.util.concurrent.atomic.AtomicBoolean(false)
        val translator = object : CancellableTextTranslator {
            override val id = "ct2-small100-int8"
            override val directions = setOf(TranslationDirection("ru", "ar"))
            override suspend fun translate(text: String, direction: TranslationDirection): String {
                if (calls.incrementAndGet() == 1) {
                    draftEntered.complete(Unit)
                    withContext(NonCancellable) { releaseDraft.await() }
                    draftThrew.set(true)
                    try {
                        throw IllegalStateException("transient draft failure")
                    } finally {
                        draftThrewBarrier.complete(Unit)
                    }
                }
                return "translated:$text"
            }
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val ready = CompletableDeferred<Unit>()
        val results = Channel<String>(Channel.UNLIMITED)
        val notices = CopyOnWriteArrayList<String>()
        val failures = Channel<Long>(Channel.UNLIMITED)
        lateinit var bridge: CaptionTranslationBridge
        bridge = CaptionTranslationBridge(this, "ar", { translator },
            { id, value, _ -> results.trySend("$id $value") },
            { if (it != null) notices += it },
            progress = { if (it.startsWith("Translator ready")) ready.complete(Unit) })
        try {
            withTimeout(3000) { ready.await() }
            assertTrue(bridge.offerDraft("same", "ru", valid = {
                if (draftThrew.get() && offeredFinal.compareAndSet(false, true)) {
                    assertTrue(bridge.offer(42L, "same", "ru", onFailure = { failures.trySend(42L) }))
                }
                true
            }) { _, _, _ -> fail("Failed draft must not deliver") })
            withTimeout(3000) { draftEntered.await() }
            releaseDraft.complete(Unit)
            withTimeout(3000) { draftThrewBarrier.await() }
            if (offeredFinal.compareAndSet(false, true)) {
                assertTrue(bridge.offer(42L, "same", "ru", onFailure = { failures.trySend(42L) }))
            }
            assertEquals("42 translated:same", withTimeout(3000) { results.receive() })
            withTimeout(3000) { while (bridge.hasPendingWork) yield() }
            assertEquals(2, calls.get())
            assertTrue("Confirmed final must not fail when retry succeeds", failures.tryReceive().isFailure)
            assertTrue("Transient draft error must not surface as a final notice", notices.isEmpty())
        } finally { releaseDraft.complete(Unit); bridge.close(); bridge.awaitClosed() }
    }

    @Test fun replacingRunningLineCountsTowardQueueCapacityByRequestIdentity() = runBlocking {
        val fake = Fake()
        val outputs = Channel<String>(Channel.UNLIMITED)
        val notices = CopyOnWriteArrayList<String>()
        val bridge = CaptionTranslationBridge(this, "ar", { fake },
            { id, value, _ -> outputs.trySend("$id $value") },
            { if (it != null) notices += it },
            capacity = 1)
        try {
            assertTrue(bridge.offer(1L, "first", "ru"))
            withTimeout(3000) { fake.entered.await() }
            assertTrue(bridge.offer(1L, "revised", "ru"))
            val acceptedOverflow = bridge.offer(2L, "second", "ru")
            assertFalse("Replacing the running line already fills capacity=1", acceptedOverflow)
            assertTrue(notices.any { "queue is full" in it })
            fake.release.complete(Unit)
            assertEquals("1 translated:revised", withTimeout(3000) { outputs.receive() })
            withTimeout(3000) { while (bridge.hasPendingWork) yield() }
            assertTrue(outputs.tryReceive().isFailure)
        } finally { fake.release.complete(Unit); bridge.close(); bridge.awaitClosed() }
    }
}
