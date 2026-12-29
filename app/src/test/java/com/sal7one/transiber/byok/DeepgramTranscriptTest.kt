package com.sal7one.transiber.byok

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepgramTranscriptTest {
    @Test fun finalUtteranceIncludesEarlierSegmentsAndExcludesReplacedInterim() {
        val transcript = DeepgramTranscript()
        assertEquals("First draft", transcript.accept(result("First draft")).interim)
        assertEquals("First part", transcript.accept(result("First part", stable = true)).interim)
        assertEquals("First part sec", transcript.accept(result("sec")).interim)
        assertEquals("First part second part", transcript.accept(result("second part", stable = true, end = true)).final)
        assertNull(transcript.finish())
        assertEquals("New utterance", transcript.accept(result("New utterance", stable = true, end = true)).final)
    }

    @Test fun emptyEndpointAndStreamEndFlushStableTextOnlyOnce() {
        val transcript = DeepgramTranscript()
        transcript.accept(result("Before the pause", stable = true))
        assertEquals("Before the pause", transcript.accept(result("", stable = true, end = true)).final)
        transcript.accept(result("Trailing stable text", stable = true))
        transcript.accept(result("unconfirmed"))
        assertEquals("Trailing stable text", transcript.finish())
        assertNull(transcript.finish())
    }

    @Test fun silenceEndpointCommitsOnlyStableWordsPreservingTheNextDraft() {
        val transcript = DeepgramTranscript()
        transcript.accept(stable("Hello", 0.3))
        transcript.accept(stable("there", 1.4))
        transcript.accept(result("next"))
        assertNull(transcript.utteranceEnd(endpoint(-1.0)))
        assertNull(transcript.utteranceEnd(JSONObject()))
        assertNull(transcript.utteranceEnd(endpoint(0.3)))
        assertEquals(DeepgramTranscript.Update("next", "Hello there"), transcript.utteranceEnd(endpoint(1.4000001)))
        assertNull(transcript.utteranceEnd(endpoint(1.4)))
        assertEquals(DeepgramTranscript.Update("next"), transcript.accept(stable("there", 1.4, end = true)))
        assertEquals("next", transcript.accept(stable("next", 2.6, end = true)).final)
        assertNull(transcript.finish())
    }

    @Test fun outOfOrderEndpointWaitsForMatchingFinalAndIgnoresStaleBoundaries() {
        val transcript = DeepgramTranscript()
        transcript.accept(result("maybe"))
        assertNull(transcript.utteranceEnd(endpoint(1.0)))
        assertEquals("yes", transcript.accept(stable("yes", 1.0)).final)
        transcript.accept(stable("yes", 2.0))
        assertNull(transcript.utteranceEnd(endpoint(1.0)))
        assertEquals("yes", transcript.utteranceEnd(endpoint(2.0))?.final)
        assertNull(transcript.finish())
    }

    private fun endpoint(time: Double) = JSONObject().put("last_word_end", time)
    private fun stable(text: String, time: Double, end: Boolean = false) = result(text, stable = true, end = end).also {
        it.getJSONObject("channel").getJSONArray("alternatives").getJSONObject(0)
            .put("words", JSONArray().put(JSONObject().put("end", time)))
    }

    private fun result(text: String, stable: Boolean = false, end: Boolean = false): JSONObject = JSONObject()
        .put("is_final", stable)
        .put("speech_final", end)
        .put("channel", JSONObject().put("alternatives", JSONArray().put(JSONObject().put("transcript", text))))
}
