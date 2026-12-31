package com.sal7one.transiber.setup

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.sal7one.common_jni.language.LanguageCatalog
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.common_jni.translation.TranslationLanguages
import com.sal7one.hearth.core.models.ModelPerformanceCatalog
import com.sal7one.hearth.core.models.PerformancePlatform
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.hearth.core.models.TinyAsrEnglishArabic
import com.sal7one.transiber.R
import com.sal7one.transiber.byok.ByokPolicy
import com.sal7one.transiber.caption.CaptionEngineChoice
import com.sal7one.transiber.caption.CaptionMode
import com.sal7one.transiber.caption.CaptionOverlayConfig
import com.sal7one.transiber.caption.LocalSpeechModels
import com.sal7one.transiber.caption.SpeechAbiPolicy
import com.sal7one.transiber.caption.SpeechDeliveryPolicy
import com.sal7one.transiber.caption.SpeechTuning
import com.sal7one.transiber.caption.SpeechTuningStore
import com.sal7one.transiber.caption.TinyAsrLanguageButtons
import com.sal7one.transiber.caption.rememberCaptionSetupResumeRevision
import com.sal7one.transiber.caption.speechBackend
import com.sal7one.transiber.downloads.FileDownload
import com.sal7one.transiber.downloads.FileDownloads
import com.sal7one.transiber.i18n.languageName
import com.sal7one.transiber.i18n.rememberUiText
import com.sal7one.transiber.models.ModelEngineType
import com.sal7one.transiber.models.ModelRegistry
import com.sal7one.transiber.models.SpeechArtifactKind
import com.sal7one.transiber.preferences.ModelSourceBindings
import com.sal7one.transiber.translation.Ct2Package
import com.sal7one.transiber.translation.LocalTranslationModels
import com.sal7one.transiber.translation.MarianPackage
import com.sal7one.transiber.translation.TranslationOptions
import com.sal7one.transiber.ui.components.ModelFilterPicker
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import java.io.File
import java.text.NumberFormat
import java.util.Locale

