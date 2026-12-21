package com.sal7one.hearth.core.live

import com.sal7one.hearth.core.CaptionSegment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivePresentationTest {
    private val ready = LiveUpdate.Ready("en-ar", "en", "ar", diarization = true, textTranslation = true, voice = true)
    private val initial = LivePresentation("a").reduce(LiveEvent("a", 1, ready), 0).state
    private val source = CaptionSegment("turn", "Cup", speaker = 8)
    private val finalLine = LiveUpdate.Caption(source, 1, settled = false)
    private val translated = LiveUpdate.Caption(source.copy(translation = "كوب"), 2, settled = true)

    private fun LivePresentation.applyNext(update: LiveUpdate, speak: Boolean = false) =
        reduce(LiveEvent(session, watermark + 1, update), atMs = 100, readAloud = speak)

    @Test fun finalOnlyRouteKeepsOneImmutableOriginalWithASessionSpeaker() {
        val partial = finalLine.copy(segment = source.copy(final = false))
        assertTrue(initial.applyNext(partial).state.turns.isEmpty())
        assertTrue(initial.applyNext(finalLine.copy(segment = source.copy(speaker = 9))).state.turns.isEmpty())
        val accepted = initial.applyNext(finalLine).state
        assertNull(accepted.applyNext(translated).readAloud)
        val settled = accepted.applyNext(translated, speak = true)
        assertEquals(translated, settled.readAloud)
        val revised = settled.state.applyNext(translated.copy(revision = 3), speak = true)
        assertNull(revised.readAloud)
        val line = revised.state.turns.getValue("turn")
        assertEquals("Cup", line.caption.segment.original)
        assertEquals(8, line.caption.segment.speaker)
        assertNull(line.partialAtMs)
        for (stale in listOf(finalLine, translated.copy(segment = source.copy(original = "Changed"), revision = 4),
            finalLine.copy(revision = 4))) {
            assertEquals(line, revised.state.applyNext(stale).state.turns.getValue("turn"))
        }
    }

    @Test fun waitForMissingEventsAndKeepFinalsAfterFailure() {
        val accepted = initial.applyNext(finalLine).state
        assertEquals(accepted, accepted.reduce(LiveEvent("b", 3, translated), 200).state)
        val gap = accepted.reduce(LiveEvent("a", 4, translated), 200)
        assertEquals(2L, gap.replayAfter)
        assertEquals(accepted, gap.state)
        val aborted = gap.state.abort()
        assertEquals(aborted, aborted.applyNext(translated, speak = true).state)
        val failed = accepted.applyNext(LiveUpdate.Error("stt", "failed", "Lost input", false)).state
        assertTrue(failed.stopped)
        assertEquals("failed", failed.lastError?.code)
        assertEquals(finalLine, failed.turns.getValue("turn").caption)
        assertEquals(failed, failed.applyNext(translated, speak = true).state)
        val closed = failed.applyNext(LiveUpdate.Closed("tail_incomplete", 41)).state
        assertEquals("tail_incomplete", closed.closedReason)
        assertEquals(41, closed.acceptedThrough)
        assertEquals(4L, closed.watermark)
    }

    @Test fun ignoreStaleLabelSelectionsAndStopVoiceOnClose() {
        val selection = LiveSelection("one", 2)
        val response = LiveUpdate.Label(selection, "manual", "cup", "كوب")
        val selected = initial.select(selection)
        assertNull(selected.applyNext(response.copy(selection = LiveSelection("two", 2))).state.label)
        assertNull(selected.applyNext(response.copy(selection = LiveSelection("one", 1))).state.label)
        val visible = selected.applyNext(response).state
        assertEquals(response, visible.label)
        assertNull(visible.select(null).applyNext(response).state.label)
        val settled = visible.applyNext(translated).state
        val playing = LiveUpdate.Voice("turn", 2, true)
        assertNull(settled.applyNext(playing.copy(revision = 1)).state.playing)
        val active = settled.applyNext(playing).state
        assertEquals(playing, active.playing)
        val closed = active.applyNext(LiveUpdate.Closed("aborted")).state
        assertNull(closed.playing)
        assertEquals(closed, closed.applyNext(response).state)
    }
}
