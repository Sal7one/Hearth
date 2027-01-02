package com.sal7one.transiber.caption

import com.sal7one.transiber.R as UiR
import com.sal7one.transiber.i18n.rememberUiText
import com.sal7one.transiber.i18n.languageName

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sal7one.common_jni.speech.SpeechRuntime
import kotlinx.coroutines.*
import java.io.File

/** Local-only package setup; imported files are copied and verified before becoming selectable. */
@Composable
internal fun LocalSpeechSetup(
    config: CaptionOverlayConfig,
    update: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
    includeTranslation: Boolean = true,
    onTuningApplied: () -> Unit = {},
    showDownloadSources: Boolean = true,
    onModelsChanged: (List<LocalSpeechModel>) -> Unit,
) {
    val uiText = rememberUiText()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { LocalSpeechModels(File(context.filesDir, "speech-models")) }
    var models by remember { mutableStateOf<List<LocalSpeechModel>>(emptyList()) }
    var details by remember { mutableStateOf(false) }
    val importOwner = "speech-${config.effectiveEngine.name}"
    val importBatches by com.sal7one.transiber.models.ModelImportQueue.state.collectAsState()
    val busy = importBatches[importOwner]?.active == true
    var error by remember { mutableStateOf<String?>(null) }
    var runtimeAvailable by remember(config.effectiveEngine) { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val backend = config.effectiveEngine.speechBackend ?: return
    if (backend == com.sal7one.common_jni.speech.SpeechBackend.TSTT && !SpeechAbiPolicy.arm64Process()) {
        Text(uiText(UiR.string.speech_expansion_arm64), color = MaterialTheme.colorScheme.error)
        return
    }
    LaunchedEffect(backend) {
        try {
            val result = withContext(Dispatchers.IO) { store.list() to SpeechRuntime().availability(backend) }
            models = result.first
            onModelsChanged(models)
            runtimeAvailable = result.second.available
            error = result.second.error.takeIf { !result.second.available }
            while (isActive) {
                delay(1500)
                models = withContext(Dispatchers.IO) { store.list() }
                onModelsChanged(models)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: e.toString() }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) try {
            val app = context.applicationContext
            com.sal7one.transiber.models.ModelImportQueue.submit(app, importOwner, uris) { source ->
                com.sal7one.transiber.runtime.LocalModelPolicy.requireAllowed(app, "speech model import")
                val imported = source.open().buffered().use { stream ->
                    stream.mark(4)
                    val magic = ByteArray(4); stream.read(magic); stream.reset()
                    if (magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte()) store.importZip(stream, source::checkActive)
                    else {
                        val artifact = publisherSpeechForImport(backend, source.displayName)
                            ?: error(if (backend == com.sal7one.common_jni.speech.SpeechBackend.TSTT ||
                                source.displayName.endsWith(".tstt", ignoreCase = true)) uiText(UiR.string.speech_tstt_import)
                            else "Choose the original publisher archive or a Hearth speech ZIP with its manifest at the archive root.")
                        store.installPublisher(stream, artifact, -System.nanoTime(), source::checkActive)
                    }
                }
                com.sal7one.transiber.preferences.ModelSourceBindings.recordImported(app, imported.id, source.uri, listOf(imported.root))
                imported.installedLabel
            }
        } catch (e: Exception) { error = e.message ?: e.toString() }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(uiText(UiR.string.ui_installed_models_c45cb), style = MaterialTheme.typography.titleSmall)
        if (models.none { it.profile.backend == backend }) Text(uiText(UiR.string.ui_none_installed_yet_download_and_install_below_or_import_an_existi_69b24), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { details = !details }) { Text(if (details) uiText(UiR.string.ui_hide_model_details_41f25) else uiText(UiR.string.ui_model_details_language_options_055d1)) }
        if (details) {
        if (runtimeAvailable) Text(uiText(UiR.string.ui_native_runtime_available_f25c7), style = MaterialTheme.typography.labelMedium)
        Text(uiText(UiR.string.ui_downloads_install_automatically_keep_enough_free_space_for_both_t_5f4db), style = MaterialTheme.typography.bodySmall)
        }
        if (backend == com.sal7one.common_jni.speech.SpeechBackend.TINYASR) {
            Text(uiText(UiR.string.speech_tinyasr_import), style = MaterialTheme.typography.bodySmall)
        }
        if (backend == com.sal7one.common_jni.speech.SpeechBackend.TSTT) {
            Text(uiText(UiR.string.speech_tstt_import), style = MaterialTheme.typography.bodySmall)
        }
        if (backend == com.sal7one.common_jni.speech.SpeechBackend.PARAKEET ||
            backend == com.sal7one.common_jni.speech.SpeechBackend.COHERE_V2) {
            Text(uiText(UiR.string.speech_publisher_gguf_import), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(enabled = !busy, onClick = { importer.launch(arrayOf("*/*")) }) {
            Text(uiText(UiR.string.model_import_batch_pick))
        }
        com.sal7one.transiber.models.ModelImportStatus(importOwner)
        models.filter { it.profile.backend == backend }.forEach { model ->
            FilterChip(selected = config.modelId == model.id,
                enabled = !busy,
                onClick = { update { activateSpeechModel(it, model.profile, model.id) } },
                label = { Text(model.installedLabel + " · " + model.id.takeLast(6)) })
        }
        if (showDownloadSources) com.sal7one.transiber.models.ModelSourcePanel(com.sal7one.transiber.models.ModelSources.speech(config.effectiveEngine))
        var expandedLanguages by remember { mutableStateOf(false) }
        val profile = models.firstOrNull { it.id == config.modelId && it.profile.backend == backend }?.profile
            ?: models.firstOrNull { config.modelId.isBlank() && it.profile.backend == backend }?.profile
        // Coverage and tuning must describe the selected install, never a made-up default checkpoint.
        if (profile != null) {
        val ccLanguages = profile.capabilities.sourceLanguages
        TextButton(onClick = { expandedLanguages = !expandedLanguages }) { Text(uiText(UiR.string.ui_cc_language_support_1_s_languages_26530, ccLanguages.size)) }
        if (expandedLanguages) {
            Text(ccLanguages.map { uiText.languageName(it) }.sorted().joinToString(", "))
            Text(if (backend == com.sal7one.common_jni.speech.SpeechBackend.MOONSHINE) uiText(UiR.string.model_moonshine_utterance_note) else if (backend == com.sal7one.common_jni.speech.SpeechBackend.QWEN3_ASR)
                uiText(UiR.string.ui_publisher_coverage_30_languages_plus_chinese_dialects_auto_or_an_529f3)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.OMNILINGUAL_CTC) uiText(UiR.string.model_omnilingual_language_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.TINYASR) uiText(UiR.string.speech_tinyasr_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.PARAKEET) uiText(UiR.string.speech_parakeet_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.TSTT) uiText(UiR.string.speech_tstt_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.PHONON) uiText(
                if (profile == com.sal7one.common_jni.speech.SpeechProfile.PHONON_2_5) UiR.string.model_phonon_25_language_note
                else UiR.string.model_phonon_language_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.TRANSCRIBEPSY) uiText(UiR.string.model_transcribepsy_language_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.AUDAR) uiText(UiR.string.speech_audar_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.OWSM) uiText(UiR.string.speech_owsm_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.COHERE) uiText(UiR.string.speech_cohere_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.COHERE_V2) uiText(UiR.string.speech_cohere_v2_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.FUNASR_MLT) uiText(UiR.string.speech_funasr_note)
            else if (backend == com.sal7one.common_jni.speech.SpeechBackend.VOXTRAL_REALTIME) uiText(UiR.string.speech_voxtral_note)
            else uiText(UiR.string.ui_publisher_coverage_28_languages_32_locales_usable_without_fine_tu_a58d7))
        }
        if (profile.capabilities.streaming == com.sal7one.common_jni.speech.SpeechStreamingKind.UTTERANCE_WINDOWED) {
            val tuningProfile = models.firstOrNull { it.id == config.modelId && it.profile.backend == backend }?.profile ?: profile
            SpeechWindowTuningSection(tuningProfile, onTuningApplied, showPartial = config.showPartial,
                onEnableDrafts = { update { it.copy(showPartial = true) } })
        }
        }
        if (details) {
        CaptionLanguageFields(config, update, enabled = !busy, showTarget = false)
        Text(uiText(UiR.string.ui_model_licenses_and_publisher_files_are_linked_above_keep_their_no_f91ec), style = MaterialTheme.typography.bodySmall)
        Text(uiText(UiR.string.ui_during_capture_compute_audio_below_1_means_inference_is_faster_th_8bc2e) +
            uiText(UiR.string.ui_the_audio_queue_is_capped_at_3_seconds_overload_reports_an_error_f66c1),
            style = MaterialTheme.typography.bodySmall)
        }
        if (includeTranslation) com.sal7one.transiber.settings.SettingsTranslateLocalUi(config, update)
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}
