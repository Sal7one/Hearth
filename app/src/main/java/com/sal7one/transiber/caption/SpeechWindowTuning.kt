package com.sal7one.transiber.caption

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.transiber.i18n.rememberUiText
import com.sal7one.transiber.preferences.SetupMode
import com.sal7one.transiber.preferences.rememberSetupMode
import java.text.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import com.sal7one.transiber.R as UiR

/** Reads and writes the same per-profile DataStore values consumed by CaptionEngineController. */
internal interface SpeechTuningSettings {
    fun observe(profileId: String): Flow<SpeechTuning?>
    suspend fun save(profileId: String, tuning: SpeechTuning?)
}

private class StoredSpeechTuningSettings(private val context: Context) : SpeechTuningSettings {
    override fun observe(profileId: String) = SpeechTuningStore.tuning(context, profileId)
    override suspend fun save(profileId: String, tuning: SpeechTuning?) {
        if (tuning == null) SpeechTuningStore.clear(context, profileId)
        else SpeechTuningStore.save(context, profileId, tuning)
    }
}

/** Model-specific defaults stay distinct from a pinned manual choice with the same numbers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpeechWindowTuningSection(
    profile: SpeechProfile,
    onApplied: () -> Unit,
    enabled: Boolean = true,
    settings: SpeechTuningSettings? = null,
    showPartial: Boolean = true,
    onEnableDrafts: (() -> Unit)? = null,
) {
    val uiText = rememberUiText()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val defaultSettings = remember(context) { StoredSpeechTuningSettings(context) }
    val store = settings ?: defaultSettings
    val advanced = rememberSetupMode() == SetupMode.ADVANCED
    var stored by remember(profile.id, store) { mutableStateOf<SpeechTuning?>(null) }
    var ready by remember(profile.id, store) { mutableStateOf(false) }
    var saving by remember(profile.id, store) { mutableStateOf(false) }
    var error by remember(profile.id, store) { mutableStateOf<String?>(null) }
    var saveJob by remember(profile.id, store) { mutableStateOf<Job?>(null) }
    DisposableEffect(profile.id, store) { onDispose { saveJob?.cancel() } }
    LaunchedEffect(profile.id, store) {
        try {
            store.observe(profile.id).collect {
                stored = it
                ready = true
            }
        } catch (failure: CancellationException) { throw failure }
        catch (failure: Exception) { error = failure.message ?: failure.toString() }
    }
    val recommended = SpeechDeliveryPolicy.recommended(profile)
    val current = SpeechDeliveryPolicy.effective(profile, stored)
    val canCustomize = advanced || (stored != null && current.presetFor(profile) == null)
    var expanded by remember(profile.id, store) { mutableStateOf(false) }
    var editingCustom by remember(profile.id, store) { mutableStateOf(false) }
    var windowMs by remember(profile.id, current) { mutableStateOf(current.maxUtteranceMs) }
    var silenceMs by remember(profile.id, current) { mutableStateOf(current.silenceMs) }
    val editable = enabled && ready && !saving
    val seconds = remember(uiText.locale) { NumberFormat.getNumberInstance(uiText.locale) }
    fun duration(ms: Int) = seconds.format(ms / 1000.0)
    val tag = "speech-timing-${profile.id}"

    fun persist(tuning: SpeechTuning?) {
        // A second tap can arrive before Compose has redrawn the disabled controls.
        if (!enabled || !ready || saving || tuning == stored) return
        val timingChanged = SpeechDeliveryPolicy.effective(profile, tuning) != current
        saving = true
        error = null
        saveJob = scope.launch {
            try {
                store.save(profile.id, tuning)
                currentCoroutineContext().ensureActive()
                stored = tuning
                if (timingChanged) onApplied()
            } catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) { error = failure.message ?: failure.toString() }
            finally { saving = false }
        }
    }

    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(uiText(UiR.string.ui_caption_delivery_for_1_s_47c31, profile.label), style = MaterialTheme.typography.titleSmall)
        if (!ready && error == null) Text(uiText(UiR.string.setup_preferences_loading), style = MaterialTheme.typography.bodySmall)
        if (saving) Text(uiText(UiR.string.ui_saving_56a22), style = MaterialTheme.typography.bodySmall)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("speech-timing-error")) }
        if (!ready) return@Column
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = stored == null,
                enabled = editable,
                onClick = { editingCustom = false; persist(null) },
                label = {
                    Text(if (stored == null) uiText(UiR.string.overlay_delivery_auto)
                        else uiText(UiR.string.overlay_delivery_use_auto, duration(recommended.maxUtteranceMs)))
                },
                modifier = Modifier.testTag("$tag-auto"),
            )
            TextButton(enabled = editable, onClick = { expanded = !expanded },
                modifier = Modifier.testTag("$tag-adjust")) {
                Text(uiText(if (expanded) UiR.string.overlay_delivery_hide else UiR.string.overlay_delivery_adjust))
            }
        }
        Text(uiText(if (stored == null) UiR.string.overlay_delivery_summary else UiR.string.overlay_delivery_manual,
            duration(current.maxUtteranceMs), duration(current.silenceMs)),
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("$tag-summary"))
        SpeechDeliveryHint(SpeechDeliveryPolicy.output(profile, current), showPartial, editable, onEnableDrafts)
        if (!expanded) return@Column
        Text(uiText(UiR.string.overlay_delivery_tradeoff), style = MaterialTheme.typography.bodySmall)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            buildList {
                add(SpeechTuning.STANDARD to UiR.string.ui_tuning_standard_2c94d)
                if (SpeechTuning.offersPatient(profile)) add(SpeechTuning.PATIENT to UiR.string.ui_tuning_patient)
                add(SpeechTuning.RESPONSIVE to UiR.string.ui_tuning_responsive_7b36e)
                add(SpeechTuning.EAGER to UiR.string.ui_tuning_eager_9f58c)
            }.forEach { (preset, label) ->
                FilterChip(
                    selected = stored == preset,
                    enabled = editable,
                    onClick = { editingCustom = false; persist(preset) },
                    label = { Text(uiText(label)) },
                    modifier = Modifier.testTag("$tag-preset-${preset.maxUtteranceMs}"),
                )
            }
        }
        if (canCustomize) {
            TextButton(enabled = editable, onClick = { editingCustom = !editingCustom },
                modifier = Modifier.testTag("speech-timing-${profile.id}-custom")) {
                Text(uiText(UiR.string.ui_tuning_custom_4b71a))
            }
        }
        if (editingCustom && canCustomize) {
            Slider(
                value = windowMs.toFloat(), enabled = editable,
                onValueChange = { windowMs = (it.toInt() / 20) * 20 },
                onValueChangeFinished = { if (SpeechTuning.isValid(windowMs, silenceMs)) persist(SpeechTuning(windowMs, silenceMs)) },
                valueRange = 1000f..15000f,
                steps = (15000 - 1000) / 20 - 1,
                modifier = Modifier.testTag("speech-timing-${profile.id}-window"),
            )
            Text(uiText(UiR.string.ui_tuning_window_slider_8e02f, duration(windowMs)),
                style = MaterialTheme.typography.labelMedium)
            Slider(
                value = silenceMs.toFloat(), enabled = editable,
                onValueChange = { silenceMs = (it.toInt() / 20) * 20 },
                onValueChangeFinished = { if (SpeechTuning.isValid(windowMs, silenceMs)) persist(SpeechTuning(windowMs, silenceMs)) },
                valueRange = 200f..2000f,
                steps = (2000 - 200) / 20 - 1,
                modifier = Modifier.testTag("speech-timing-${profile.id}-silence"),
            )
            Text(uiText(UiR.string.ui_tuning_silence_slider_31d5b, duration(silenceMs)),
                style = MaterialTheme.typography.labelMedium)
            if (!SpeechTuning.isValid(windowMs, silenceMs)) {
                Text(uiText(UiR.string.ui_tuning_invalid_bounds_9d27a), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun SpeechDeliveryHint(
    output: SpeechDeliveryOutput,
    showPartial: Boolean,
    enabled: Boolean,
    onEnableDrafts: (() -> Unit)?,
) {
    val uiText = rememberUiText()
    val hidden = !showPartial && output != SpeechDeliveryOutput.FINALS
    val message = if (hidden) UiR.string.overlay_delivery_hidden else when (output) {
        SpeechDeliveryOutput.NATIVE_DRAFTS -> UiR.string.overlay_delivery_streaming
        SpeechDeliveryOutput.PREVIEWS -> UiR.string.overlay_delivery_preview
        SpeechDeliveryOutput.FINALS -> UiR.string.overlay_delivery_finals
    }
    Text(uiText(message), style = MaterialTheme.typography.bodySmall)
    if (hidden && onEnableDrafts != null) {
        TextButton(enabled = enabled, onClick = onEnableDrafts,
            modifier = Modifier.testTag("speech-timing-enable-drafts")) {
            Text(uiText(UiR.string.overlay_delivery_enable_drafts))
        }
    }
}
