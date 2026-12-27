package com.sal7one.transiber.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sal7one.common_jni.translation.*
import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.transiber.R as UiR
import com.sal7one.transiber.byok.ByokPolicy
import com.sal7one.transiber.byok.CloudConfigStore
import com.sal7one.transiber.caption.*
import com.sal7one.transiber.preferences.*
import com.sal7one.transiber.setup.*
import com.sal7one.transiber.downloads.*
import com.sal7one.transiber.i18n.rememberUiText
import com.sal7one.transiber.models.ModelHardwareFilter
import com.sal7one.transiber.models.translationGpuPaths
import com.sal7one.transiber.models.LegacyModelSetup
import com.sal7one.transiber.models.ModelEngineType
import com.sal7one.transiber.models.ModelRegistry
import com.sal7one.transiber.models.ModelSpeedLine
import com.sal7one.transiber.models.modelSpeedReferences
import com.sal7one.transiber.translation.*
import com.sal7one.transiber.ui.components.*
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun SettingsTranslateLocalUi(
    config: CaptionOverlayConfig,
    update: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
    includeLegacy: Boolean = false,
    showCaptionControls: Boolean = true,
    repairRevision: Int = 0, repairModelId: String? = null,
    showFullLibrary: Boolean = false,
    onLocalModelSelected: ((String)->Unit)? = null,
    selectionSource:String? = null,selectionTarget:String? = null,
) {
    val uiText = rememberUiText()
    if (!com.sal7one.transiber.runtime.LocalModelPolicy.allowed(LocalContext.current)) {
        LocalModelPolicyNotice()
        return
    }
    if (!showFullLibrary && rememberSetupMode() == SetupMode.BASIC) {
        SettingsSection {
            Text(uiText(UiR.string.setup_basic_selected_translation, TranslationOptions.label(config.localTranslationModelId)),
                style = MaterialTheme.typography.labelLarge)
            LocalBundleUi(config, translationOnly = true)
            AdvancedSetupLink()
        }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads = remember { FileDownloads(context.applicationContext) }
    val store = remember { LocalTranslationModels(File(context.filesDir, "translation-models")) }
    val registry = remember { ModelRegistry.getInstance(context) }
    val registryModels by registry.registeredModels.collectAsState()
    val catalog = remember { translationBrowserItems() }
    val languageModel = rememberCaptionLanguageModel(config)
    val spoken = CaptionLanguages.translationSource(config, CloudConfigStore.sttMode(context), languageModel)
    val browsePrefix=if(onLocalModelSelected!=null)"ocr-translation" else "translation"
    var source by com.sal7one.transiber.models.rememberModelBrowseString("$browsePrefix-source",selectionSource ?: spoken.takeIf {it in catalog.flatMap {model ->model.sourceLanguages}} ?: "any")
    var target by com.sal7one.transiber.models.rememberModelBrowseString("$browsePrefix-target",selectionTarget ?: config.target.languageTag)
    LaunchedEffect(selectionSource,selectionTarget) {
        if(onLocalModelSelected!=null) {selectionSource?.let {source=it};selectionTarget?.let {target=it}}
    }
    var query by com.sal7one.transiber.models.rememberModelBrowseString("translation-query", "")
    var kind by com.sal7one.transiber.models.rememberModelBrowseString("translation-kind", "any")
    var installedOnly by com.sal7one.transiber.models.rememberModelBrowseBoolean("translation-installed")
    var measuredOnly by rememberSaveable { mutableStateOf(false) }
    var hardwareId by com.sal7one.transiber.models.rememberModelBrowseString("translation-hardware", "all")
    val hardware = ModelHardwareFilter.fromKey(hardwareId)
    var showPivots by com.sal7one.transiber.models.rememberModelBrowseBoolean("translation-pivots", MarianCascade.find(config.localTranslationModelId) != null)
    var platformDetails by rememberSaveable { mutableStateOf(config.localTranslationModelId == TranslationOptions.ML_KIT) }
    var records by remember { mutableStateOf<List<FileDownload>>(emptyList()) }
    var installed by remember { mutableStateOf<Set<String>>(emptySet()) }
    var invalidInstalls by remember { mutableStateOf<Set<String>>(emptySet()) }
    var repairingInstalls by remember { mutableStateOf<Set<String>>(emptySet()) }
    val importBatches by com.sal7one.transiber.models.ModelImportQueue.state.collectAsState()
    val importBatch = importBatches["translation-gguf"]
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        val latestRecords = withContext(Dispatchers.IO) { if (ByokPolicy.FEATURE_BYOK) downloads.list() else emptyList() }
        val repairCandidates = repairingInstalls
        val repaired = withContext(Dispatchers.IO) { repairCandidates.filterTo(mutableSetOf()) { id ->
            val related = latestRecords.filter { it.modelId == id || MarianPackage.part(it.modelId)?.pairId == id }
            if (related.none { it.installed } || related.any { it.active }) false
            else try {
                val spec = TranslationCatalog.models.firstOrNull { it.id == id }
                if (spec != null) ModelIntegrity.inspect(store.file(spec), spec.sha256)
                else MarianPackage.modelDirectory(context, checkNotNull(MarianPackage.find(id)))
                true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
        } }
        invalidInstalls = invalidInstalls - repaired
        repairingInstalls = repairingInstalls - repaired
        val snapshot = withContext(Dispatchers.IO) {
            val gguf = store.installed().map { it.id }.toSet() - invalidInstalls
            val pairs = MarianPackage.pairs.filter { pair -> pair.id !in invalidInstalls &&
                MarianPackage.installed(context, pair)?.let { it.isValid && translationFilesPresent(pair, File(it.path)) } == true
            }.map { it.id }.toSet()
            val routes = MarianCascade.routes.filter { it.first.id in pairs && it.second.id in pairs }.map { it.id }.toSet()
            (gguf + pairs + routes) to latestRecords
        }
        installed = snapshot.first
        records = snapshot.second
    }
    LaunchedEffect(registryModels) {
        do {
            try { refresh() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: e.toString() }
            if (!ByokPolicy.FEATURE_BYOK) break
            delay(1500)
        } while (isActive)
    }
    LaunchedEffect(repairRevision) {
        val browse = UserPreferences.store(context, "translation-browser")
        (repairModelId.takeIf { repairRevision > 0 } ?: browse.getString("model", null))?.let { id ->
            TranslationCatalog.models.firstOrNull { it.id == id }?.let { query = it.label.substringBefore(" · "); kind = "text" }
            com.sal7one.common_jni.translation.Ct2Catalog.find(id)?.let { query=it.label.substringBefore(" · ");kind="compact" }
            val pair = MarianPackage.find(id)
            val route = MarianCascade.find(id)
            if (pair != null || route != null) {
                source = pair?.source ?: checkNotNull(route).source
                target = pair?.target ?: checkNotNull(route).target
                kind = "compact"; showPivots = route != null
            }
            installedOnly = false
            browse.edit().remove("model").apply()
        }
    }
    fun select(id: String, fixedTarget: String? = null) {
        if(onLocalModelSelected!=null) {
            onLocalModelSelected(id)
            message=uiText(UiR.string.ocr_translator_saved_for_both)
            error=if(selectionSource!=null && selectionTarget!=null && !TranslationOptions.supports(id,selectionSource,selectionTarget))
                uiText(UiR.string.ui_1_s_does_not_support_2_s_3_s_choose_a_supported_language_pair_or_c8a2b,TranslationOptions.label(id),selectionSource,selectionTarget) else null
            return
        }
        update { current ->
            val requestedTarget = fixedTarget ?: target.takeIf { it != "any" && it in TranslationOptions.targetLanguages(id, source) }
            val next = current.copy(localTranslationModelId = id, textTranslationProviderId = "local",
                target = requestedTarget?.let(TranslationTarget::of) ?: current.target)
            if (showCaptionControls) next.copy(localTranslationEnabled = true, mode = CaptionMode.TRANSLATE) else next
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) try {
            val app = context.applicationContext
            com.sal7one.transiber.models.ModelImportQueue.submit(app, "translation-gguf", uris) { source ->
                com.sal7one.transiber.runtime.LocalModelPolicy.requireAllowed(app, "translation model import")
                val (spec, imported) = source.open().use { store.importCatalog(it, checkActive = source::checkActive) }
                ModelSourceBindings.recordImported(app, spec.id, source.uri, listOf(imported))
                spec.label
            }
        } catch (e: Exception) { error = e.message ?: e.toString() }
    }
    LaunchedEffect(importBatch?.revision) {
        if (importBatch?.outcomes?.any { it.error.isBlank() } == true) {
            invalidInstalls = invalidInstalls - importBatch.outcomes.filter { it.error.isBlank() }.mapNotNull { outcome ->
                TranslationCatalog.models.firstOrNull { it.label == outcome.result }?.id
            }.toSet()
            refresh()
        }
    }
    val languages = remember(catalog) { catalog.flatMap { it.sourceLanguages + it.targetLanguages }.distinct().sortedBy(TranslationLanguages::label) }
    val options = listOf("any" to uiText(UiR.string.model_browser_all_languages)) + languages.map { it to TranslationLanguages.label(it) }
    fun measured(id: String) = !measuredOnly || modelSpeedReferences(id, source, target).isNotEmpty()
    fun visibleVariants(item: TranslationBrowserItem) = item.matchingVariants(query, installed.takeIf { installedOnly })
        .filter { measured(it.id) }
    val shown = catalog.filter { item ->
        item.matches(query, source, target, kind) &&
            (if (item.compact) measured(item.id) && (!installedOnly || item.installed(installed)) else visibleVariants(item).isNotEmpty()) &&
            (!item.throughEnglish || showPivots) && hardware.matches(translationGpuPaths(item.variants.isNotEmpty()))
    }
    val shownCt2Count = Ct2Catalog.models.filter {
        ct2BrowserMatches(it, query, source, target, kind, hardware) && measured(it.id) && (!installedOnly || Ct2Package.installed(context, it))
    }.map { it.groupId }.distinct().size
    val showPlatform = PlatformTranslation.available && hardware.matches(emptySet()) && measured(TranslationOptions.ML_KIT)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SettingsLayout.cardGap)) {
        if (showCaptionControls) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SettingsLayout.contentGap),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(config.localTranslationEnabled, { enabled -> update { it.copy(localTranslationEnabled = enabled,
                mode = if (enabled) CaptionMode.TRANSLATE else CaptionMode.CAPTIONS) } })
            Text(uiText(if (config.localTranslationEnabled) UiR.string.ui_translation_enabled_8b961 else UiR.string.ui_disabled_cc_only_9fa78), Modifier.weight(1f))
        }
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(SettingsLayout.cardPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(uiText(UiR.string.model_browser_selected), style = MaterialTheme.typography.labelMedium)
                Text(TranslationOptions.label(config.localTranslationModelId), style = MaterialTheme.typography.titleSmall)
            }
        }
        var engineOptions by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { engineOptions = !engineOptions }) { Text(uiText(UiR.string.explorer_translation_engine_options)) }
        if (engineOptions) TranslationAccelerationSetup()
        Text(uiText(UiR.string.translation_browser_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TabRow(if (installedOnly) 1 else 0) {
            Tab(!installedOnly, onClick = { installedOnly = false }, text = { Text(uiText(UiR.string.model_browser_browse)) })
            Tab(installedOnly, onClick = { installedOnly = true }, text = { Text(uiText(UiR.string.model_browser_manage)) })
        }
        ModelSearchField(query, { query = it })
        FilterChip(measuredOnly, onClick = { measuredOnly = !measuredOnly }, label = { Text(uiText(UiR.string.model_speed_measured_only)) })
        SettingsFieldPair(
            first = { ModelFilterPicker(uiText(UiR.string.model_translation_source), source, options, { source = it }, it) },
            second = { ModelFilterPicker(uiText(UiR.string.translation_browser_target), target, options, { target = it }, it) },
        )
        ModelFilterPicker(uiText(UiR.string.translation_browser_type), kind, listOf(
            "any" to uiText(UiR.string.translation_browser_type_all),
            "compact" to uiText(UiR.string.translation_browser_type_compact),
            "text" to uiText(UiR.string.translation_browser_type_text)), { kind = it })
        ModelHardwarePicker(hardware, { hardwareId = it })
        if (kind != "text") Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(showPivots, { showPivots = it })
            Text(uiText(UiR.string.translation_browser_pivots), style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedButton(enabled = importBatch?.active != true, onClick = { importer.launch(arrayOf("*/*")) }) { Text(uiText(UiR.string.model_import_batch_translation)) }
        com.sal7one.transiber.models.ModelImportStatus("translation-gguf")
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(onLocalModelSelected!=null && selectionSource!=null && selectionTarget!=null)Text(uiText(UiR.string.ocr_model_browser_pair,
            TranslationLanguages.label(selectionSource),TranslationLanguages.label(selectionTarget)),style=MaterialTheme.typography.bodySmall)
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(uiText(UiR.string.model_browser_results, shown.size + shownCt2Count), style = MaterialTheme.typography.labelMedium)
            if (query.isNotBlank() || installedOnly || measuredOnly || source != "any" || target != "any" || kind != "any" || showPivots || hardware != ModelHardwareFilter.ALL) TextButton(onClick = {
                query = ""; installedOnly = false; measuredOnly = false; source = "any"; target = "any"; kind = "any"; showPivots = false; hardwareId = "all"
            }) { Text(uiText(UiR.string.explorer_clear_filters)) }
        }
        if (shown.isEmpty() && shownCt2Count == 0 && (!measuredOnly || !showPlatform)) ModelBrowserEmptyState(onReset = {
            query = ""; source = "any"; target = "any"; kind = "any"; installedOnly = false; measuredOnly = false; showPivots = false; hardwareId = "all"
        })
        if (hardware.matches(emptySet()) && (!measuredOnly || shownCt2Count > 0)) {
            Ct2ModelsUi(query,source,target,kind,installedOnly,config.localTranslationModelId,{ select(it) },{ error=it }, measuredOnly)
        }
        shown.forEach { item -> key(item.id) {
            var variantId by rememberSaveable { mutableStateOf("") }
            var details by rememberSaveable { mutableStateOf(false) }
            val variants = visibleVariants(item)
            val spec = variants.firstOrNull { it.id == variantId } ?: variants.takeIf { it.isNotEmpty() }
                ?.let { preferredTranslationVariant(it, installed, config.localTranslationModelId) }
            val id = spec?.id ?: item.id
            val ready = id in installed
            val selected = ready && id == config.localTranslationModelId
            val pair = item.pair
            val route = item.route
            val parts = pair?.parts ?: route?.let { it.first.parts + it.second.parts }.orEmpty()
            val progress = translationDownloadState(if (spec != null) setOf(id) else parts.map { it.id }.toSet(), records,
                parts.filter { it.pairId in installed }.map { it.id }.toSet())
            val active = !ready && progress.active
            val record = progress.record
            val failed = progress.failure
            val stage = progress.stage
            val bytes = spec?.bytes ?: pair?.downloadBytes ?: checkNotNull(route).downloadBytes
            val license = spec?.license ?: pair?.license ?: checkNotNull(route).let { listOf(it.first.license, it.second.license).distinct().joinToString("; ") }
            val fixedSource = pair?.source ?: route?.source
            val fixedTarget = pair?.target ?: route?.target
            OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(
                containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    else MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(SettingsLayout.cardPadding), verticalArrangement = Arrangement.spacedBy(SettingsLayout.contentGap)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                    ModelSpeedLine(id, source, target)
                    ModelGpuPaths(translationGpuPaths(item.variants.isNotEmpty()))
                    Text(uiText(if (item.compact) {
                        if (item.throughEnglish) UiR.string.explorer_translation_pivot else UiR.string.explorer_translation_direct
                    } else UiR.string.explorer_translation_multilingual), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Text(if (spec != null) uiText(UiR.string.translation_browser_multilingual_size, spec.sourceLanguages.size, bytes / 1_048_576)
                        else uiText(UiR.string.translation_browser_pair_size, TranslationLanguages.label(checkNotNull(fixedSource)),
                            TranslationLanguages.label(checkNotNull(fixedTarget)), bytes / 1_048_576), style = MaterialTheme.typography.bodyMedium)
                    if (route != null) Text(uiText(UiR.string.model_marian_via_english_warning), style = MaterialTheme.typography.bodySmall)
                    if (spec?.family == "milmmt-46" || spec?.family == "index-translate" || spec?.family == "eurollm" || spec?.family == "riva-translate" || spec?.quantization == "Q2_K")
                        Text(uiText(UiR.string.translation_browser_experimental), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (selected || ready || stage != null || progress.completed > 0) ModelStatusLabel(when {
                        selected -> uiText(UiR.string.model_browser_selected)
                        ready -> uiText(UiR.string.model_download_installed)
                        stage != null -> uiText.downloadStage(stage)
                        else -> uiText(UiR.string.translation_browser_partial)
                    }, selected)
                    if (!ready && parts.isNotEmpty() && progress.completed > 0)
                        Text(uiText(UiR.string.model_files_downloaded, progress.completed, progress.total), style = MaterialTheme.typography.bodySmall)
                    if (active) {
                        val fraction = if (spec != null) record?.transferFraction() else null
                        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (stage in setOf(DownloadStage.VERIFYING, DownloadStage.INSTALLING)) Text(uiText(UiR.string.model_download_processing_hint), style = MaterialTheme.typography.bodySmall)
                    }
                    failed?.let { Text(it.error.ifBlank { uiText(UiR.string.ui_download_failed_reason_1_s_8bb99, it.reason) }, color = MaterialTheme.colorScheme.error) }
                    if (!selected) Button(modifier = Modifier.fillMaxWidth().heightIn(min = SettingsLayout.touchTarget), enabled = !busy && !active, onClick = {
                        if (!ready && !ByokPolicy.FEATURE_BYOK) {
                            if (spec != null) { importer.launch(arrayOf("*/*")) }
                            else { installedOnly = true; message = uiText(UiR.string.translation_browser_import_pair_hint) }
                        } else if (ready) scope.launch {
                            busy = true; error = null
                            try {
                                withContext(Dispatchers.IO) {
                                    if (spec != null) ModelIntegrity.inspect(store.file(spec), spec.sha256)
                                    else (listOfNotNull(pair) + listOfNotNull(route?.first, route?.second)).forEach { component ->
                                        try { MarianPackage.modelDirectory(context, component) }
                                        catch (e: Exception) { withContext(Dispatchers.Main) { invalidInstalls = invalidInstalls + component.id }; throw e }
                                    }
                                }
                                select(id, fixedTarget)
                                refresh()
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                if (spec != null) invalidInstalls = invalidInstalls + spec.id
                                installed = installed - invalidInstalls - id
                                error = e.message ?: e.toString()
                            }
                            finally { busy = false }
                        }
                        else scope.launch {
                            busy = true; error = null; message = null
                            try {
                                withContext(Dispatchers.IO) {
                                    if (spec != null) downloads.enqueue(DownloadSpec.parse(spec.url, spec.fileName), true, spec.id)
                                    else if (pair != null) MarianPackage.enqueue(context, downloads, pair)
                                    else MarianCascade.enqueue(context, downloads, checkNotNull(route))
                                }
                                repairingInstalls = repairingInstalls + (setOf(id) + parts.map { it.pairId }).intersect(invalidInstalls)
                                refresh()
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: e.toString() }
                            finally { busy = false }
                        }
                    }) { Text(when {
                        selected -> uiText(UiR.string.model_browser_selected)
                        active -> uiText.downloadStage(checkNotNull(stage))
                        ready -> uiText(UiR.string.translation_browser_use)
                        !ByokPolicy.FEATURE_BYOK -> uiText(UiR.string.translation_browser_import)
                        stage == DownloadStage.PAUSED -> uiText(UiR.string.ui_resume_download)
                        failed != null -> uiText(UiR.string.ui_retry_download_install_e5444)
                        stage == DownloadStage.READY -> uiText(UiR.string.ui_install_downloaded_model_d458c)
                        progress.completed > 0 -> uiText(UiR.string.translation_browser_download_remaining)
                        else -> uiText(UiR.string.model_browser_download_install)
                    }) }
                    ModelLibraryDisclosure(uiText(UiR.string.library_details), details, { details = !details }) {
                    if (spec != null) ModelSourceLinks(spec.originalModelCard, spec.filesUrl, spec.licenseUrl, onError = { error = it })
                    else (listOfNotNull(pair) + listOfNotNull(route?.first, route?.second)).distinctBy { it.id }.forEach { component ->
                        if (route != null) Text(
                            "${TranslationLanguages.label(component.source)} → ${TranslationLanguages.label(component.target)}",
                            style = MaterialTheme.typography.labelMedium)
                        ModelSourceLinks(component.originalModelCard, component.filesUrl, component.licenseUrl, onError = { error = it })
                    }
                        if (variants.size > 1) ModelFilterPicker(uiText(UiR.string.model_browser_precision), id,
                            variants.map { it.id to "${it.quantization} · ${it.bytes / 1_048_576} MiB" }, { variantId = it })
                        else if (spec != null) Text(uiText(UiR.string.model_browser_format, spec.quantization), style = MaterialTheme.typography.bodySmall)
                        Text(uiText(UiR.string.ui_1_s_imported_files_must_match_the_selected_artifact_8b0a8, license), style = MaterialTheme.typography.bodySmall)
                        if (spec != null) {
                            if (spec.family in setOf("eurollm", "riva-translate")) Text(spec.evaluationNote, style = MaterialTheme.typography.bodySmall)
                            if (spec.family == "index-translate") Text(uiText(UiR.string.translation_browser_index_new), style = MaterialTheme.typography.bodySmall)
                            val budget = DownloadBudget.estimate(spec.bytes, spec.bytes, record?.bytes?.coerceIn(0, spec.bytes) ?: 0)
                            if (!ready) Text(uiText(UiR.string.model_browser_disk, budget.sameVolumeRequired / 1_048_576), style = MaterialTheme.typography.bodySmall)
                            Text(uiText(UiR.string.translation_browser_memory_note), style = MaterialTheme.typography.bodySmall)
                            Text(uiText(UiR.string.model_browser_revision, spec.revision), style = MaterialTheme.typography.bodySmall)
                            Text(uiText(UiR.string.model_browser_integrity, spec.sha256), style = MaterialTheme.typography.bodySmall)
                            Text(spec.sourceLanguages.sortedBy(TranslationLanguages::label).joinToString(", ") { TranslationLanguages.label(it) }, style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(enabled = !busy, onClick = { importer.launch(arrayOf("*/*")) }) { Text(uiText(UiR.string.translation_browser_import)) }
                        } else {
                            Text(uiText(UiR.string.translation_browser_file_count, parts.size), style = MaterialTheme.typography.bodySmall)
                            if (!ready) {
                                val remaining = parts.sumOf { part -> part.bytes - (records.firstOrNull { it.modelId == part.id }?.bytes ?: 0).coerceIn(0, part.bytes) }
                                val budget = DownloadBudget(remaining, translationInstallationBytes(parts))
                                Text(uiText(UiR.string.model_browser_disk, budget.sameVolumeRequired / 1_048_576), style = MaterialTheme.typography.bodySmall)
                                Text(uiText(UiR.string.model_browser_disk_hint), style = MaterialTheme.typography.bodySmall)
                            }
                            Text(uiText(UiR.string.model_browser_revision, pair?.revision ?: checkNotNull(route).let { it.first.revision + " / " + it.second.revision }), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } }
        if (installedOnly && includeLegacy) {
            HorizontalDivider()
            if (hardware.matches(emptySet())) {
                Text(uiText(UiR.string.translation_browser_folder_import), style = MaterialTheme.typography.titleSmall)
                Text(uiText(UiR.string.translation_browser_import_pair_hint), style = MaterialTheme.typography.bodySmall)
                LegacyModelSetup(ModelEngineType.TRANSLATE, config, update, showDownloadSources = false)
            }

        }
        if (showPlatform) {
            HorizontalDivider()
            TextButton(onClick = { platformDetails = !platformDetails }) { Text(uiText(UiR.string.translation_browser_platform)) }
            ModelSpeedLine(TranslationOptions.ML_KIT, source, target)
            if (platformDetails) MlKitSetup(config, update,
                sourceLanguage = selectionSource ?: spoken, targetLanguage = selectionTarget ?: config.target.languageTag,
                onUse = if (onLocalModelSelected != null) ({ select(TranslationOptions.ML_KIT) }) else null)
        }
        if (showCaptionControls) {
            HorizontalDivider()
            CaptionLanguageFields(config, update, showSource = false,
                targetChoices = captionTranslationChoices(config, CloudConfigStore.sttMode(context)))
            Text(when {
                !config.localTranslationEnabled -> uiText(UiR.string.ui_original_language_cc_translation_model_stays_unloaded_4bd7f)
                spoken == "auto" -> uiText(UiR.string.ui_automatic_routing_uses_the_language_reported_by_asr_unknown_or_mi_6098f)
                TranslationOptions.supports(config.localTranslationModelId, spoken, config.target.languageTag) -> uiText(UiR.string.ui_supported_1_s_2_s_4844b, TranslationLanguages.label(spoken), config.target.label)
                else -> uiText(UiR.string.ui_unsupported_pair_1_s_2_s_cc_continues_b821c, spoken, config.target.languageTag)
            }, style = MaterialTheme.typography.bodySmall)
        }
    }
}
