package com.sal7one.transiber.caption

import com.sal7one.common_jni.speech.SpeechBackend
import com.sal7one.common_jni.speech.SpeechProfile

/** What can appear before a caption is committed. A preview can be revised or discarded. */
internal enum class SpeechDeliveryOutput { NATIVE_DRAFTS, PREVIEWS, FINALS }

/** Shared by the overlay, model picker and Easy setup. Translation never changes speech timing. */
internal object SpeechDeliveryPolicy {
    private val quickPause = SpeechTuning(4_000, 400)
    private val mediumPhrase = SpeechTuning(6_000, 600)
    private val longPhrase = SpeechTuning(8_000, 600)

    fun recommended(profile: SpeechProfile): SpeechTuning = when (profile.backend) {
        // Samsung 4/6/8/15 s sweep in docs/benchmarks/2026-12-28-hex/data/production-android.md.
        // Keep context in the final pass even when the user can already read a preview.
        SpeechBackend.PARAKEET -> if (profile == SpeechProfile.PARAKEET_UNIFIED_EN) longPhrase else mediumPhrase

        // Nemotron emits interim text. This budget only forces an endpoint on continuous speech.
        SpeechBackend.NEMOTRON_3_5 -> mediumPhrase

        // Fast phrase recognizers can close sooner at a pause without chopping continuous
        // speech into 1.2 s fragments. This pause length is a heuristic, not a measured optimum.
        SpeechBackend.MOONSHINE, SpeechBackend.PHONON, SpeechBackend.TRANSCRIBEPSY,
        SpeechBackend.TSTT -> quickPause

        // Retain the usual ceiling for expensive or unmeasured engines and native streaming
        // profiles with their own endpoint handling. TinyASR and Voxtral can emit drafts earlier.
        SpeechBackend.QWEN3_ASR, SpeechBackend.OMNILINGUAL_CTC, SpeechBackend.COHERE,
        SpeechBackend.COHERE_V2, SpeechBackend.FUNASR_MLT, SpeechBackend.VOXTRAL_REALTIME,
        SpeechBackend.AUDAR, SpeechBackend.OWSM, SpeechBackend.TINYASR -> SpeechTuning.STANDARD
    }

    fun effective(profile: SpeechProfile, stored: SpeechTuning?): SpeechTuning =
        stored?.takeIf { SpeechTuning.isValid(it.maxUtteranceMs, it.silenceMs) } ?: recommended(profile)

    fun output(profile: SpeechProfile, tuning: SpeechTuning): SpeechDeliveryOutput = when {
        profile.capabilities.partialResults -> SpeechDeliveryOutput.NATIVE_DRAFTS
        profile.supportsParakeetDrafts(tuning.maxUtteranceMs) -> SpeechDeliveryOutput.PREVIEWS
        else -> SpeechDeliveryOutput.FINALS
    }
}
