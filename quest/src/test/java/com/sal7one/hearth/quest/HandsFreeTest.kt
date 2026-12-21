package com.sal7one.hearth.quest

import com.sal7one.hearth.core.live.LiveConversation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

internal class TestUtterances : LiveInput {
    var stops = 0
    lateinit var emit: (String) -> Unit
    lateinit var preview: (String) -> Unit

    override fun start(
        onPartial: (String) -> Unit, onFinal: (String) -> Unit, onDiscard: () -> Unit,
        onStatus: (String) -> Unit, onFatal: (String) -> Unit, onReady: () -> Unit,
    ) {
        emit = onFinal
        preview = onPartial
        onReady()
        onStatus("Listening in English…")
    }

    override fun stop() { stops++ }
}

class HandsFreeTest {
    @Test fun reacquisitionWaitsForANewTurnEvenIfTheWordsRepeat() = runBlocking {
        val live = LiveConversation(this, "es", { 1_000 }) { "Buenos días." }
        val face = LiveFaceCaptions()
        fun track(state: FaceState) = face.tracking(state, live.state.value)
        fun display() = live.state.value.reading(1_000).also(face::update)

        track(FaceState.FOLLOWING)
        live.partial("good")
        display()
        assertEquals("good", face.line?.original)
        track(FaceState.SEARCHING)
        assertNull(face.line)
        track(FaceState.FOLLOWING)
        live.finish("good morning")
        yield()
        assertEquals("Buenos días.", display().line?.translation)
        assertNull(face.line)

        live.finish("good morning")
        display()
        assertNull(face.line) // The panel still shows the earlier translation while we wait.
        yield()
        display()
        assertEquals("Buenos días.", face.line?.translation)
        track(FaceState.AMBIGUOUS)
        assertNull(face.line)
        live.finish("good morning")
        yield()
        track(FaceState.FOLLOWING)
        assertEquals("Buenos días.", display().line?.translation)
        assertNull(face.line)
        live.stop()
    }

    @Test fun discardedDraftDoesNotBlockTheNextUtterance() = runBlocking {
        val live = LiveConversation(this, "es", { 1_000 }) { "Hola." }
        val face = LiveFaceCaptions()
        live.partial("old")
        face.tracking(FaceState.FOLLOWING, live.state.value)
        face.update(live.state.value.reading(1_000))
        assertNull(face.line)
        live.discardPartial()
        face.discarded(live.state.value)
        live.finish("hello")
        yield()
        face.update(live.state.value.reading(1_000))
        assertEquals("Hola.", face.line?.translation)
        live.stop()
    }

    @Test fun displayExpiresAndKeepsPairsIntact() = runBlocking {
        val live = LiveConversation(this, "es", { 1_000 }) { "Buenos días." }
        live.partial("good")
        assertEquals("good", live.state.value.reading(1_000).line?.original)
        live.finish("good morning")
        yield()
        live.partial("how are")
        assertEquals(ShortCaption("good morning", "Buenos días."), live.state.value.reading(2_000).line)
        assertEquals("how are", live.state.value.reading(8_001).line?.original)
        live.discardPartial()
        assertNull(live.state.value.reading(8_001).line)
        live.stop()
    }

    @Test fun offlineModelReceivesSentenceCaseForUnpunctuatedVoskOutput() {
        assertEquals("Where did you leave the keys?", forTranslation("where did you leave the keys"))
        assertEquals("We are going to the park.", forTranslation("we are going to the park"))
        assertEquals("Hi!", forTranslation("Hi!"))
    }
}
