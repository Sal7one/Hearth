package com.sal7one.transiber.byok

import org.json.JSONObject

/** Timestamp events supplement a committed transcript; they must not duplicate it. */
internal sealed interface ScribeEvent {
    data object Connected : ScribeEvent
    data class Partial(val text: String) : ScribeEvent
    data class Final(val text: String) : ScribeEvent
    data class Error(val message: String) : ScribeEvent
    data object Ignore : ScribeEvent
    companion object {
        fun parse(raw: String): ScribeEvent {
            val event = JSONObject(raw)
            val kind = event.get("message_type") as String
            fun text() = event.get("text") as String
            return when (kind) {
                "session_started" -> Connected
                "partial_transcript" -> Partial(text())
                "committed_transcript" -> Final(text())
                // These can be revisions, hints or supplements, never a second settled turn.
                "committed_transcript_with_timestamps", "edited_transcript", "eager_end_of_turn" -> Ignore
                "auth_error" -> Error("auth_error: Invalid API key")
                "quota_exceeded" -> Error("quota_exceeded: Check ElevenLabs credits")
                "rate_limited", "queue_overflow", "resource_exhausted", "chunk_size_exceeded", "throttled",
                "input_error", "invalid_request", "invalid_request_error", "transcriber_error",
                "insufficient_audio_activity", "session_time_limit_exceeded", "unaccepted_terms" -> Error(kind)
                // Untrusted error bodies may echo the credential, audio, or transcript.
                else -> if (event.has("error") || kind == "error" || kind.endsWith("_error"))
                    Error("Scribe service error") else Ignore
            }
        }
    }
}
