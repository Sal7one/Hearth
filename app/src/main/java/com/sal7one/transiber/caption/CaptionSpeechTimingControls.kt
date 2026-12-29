package com.sal7one.transiber.caption

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.SpeechStreamingKind
import com.sal7one.transiber.R
import com.sal7one.transiber.byok.ByokPolicy
import com.sal7one.transiber.byok.CloudConfigStore
import com.sal7one.transiber.i18n.label
import com.sal7one.transiber.i18n.rememberUiText
import com.sal7one.transiber.preferences.ModelSourceBindings
import com.sal7one.transiber.runtime.LocalModelPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private data class CaptionTimingSelection(val profile: SpeechProfile? = null, val error: String? = null)

/** Only the model whose tuning was saved may be restarted; selection can change during an IO write. */
internal fun CaptionOverlayConfig.afterSpeechTimingSaved(engine: CaptionEngineChoice, selectedModelId: String): CaptionOverlayConfig =
    if (effectiveEngine == engine && modelId == selectedModelId) copy(speechSelectionRevision = speechSelectionRevision + 1)
    else this

/** Everyday timing controls for the exact active package, shared by Home and the floating overlay. */
@Composable
internal fun CaptionSpeechTimingControls(
    config: CaptionOverlayConfig,
    update: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
    enabled: Boolean = true,
) {
    val context = LocalContext.current
    val engine = config.effectiveEngine
    val uiText = rememberUiText()
    val enableDrafts = { update { it.copy(showPartial = true) } }
    if (engine == CaptionEngineChoice.CLOUD && !ByokPolicy.FEATURE_BYOK) return
    if (engine != CaptionEngineChoice.CLOUD && !LocalModelPolicy.allowed(context)) return
    if (engine.speechBackend == null) {
        Column {
            Text(uiText(R.string.ui_caption_delivery_for_1_s_47c31, uiText.label(engine)),
                style = MaterialTheme.typography.titleSmall)
            if (engine == CaptionEngineChoice.CLOUD && CloudConfigStore.sttMode(context) == CloudConfigStore.SttMode.BATCH) {
                Text(uiText(R.string.overlay_delivery_batch), style = MaterialTheme.typography.bodySmall)
            } else {
                SpeechDeliveryHint(SpeechDeliveryOutput.NATIVE_DRAFTS, config.showPartial, enabled, enableDrafts)
            }
        }
        return
    }
    val bindings by ModelSourceBindings.checks.collectAsStateWithLifecycle()
    val resumed = rememberCaptionSetupResumeRevision()
    val modelId = config.modelId
    val request = listOf(engine, modelId, bindings, resumed)
    // Never show the previous profile's controls while a different package is being resolved.
    var selection by remember(request) { mutableStateOf(CaptionTimingSelection()) }
    LaunchedEffect(request) {
        selection = withContext(Dispatchers.IO) {
            try {
                val profile = LocalSpeechModels(File(context.filesDir, "speech-models")).select(engine, modelId).profile
                CaptionTimingSelection(profile)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { CaptionTimingSelection(error = error.message ?: error.toString()) }
        }
    }
    selection.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    selection.profile?.let { profile ->
        key(profile.id, engine, modelId) {
            if (profile.capabilities.streaming == SpeechStreamingKind.UTTERANCE_WINDOWED) {
                SpeechWindowTuningSection(profile, onApplied = {
                    update { it.afterSpeechTimingSaved(engine, modelId) }
                }, enabled = enabled, showPartial = config.showPartial, onEnableDrafts = enableDrafts)
            } else {
                Column {
                    Text(uiText(R.string.ui_caption_delivery_for_1_s_47c31, profile.label),
                        style = MaterialTheme.typography.titleSmall)
                    SpeechDeliveryHint(SpeechDeliveryPolicy.output(profile, SpeechDeliveryPolicy.recommended(profile)),
                        config.showPartial, enabled, enableDrafts)
                }
            }
        }
    }
}
