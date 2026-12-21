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
