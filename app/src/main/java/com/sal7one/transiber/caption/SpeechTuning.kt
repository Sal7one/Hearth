package com.sal7one.transiber.caption

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sal7one.common_jni.speech.SpeechProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Utterance-window tuning for offline speech engines, persisted per speech
 * profile. Ranges and the 20 ms frame rule mirror SpeechOptions validation;
 * presets are the supported "basics", custom values within range are allowed.
 */
internal data class SpeechTuning(val maxUtteranceMs: Int, val silenceMs: Int) {
    fun matches(other: SpeechTuning) = maxUtteranceMs == other.maxUtteranceMs && silenceMs == other.silenceMs
    val isStandard get() = matches(STANDARD)
    val preset: SpeechTuning? get() = PRESETS.firstOrNull { matches(it) }
    fun presetFor(profile: SpeechProfile): SpeechTuning? =
        preset ?: PATIENT.takeIf { offersPatient(profile) && matches(it) }

    companion object {
        val STANDARD = SpeechTuning(4000, 600)
        val PATIENT = SpeechTuning(12_000, 600)
        val RESPONSIVE = SpeechTuning(2000, 400)
        val EAGER = SpeechTuning(1200, 320)
        val PRESETS = listOf(STANDARD, RESPONSIVE, EAGER)

        fun offersPatient(profile: SpeechProfile): Boolean = when (profile) {
            SpeechProfile.PARAKEET_110M, SpeechProfile.PARAKEET_UNIFIED_EN,
            SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8 -> true
            else -> false
        }

        /** Same bounds as SpeechOptions.validate; rejects anything the runtime would refuse. */
        fun isValid(maxUtteranceMs: Int, silenceMs: Int): Boolean =
            maxUtteranceMs in 1000..15000 && maxUtteranceMs % 20 == 0 &&
                silenceMs in 200..2000 && silenceMs % 20 == 0

        fun fromPreferences(prefs: Preferences, profileId: String): SpeechTuning? {
            val window = prefs[intPreferencesKey("$profileId.window")] ?: return null
            val silence = prefs[intPreferencesKey("$profileId.silence")] ?: return null
            return if (isValid(window, silence)) SpeechTuning(window, silence) else null
        }

        fun writeInto(prefs: MutablePreferences, profileId: String, tuning: SpeechTuning?) {
            val window = intPreferencesKey("$profileId.window")
            val silence = intPreferencesKey("$profileId.silence")
            // Older builds removed both keys for Standard. Those installs now follow
            // the recommendation. Persist every new manual choice, including 4 s.
            if (tuning == null) {
                prefs.remove(window); prefs.remove(silence)
            } else {
                require(isValid(tuning.maxUtteranceMs, tuning.silenceMs)) { "Invalid caption timing" }
                prefs[window] = tuning.maxUtteranceMs; prefs[silence] = tuning.silenceMs
            }
        }
    }
}

/**
 * Shared pending-audio backlog for one local speech session: 16 s at the 16 kHz
 * capture rate. Both the capture queue in LiveSpeechProcessor and the native
 * asynchronous utterance decode lane use this bound, so lag is capped at roughly
 * 16 s of audio plus an in-flight decode instead of failing the session. The
 * previous fixed 48000-sample (3 s) ceiling sat below one default 4 s window and
 * made "cannot keep up" fire on a default install.
 */
internal const val SPEECH_BACKLOG_MS = 16_000

/**
 * Capture-queue budget for one local speech session, derived from the utterance
 * window. 16 samples per millisecond is the 16 kHz capture rate. A shorter
 * window does not shrink the queue below the backlog; a longer one must still
 * fit a whole utterance.
 */
internal fun speechQueueBudgetSamples(maxUtteranceMs: Int): Int =
    maxOf(SPEECH_BACKLOG_MS, maxUtteranceMs) * 16

/** Only explicit overrides are stored. Automatic timing follows the model recommendation. */
internal object SpeechTuningStore {
    private val Context.dataStore by preferencesDataStore(name = "speech_window_tuning")

    fun tuning(context: Context, profileId: String): Flow<SpeechTuning?> =
        context.applicationContext.dataStore.data.map { SpeechTuning.fromPreferences(it, profileId) }

    suspend fun current(context: Context, profileId: String): SpeechTuning =
        SpeechDeliveryPolicy.effective(SpeechProfile.fromId(profileId), tuning(context, profileId).first())

    suspend fun save(context: Context, profileId: String, tuning: SpeechTuning) {
        context.applicationContext.dataStore.edit { SpeechTuning.writeInto(it, profileId, tuning) }
    }

    /** Return this profile to automatic timing, keeping other models' overrides. */
    suspend fun clear(context: Context, profileId: String) {
        context.applicationContext.dataStore.edit { SpeechTuning.writeInto(it, profileId, null) }
    }
}