/** Goal-first setup uses the same pinned model resolver as portable bundles. */
@Composable
internal fun LocalBundleUi(
    config: CaptionOverlayConfig,
    onDone: () -> Unit = {},
    onDownloads: (() -> Unit)? = null,
    translationOnly: Boolean = false,
    showHeading: Boolean = true,
    onBrowseModels: ((Boolean) -> Unit)? = null,
) {
    val text = rememberUiText()
    val context = LocalContext.current
    val links = LocalUriHandler.current
    if (!com.sal7one.transiber.runtime.LocalModelPolicy.allowed(context)) {
        com.sal7one.transiber.ui.components.LocalModelPolicyNotice()
        return
    }
    val scope = rememberCoroutineScope()
    val actions = remember { PortableSetupActions(context) }
    val registry = remember { ModelRegistry.getInstance(context) }
    val downloads = remember { if (ByokPolicy.FEATURE_BYOK) FileDownloads(context) else null }
    val supportsCt2 = remember { Ct2Package.runtimeSupported() }
    val supportsArm64Speech = remember { SpeechAbiPolicy.arm64Process() }
    var translates by rememberSaveable { mutableStateOf(translationOnly || config.mode == CaptionMode.TRANSLATE) }
    val speechLanguages = remember {
        LanguageCatalog.whisperCodes + TinyAsrCatalog.packs.flatMap { it.languages }.map(TinyAsrCatalog::translationLanguage)
    }
    var source by rememberSaveable {
        val saved = (if (config.engine == CaptionEngineChoice.TINYASR) TinyAsrCatalog.translationLanguage(config.streamLanguage)
            else config.streamLanguage).takeIf { it in speechLanguages }
        val device = Locale.getDefault().language.takeIf { it in speechLanguages }
        val automatic = !translationOnly && config.engine == CaptionEngineChoice.NEMOTRON &&
            config.streamLanguage == "auto" && (!translates ||
                (supportsCt2 && LocalBundlePresets.supportsAutoTranslation(config.target.languageTag)))
        mutableStateOf(if (automatic) "auto" else saved ?: device ?: "en")
    }
    var target by rememberSaveable {
        mutableStateOf(config.target.languageTag.takeUnless { it == source } ?: if (source == "en") "ar" else "en")
    }
    var preferredCaptions by rememberSaveable { mutableStateOf<LocalBundleKind?>(null) }
    var preferredTranslation by rememberSaveable { mutableStateOf<LocalBundleKind?>(null) }
    val choices = remember(translates, source, target, translationOnly, supportsCt2, supportsArm64Speech, config.streamLanguage) {
        LocalBundlePresets.choices(translates, source, target, translationOnly, supportsCt2, supportsArm64Speech)
            .map { it.withSavedDialect(config.streamLanguage) }
    }
    val preferred = if (translates) preferredTranslation else preferredCaptions
    val liveOptions = !translationOnly && source in LocalBundlePresets.liveLanguages && choices.any { it.kind.live }
    var showAll by rememberSaveable(translates, source, target) { mutableStateOf(false) }
    var activeProfile by remember(config.engine, config.modelId, liveOptions) {
        mutableStateOf<SpeechProfile?>(null)
    }
    var installedProfiles by remember(config.engine, config.modelId, liveOptions) {
        mutableStateOf(emptySet<SpeechProfile>())
    }
    val overrides = remember { mutableStateMapOf<SpeechProfile, SpeechTuning?>() }
    val seconds = remember(text.locale) { NumberFormat.getNumberInstance(text.locale) }
    val bundle = LocalBundlePresets.selected(choices, preferred, activeProfile, activeProfile?.let(overrides::get),
        config.localTranslationModelId, installedProfiles)
    var verified by remember { mutableStateOf<Pair<LocalBundlePreset, PortableSetupPreview>?>(null) }
    val preview = verified?.takeIf { it.first == bundle }?.second
    var records by remember { mutableStateOf<List<FileDownload>>(emptyList()) }
    var details by rememberSaveable { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(config.engine, config.modelId, liveOptions) {
        if (!liveOptions || config.engine.speechBackend == null || config.modelId.isBlank()) return@LaunchedEffect
        try {
            val (current, installed) = withContext(Dispatchers.IO) {
                val store = LocalSpeechModels(File(context.filesDir, "speech-models"))
                val profile = store.select(config.engine, config.modelId).profile
                val profiles = if (config.engine == CaptionEngineChoice.TINYASR)
                    store.inspect().models.map { it.profile }.toSet() else emptySet()
                profile to profiles
            }
            activeProfile = current
            installedProfiles = installed
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: e.toString() }
    }
    // A recommendation can have saved timing even when another model is active.
    LaunchedEffect(choices) {
        choices.filter { it.kind.timing != null }.mapNotNull { it.speech?.profile }.distinct().forEach { profile ->
            launch {
                try {
                    SpeechTuningStore.tuning(context, profile.id).collect { overrides[profile] = it }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: e.toString() }
            }
        }
    }
    var message by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val resumed = rememberCaptionSetupResumeRevision()
    val relatedIds = remember(bundle) {
        buildSet {
            bundle?.speechDownloadIds?.let { addAll(it) }
            bundle?.translatorId?.let { id ->
                add(id)
                MarianPackage.find(id)?.parts?.forEach { add(it.id) }
                Ct2Catalog.find(id)?.let { spec -> Ct2Package.parts(spec).forEach { add(it.id) } }
            }
        }
    }
    val related = records.filter { it.modelId in relatedIds || (it.modelId.isEmpty() && it.title == bundle?.speech?.fileName) }
    // Verifying is already active. A stale queue flag can survive interruption and hide Retry.
    val active = preview?.ready != true && related.any { it.active }
    val paused = preview?.ready != true && !active && related.any { it.paused }
    val failed = related.firstOrNull { failed -> failed.failed && related.none { other ->
        !other.failed && (if (failed.modelId.isNotBlank()) other.modelId == failed.modelId else other.title == failed.title)
    } }

    LaunchedEffect(bundle, resumed, revision) {
        val selected = bundle ?: return@LaunchedEffect
        var inspectedState: List<Pair<Long, String>>? = null
        do {
            try {
                records = withContext(Dispatchers.IO) { downloads?.list().orEmpty() }
                // Checks on selection, resume or a completed install, never on each byte tick.
                val installedState = records.filter { it.installed }.map { it.id to it.installedId }
                if (installedState != inspectedState) {
                    verified = selected to actions.preview(selected)
                    inspectedState = installedState
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: e.toString() }
            if (downloads != null) delay(1500)
        } while (downloads != null && isActive)
    }

    // Keep the chosen pack associated with the document picker across rotation.
    var importSpeechId by rememberSaveable { mutableStateOf<String?>(null) }
    fun import(uri: Uri, directory: Boolean) {
        val selected = bundle ?: return
        val speechId = importSpeechId
        scope.launch {
            busy = true
            error = null
            message = null
            try {
                withContext(Dispatchers.IO) {
                    val speech = speechId?.let { id -> checkNotNull(selected.speechModels.find { it.id == id }) }
                    val translation = selected.translatorId.takeIf { speechId == null }
                    if (directory) {
                        val pair = checkNotNull(translation?.let(MarianPackage::find))
                        val model = registry.importModelDirectory(uri, pair.treeSha256) ?: error("Unsupported translation folder")
                        check(model.isValid && model.engineType == ModelEngineType.TRANSLATE) { "Choose a translation model folder" }
                    } else if (speech?.kind == SpeechArtifactKind.WHISPER) {
                        val model = registry.importModel(uri, speech.sha256) ?: error("Unsupported Whisper model")
                        check(model.isValid && model.engineType == ModelEngineType.WHISPER) { "Choose the Whisper file shown in this bundle" }
                    } else {
                        val job = currentCoroutineContext()
                        context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
                            if (speech != null) {
                                val store = LocalSpeechModels(File(context.filesDir, "speech-models"))
                                input.mark(4)
                                val magic = ByteArray(4)
                                input.read(magic)
                                input.reset()
                                val model = if (magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte())
                                    store.importZip(input, speech.components) { job.ensureActive() }
                                else {
                                    val publisher = checkNotNull(speech.publisher) { "Choose a speech ZIP containing both models." }
                                    store.installPublisher(input, publisher, -System.nanoTime()) { job.ensureActive() }
                                }
                                check(model.profile == speech.profile) { "Choose the speech model shown in this bundle" }
                                ModelSourceBindings.recordImported(context, model.id, uri, listOf(model.root))
                            } else {
                                val id = checkNotNull(translation)
                                val ct2 = Ct2Catalog.find(id)
                                val file = if (ct2 != null) Ct2Package.importZip(context, input, listOf(ct2)) { job.ensureActive() }.second
                                else LocalTranslationModels(File(context.filesDir, "translation-models"))
                                    .import(input, TranslationCatalog.find(id)) { job.ensureActive() }
                                ModelSourceBindings.recordImported(context, id, uri, listOf(file))
                            }
                        } ?: error("Cannot open the model file")
                    }
                }
                revision++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: e.toString() }
            finally { busy = false }
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> import(uri, false) } }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { uri -> import(uri, true) } }
    val canAutoTranslate = supportsCt2 && LocalBundlePresets.supportsAutoTranslation(target)
    val allowAuto = !translationOnly && (!translates || canAutoTranslate)
    val sourceOptions = remember(translationOnly, allowAuto, text.locale) {
        val codes = if (translationOnly) {
            TranslationCatalog.find(LocalBundlePresets.BROAD_TRANSLATOR).sourceLanguages +
                Ct2Catalog.models.flatMap { it.sources } + MarianPackage.pairs.map { it.source }
        } else speechLanguages
        val explicit = codes.map { it to TranslationLanguages.label(it) }.sortedBy { it.second }
        if (allowAuto) listOf("auto" to text(R.string.setup_live_auto)) + explicit else explicit
    }
    val targetOptions = remember(source == "auto") {
        val codes = TranslationCatalog.find(LocalBundlePresets.BROAD_TRANSLATOR).targetLanguages +
            Ct2Catalog.models.flatMap { it.targets } + MarianPackage.pairs.map { it.target }
        codes.filter { source != "auto" || LocalBundlePresets.supportsAutoTranslation(it) }
            .map { it to TranslationLanguages.label(it) }.sortedBy { it.second }
    }
    fun clearFeedback() {
        error = null
        message = null
        importing = false
    }
    fun chooseSource(code: String) {
        if (!translates && bundle?.kind == LocalBundleKind.TINYASR_EN_AR && TinyAsrEnglishArabic.forLanguage(code) != null) {
            preferredCaptions = LocalBundleKind.TINYASR_EN_AR
        }
        if (target == code) target = source.takeIf { it != code && targetOptions.any { option -> option.first == it } }
            ?: if (code == "en") "ar" else "en"
        source = code
        if (code == "auto") {
            preferredCaptions = LocalBundleKind.STREAMING_CAPTIONS
            preferredTranslation = LocalBundleKind.STREAMING_TRANSLATION
        }
        clearFeedback()
    }
    val missingBytes = preview?.let {
        (bundle?.missingSpeechBytes(it) ?: 0) +
            it.missingTranslationIds.sumOf(LocalBundlePresets::translationBytes)
    }
    val paired = bundle?.kind == LocalBundleKind.TINYASR_EN_AR
    val current = bundle?.let {
        preview?.ready == true && it.matchesCurrent(config, preview, it.speech?.profile?.let(overrides::get))
    } ?: false

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showHeading) {
            Text(text(R.string.setup_models_title), style = MaterialTheme.typography.headlineSmall)
            Text(text(R.string.setup_models_detail), style = MaterialTheme.typography.bodyMedium)
        }
        if (!translationOnly) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(selected = !translates, onClick = { translates = false; clearFeedback() },
                enabled = !busy, label = { Text(text(R.string.setup_preset_goal_captions)) })
            FilterChip(selected = translates, onClick = {
                if (source == "auto" && !canAutoTranslate) chooseSource(if (target == "en") "ar" else "en")
                translates = true
                clearFeedback()
            },
                enabled = !busy, label = { Text(text(R.string.setup_preset_goal_translation)) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModelFilterPicker(text(if (translationOnly) R.string.setup_preset_source_text else R.string.setup_bundle_source), source, sourceOptions,
                ::chooseSource, Modifier.weight(1f), enabled = !busy)
            if (translates) ModelFilterPicker(text(R.string.setup_bundle_target), target, targetOptions,
                { target = it; clearFeedback() }, Modifier.weight(1f), enabled = !busy)
        }
        if (allowAuto && source != "auto") {
            TextButton(onClick = { chooseSource("auto") }, enabled = !busy) {
                Text(text(R.string.setup_live_detect))
            }
        }
        if (source == "auto") Text(text(R.string.setup_live_auto_help), style = MaterialTheme.typography.bodySmall)
        val visible = if (!liveOptions || showAll) choices else choices.filter {
            it == bundle || it.kind == LocalBundleKind.TINYASR_EN_AR || it.kind == LocalBundleKind.PARAKEET_ACCURACY ||
                it.kind == LocalBundleKind.PARAKEET_ACCURACY_TRANSLATION ||
                it.kind == LocalBundleKind.PARAKEET_MULTILINGUAL_TRANSLATION ||
                it.kind == LocalBundleKind.STREAMING_TRANSLATION || it.kind == LocalBundleKind.STREAMING_CAPTIONS ||
                it.kind == LocalBundleKind.SENTENCE_TRANSLATION || it.kind == LocalBundleKind.BALANCED_TRANSLATION
        }
        visible.forEach { choice ->
            val selected = choice == bundle
            val pair = choice.kind == LocalBundleKind.TINYASR_EN_AR
            val speechMeasurement = choice.speech?.id?.takeIf { choice.kind.timing == null }
                ?.let { ModelPerformanceCatalog.forModel(it, PerformancePlatform.ANDROID) }
                ?.firstOrNull { it.language == source }
            val translationMeasurement = choice.translatorId?.let { ModelPerformanceCatalog.forModel(it, PerformancePlatform.ANDROID) }
                ?.firstOrNull { it.language == "$source→$target" }
            val measurements = listOfNotNull(speechMeasurement, translationMeasurement)
            Card(onClick = {
                if (translates) preferredTranslation = choice.kind else preferredCaptions = choice.kind
                clearFeedback()
            }, enabled = !busy,
                modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor =
                    if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)) {
                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RadioButton(selected, onClick = null)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val detail = choice.kind.detail(translationOnly)
                        if (choice.kind.timing == LocalBundleTiming.AUTO) {
                            val profile = checkNotNull(choice.speech?.profile)
                            val saved = overrides[profile].takeIf { selected && preferred != choice.kind }
                            val timing = SpeechDeliveryPolicy.effective(profile, saved)
                            Text(text(if (saved != null) R.string.setup_preset_saved_timing else choice.kind.title),
                                style = MaterialTheme.typography.titleMedium)
                            Text(text(if (saved != null) R.string.setup_preset_saved_timing_detail else detail,
                                seconds.format(timing.maxUtteranceMs / 1000.0), seconds.format(timing.silenceMs / 1000.0)),
                                style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(text(choice.kind.title), style = MaterialTheme.typography.titleMedium)
                            Text(text(detail), style = MaterialTheme.typography.bodySmall)
                        }
                        if (pair && selected) {
                            Text(text(R.string.setup_tinyasr_start), style = MaterialTheme.typography.labelLarge)
                            TinyAsrLanguageButtons(source, enabled = !busy, onSelect = ::chooseSource)
                            if (preview != null && preview.issues.isEmpty()) {
                                choice.speechModels.forEach { model ->
                                    val installed = if (model.id == choice.speech?.id) preview.speechModelId
                                        else preview.companionSpeechModelId
                                    val status = if (installed == null) R.string.ui_download_health_not_installed
                                        else R.string.ui_installed_e0586
                                    val code = if (model.id == TinyAsrEnglishArabic.arabic.id) "ar" else "en"
                                    Text("${text.languageName(code)} · ${text(status)}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        } else if (!pair) {
                            val models = listOfNotNull(choice.speech?.label, choice.translatorId?.let(TranslationOptions::label))
                            Text(models.joinToString(" + "), style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(text(R.string.setup_bundle_total, mib(choice.downloadBytes)), style = MaterialTheme.typography.labelMedium)
                        if (selected && current) Text(text(R.string.setup_preset_current), style = MaterialTheme.typography.labelMedium)
                        if (selected && choice.kind.timing != null && ByokPolicy.FEATURE_BYOK) {
                            TextButton(onClick = {
                                runCatching { links.openUri("https://github.com/Sal7one/Hearth/blob/main/docs/benchmarks/2026-12-28-hex/data/production-android.md") }
                                    .onFailure { error = it.message ?: it.toString() }
                            }) { Text(text(R.string.setup_preset_measurement_source)) }
                        }
                        measurements.forEach { measurement ->
                            Text(measurement.label, style = MaterialTheme.typography.labelLarge)
                            Text(measurement.context, style = MaterialTheme.typography.bodySmall)
                            if (selected && ByokPolicy.FEATURE_BYOK) TextButton(onClick = {
                                runCatching { links.openUri(measurement.sourceUrl) }
                                    .onFailure { error = it.message ?: it.toString() }
                            }) { Text(text(R.string.setup_preset_measurement_source)) }
                        }
                    }
                }
            }
        }
        if (liveOptions && (showAll || visible.size < choices.size)) {
            TextButton(onClick = { showAll = !showAll }, enabled = !busy) {
                Text(text(if (showAll) R.string.setup_preset_show_recommended else R.string.setup_preset_show_more))
            }
        }
        when {
            bundle == null -> Text(text(R.string.setup_preset_pair_unavailable), color = MaterialTheme.colorScheme.error)
            busy -> Text(text(R.string.setup_preset_working))
            preview == null -> Text(text(R.string.setup_bundle_preparing))
            preview.ready -> Text(text(R.string.setup_bundle_ready), color = MaterialTheme.colorScheme.primary)
            active -> Text(text(R.string.setup_bundle_pending))
            paused -> Text(text(R.string.setup_preset_queue_paused))
            paired && !ByokPolicy.FEATURE_BYOK -> Text(text(R.string.setup_tinyasr_import))
            missingBytes != null && missingBytes > 0 ->
                Text(text(R.string.setup_preset_remaining, mib(missingBytes)), style = MaterialTheme.typography.bodyMedium)
        }
        preview?.issues?.firstOrNull()?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (preview?.ready != true && !active) failed?.let {
            Text(it.error.ifBlank { it.phase }, color = MaterialTheme.colorScheme.error)
        }
        if (busy || active || (bundle != null && preview == null)) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (bundle != null && (ByokPolicy.FEATURE_BYOK || preview?.ready == true)) Button(
            enabled = !busy && !active && !paused && preview?.issues?.isEmpty() == true,
            onClick = { scope.launch {
                busy = true
                error = null
                message = null
                try {
                    if (preview?.ready == true) {
                        bundle.apply(preferred, { actions.apply(bundle) }) { id, timing ->
                            if (timing == null) SpeechTuningStore.clear(context, id)
                            else SpeechTuningStore.save(context, id, timing)
                        }
                        message = text(R.string.setup_preset_applied)
                        onDone()
                    } else {
                        actions.downloadMissing(bundle)
                        revision++
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: e.toString() }
                finally { busy = false }
            } }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(text(when {
                preview?.ready == true -> R.string.setup_bundle_use
                paired && preview?.missingSpeechCatalogIds?.size == 2 -> R.string.setup_tinyasr_download_pair
                else -> R.string.setup_preset_download_missing
            }))
        }
        if (onDownloads != null && ByokPolicy.FEATURE_BYOK && related.isNotEmpty()) TextButton(onClick = onDownloads) {
            Text(text(R.string.setup_bundle_downloads))
        }
        if (bundle != null) {
            val canImport = !paired || preview?.ready != true
            if (canImport) OutlinedButton(onClick = { importing = !importing }, enabled = !busy,
                modifier = Modifier.fillMaxWidth()) { Text(text(R.string.setup_bundle_import)) }
            if (canImport && importing) {
                if (paired && ByokPolicy.FEATURE_BYOK)
                    Text(text(R.string.setup_tinyasr_import), style = MaterialTheme.typography.bodySmall)
                bundle.speechModels.forEach { model ->
                    if (paired && preview != null && preview.issues.isEmpty() && model.id !in preview.missingSpeechCatalogIds)
                        return@forEach
                    val files = model.components?.parts?.joinToString("\n") { part -> part.fileName }
                    Text(if (files == null) model.fileName else "ZIP\n$files", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { importSpeechId = model.id; filePicker.launch(arrayOf("*/*")) }, enabled = !busy) {
                        Text(if (paired) text(R.string.setup_tinyasr_import_pack, model.label)
                            else text(R.string.setup_bundle_import_speech))
                    }
                }
                bundle.translatorId?.let { id ->
                    Text(TranslationOptions.label(id), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        importSpeechId = null
                        if (MarianPackage.find(id) != null) folderPicker.launch(null) else filePicker.launch(arrayOf("*/*"))
                    }, enabled = !busy) { Text(text(R.string.setup_bundle_import_translation)) }
                }
            }
            TextButton(onClick = { details = !details }) { Text(text(R.string.setup_bundle_details)) }
            if (details) {
                bundle.speech?.license?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                preview?.issues?.drop(1)?.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                related.forEach { Text("${it.title} · ${it.phase} · ${it.bytes / 1_048_576} MiB", style = MaterialTheme.typography.bodySmall) }
            }
        }
        onBrowseModels?.let { browse ->
            TextButton(onClick = { browse(translates) }) { Text(text(R.string.setup_preset_browse_models)) }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

private fun mib(bytes: Long) = (bytes + 1_048_575) / 1_048_576

private fun LocalBundlePreset.matchesCurrent(config: CaptionOverlayConfig, preview: PortableSetupPreview, timing: SpeechTuning?): Boolean {
    if (kind.live && (!config.showPartial || kind.translates &&
            (!config.useSentenceContext || config.display != com.sal7one.transiber.caption.CaptionDisplay.BOTH))) return false
    if (kind.timing != null && kind.timing.savedOverride != timing) return false
    if (speech == null || config.engine != preview.speechEngine || config.modelId != preview.speechModelId ||
        config.streamLanguage != setup.speech?.sourceLanguage || (config.mode == CaptionMode.TRANSLATE) != kind.translates) return false
    val translation = setup.translation ?: return !config.localTranslationEnabled
    return config.localTranslationEnabled && config.textTranslationProviderId == "local" &&
        config.localTranslationModelId == translation.modelId && config.target.languageTag == translation.targetLanguage
}

private val LocalBundleKind.title get() = when (this) {
    LocalBundleKind.PARAKEET_FAST, LocalBundleKind.PARAKEET_FAST_TRANSLATION -> R.string.setup_preset_parakeet_fast
    LocalBundleKind.PARAKEET_ACCURACY -> R.string.setup_preset_parakeet_accuracy
    LocalBundleKind.PARAKEET_ACCURACY_TRANSLATION -> R.string.setup_live_parakeet
    LocalBundleKind.PARAKEET_MULTILINGUAL_TRANSLATION -> R.string.setup_live_parakeet_multi
    LocalBundleKind.STREAMING_TRANSLATION -> R.string.setup_live_multilingual
    LocalBundleKind.SENTENCE_TRANSLATION -> R.string.setup_live_sentence
    LocalBundleKind.PARAKEET_UNIFIED, LocalBundleKind.PARAKEET_UNIFIED_TRANSLATION -> R.string.setup_preset_parakeet_unified
    LocalBundleKind.COHERE_NANO_Q8, LocalBundleKind.COHERE_NANO_Q8_TRANSLATION -> R.string.setup_preset_nano_q8
    LocalBundleKind.SHORT_CAPTIONS -> R.string.setup_preset_short_captions
    LocalBundleKind.PHONON_CAPTIONS -> R.string.setup_preset_phonon
    LocalBundleKind.TINYASR_CAPTIONS -> R.string.setup_preset_tinyasr
    LocalBundleKind.TINYASR_EN_AR -> R.string.setup_tinyasr_pair
    LocalBundleKind.STREAMING_CAPTIONS -> R.string.setup_preset_streaming
    LocalBundleKind.COMPACT_CAPTIONS -> R.string.setup_bundle_compact
    LocalBundleKind.BALANCED_TRANSLATION -> R.string.setup_preset_balanced
    LocalBundleKind.SPEAKER_TRANSLATION -> R.string.setup_preset_speakers
    LocalBundleKind.MULTILINGUAL_TRANSLATION -> R.string.setup_preset_multilingual
    LocalBundleKind.FAST_TRANSLATION -> R.string.setup_bundle_fast
    LocalBundleKind.QUICKMT_TRANSLATION -> R.string.setup_preset_quickmt
    LocalBundleKind.BROAD_TRANSLATION -> R.string.setup_bundle_broad
}

private fun LocalBundleKind.detail(translationOnly: Boolean) = when (this) {
    LocalBundleKind.PARAKEET_FAST, LocalBundleKind.PARAKEET_FAST_TRANSLATION -> R.string.setup_preset_parakeet_fast_detail
    LocalBundleKind.PARAKEET_ACCURACY -> R.string.setup_preset_parakeet_accuracy_detail
    LocalBundleKind.PARAKEET_ACCURACY_TRANSLATION,
    LocalBundleKind.PARAKEET_MULTILINGUAL_TRANSLATION -> R.string.setup_live_parakeet_detail
    LocalBundleKind.STREAMING_TRANSLATION -> R.string.setup_live_multilingual_detail
    LocalBundleKind.SENTENCE_TRANSLATION -> R.string.setup_live_sentence_detail
    LocalBundleKind.PARAKEET_UNIFIED, LocalBundleKind.PARAKEET_UNIFIED_TRANSLATION -> R.string.setup_preset_parakeet_unified_detail
    LocalBundleKind.COHERE_NANO_Q8, LocalBundleKind.COHERE_NANO_Q8_TRANSLATION -> R.string.setup_preset_nano_q8_detail
    LocalBundleKind.SHORT_CAPTIONS, LocalBundleKind.PHONON_CAPTIONS -> R.string.setup_preset_short_detail
    LocalBundleKind.STREAMING_CAPTIONS -> R.string.setup_preset_streaming_detail
    LocalBundleKind.TINYASR_CAPTIONS -> R.string.speech_tinyasr_note
    LocalBundleKind.TINYASR_EN_AR -> R.string.setup_tinyasr_pair_detail
    LocalBundleKind.COMPACT_CAPTIONS -> R.string.setup_bundle_compact_detail
    LocalBundleKind.BALANCED_TRANSLATION -> R.string.setup_preset_balanced_detail
    LocalBundleKind.SPEAKER_TRANSLATION -> R.string.setup_preset_speakers_detail
    LocalBundleKind.MULTILINGUAL_TRANSLATION -> R.string.setup_preset_multilingual_detail
    LocalBundleKind.FAST_TRANSLATION -> R.string.setup_preset_marian_detail
    LocalBundleKind.QUICKMT_TRANSLATION -> R.string.setup_preset_quickmt_detail
    LocalBundleKind.BROAD_TRANSLATION ->
        if (translationOnly) R.string.setup_bundle_broad_translation_only else R.string.setup_bundle_broad_detail
}
