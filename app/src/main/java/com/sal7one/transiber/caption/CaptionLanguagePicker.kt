package com.sal7one.transiber.caption

import com.sal7one.transiber.R as UiR
import com.sal7one.transiber.i18n.*

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sal7one.common_jni.language.LanguageCatalog
import com.sal7one.hearth.core.models.TinyAsrEnglishArabic
import com.sal7one.transiber.byok.CloudConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keep the full picker available for dialects and other languages in the active pack. */
@Composable
internal fun TinyAsrLanguageButtons(selected: String, enabled: Boolean, onSelect: (String) -> Unit) {
    val text = rememberUiText()
    val active = TinyAsrEnglishArabic.forLanguage(selected)
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("en", "ar").forEach { code ->
            val label = text.languageLabel(LanguageCatalog.option(code))
            FilterChip(
                selected = active == TinyAsrEnglishArabic.forLanguage(code),
                onClick = { onSelect(code) },
                enabled = enabled,
                label = { Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            )
        }
    }
}

@Composable
internal fun TinyAsrCaptionButtons(
    config: CaptionOverlayConfig,
    installed: List<LocalSpeechModel>,
    enabled: Boolean,
    update: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
) {
    if (config.engine != CaptionEngineChoice.TINYASR || config.mode != CaptionMode.CAPTIONS) return
    val candidates = remember(installed, config.modelId) { mutableStateOf<List<LocalSpeechModel>?>(null) }
    LaunchedEffect(candidates) {
        candidates.value = withContext(Dispatchers.IO) { resolveTinyAsrCopies(installed, config.modelId) }
    }
    val models = tinyAsrCaptionSwitches(config, candidates.value ?: return)
    if (models.isEmpty()) return
    TinyAsrLanguageButtons(config.streamLanguage, enabled) { code ->
        val model = models.getValue(code)
        update { it.switchTinyAsrLanguage(code, model) }
    }
}

/** Shared app entry points; overlay supplies its own in-window presentation callback. */
@Composable
fun CaptionLanguageFields(
    config: CaptionOverlayConfig,
    onChange: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
    enabled: Boolean = true,
    showSource: Boolean = true,
    targetChoices: CaptionLanguageChoices? = null,
    onOpenOverlay: ((CaptionLanguagePicker) -> Unit)? = null,
    showTarget: Boolean = true,
    compact: Boolean = false,
) {
    val uiText = rememberUiText()

    val context = LocalContext.current
    val cloudMode = CloudConfigStore.sttMode(context)
    var picker by remember { mutableStateOf<CaptionLanguagePicker?>(null) }
    val model = rememberCaptionLanguageModel(config)
    val source = CaptionLanguages.source(config, cloudMode, model)
    val target = targetChoices ?: com.sal7one.transiber.translation.captionTranslationChoices(config, cloudMode)
    fun open(which: CaptionLanguagePicker) { if (onOpenOverlay != null) onOpenOverlay(which) else picker = which }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showSource) {
            val sourceCode = if (source.codes == setOf("model")) "model" else CaptionLanguages.effectiveSource(config, cloudMode, model)
            LanguageField(uiText(UiR.string.ui_spoken_language_cc_c652a), sourceCode, enabled && source.allowsSelection) { open(CaptionLanguagePicker.SOURCE) }
            Text(if (compact && model.id == com.sal7one.common_jni.speech.SpeechProfile.PHONON_2_5.id && sourceCode == "auto")
                uiText(UiR.string.phonon_25_auto_source_note)
            else if (compact && config.engine == CaptionEngineChoice.CLOUD && cloudMode != CloudConfigStore.SttMode.BATCH) uiText.label(cloudMode) else if (compact) model.label else uiText.note(source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (config.streamLanguage != sourceCode && config.streamLanguage != "auto") Text(
                uiText(UiR.string.ui_saved_hint_1_s_is_not_used_by_this_mode_09131, uiText.languageName(config.streamLanguage)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (showTarget && (config.mode == CaptionMode.TRANSLATE || targetChoices != null)) {
            LanguageField(uiText(UiR.string.ui_translate_to_a1ba6), config.target.languageTag, enabled) { open(CaptionLanguagePicker.TARGET) }
            if (!target.accepts(config.target.languageTag)) Text(uiText(UiR.string.ui_choose_an_output_language_supported_by_this_setup_96051), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    picker?.let { which ->
        Dialog(onDismissRequest = { picker = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding(), color = MaterialTheme.colorScheme.surface) {
                LanguagePickerContent(
                    title = if (which == CaptionLanguagePicker.SOURCE) uiText(UiR.string.ui_spoken_language_cc_c652a) else uiText(UiR.string.ui_translate_to_a1ba6),
                    choices = if (which == CaptionLanguagePicker.SOURCE) source else target,
                    selected = if (which == CaptionLanguagePicker.SOURCE) {
                        if (source.codes == setOf("model")) "model" else CaptionLanguages.effectiveSource(config, cloudMode, model)
                    } else config.target.languageTag,
                    onSelect = { code ->
                        onChange { if (which == CaptionLanguagePicker.SOURCE) it.selectSpokenLanguage(code)
                            else it.copy(target = TranslationTarget.of(code)) }
                        picker = null
                    }, onDismiss = { picker = null },
                )
            }
        }
    }
}

@Composable
private fun LanguageField(title: String, code: String, enabled: Boolean, onClick: () -> Unit) {
    val uiText = rememberUiText()
    val language = LanguageCatalog.option(code)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!enabled) {
            Text(uiText.languageLabel(language), Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics {
                contentDescription = "$title, ${uiText.languageName(language.code)}"
            }, style = MaterialTheme.typography.bodyLarge)
        } else OutlinedButton(onClick = onClick, enabled = true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics {
                contentDescription = "$title, ${uiText.languageName(language.code)}"
            }, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
            Text(language.flag, Modifier.padding(end = 12.dp).clearAndSetSemantics { })
            Text(uiText.languageLabel(language), Modifier.weight(1f), textAlign = TextAlign.Start)
            if (enabled) Icon(Icons.Default.ExpandMore, null, Modifier.padding(start = 8.dp))
        }
    }
}

/** A vertical list provides normal TalkBack scroll/select actions; flags never replace labels. */
@Composable
fun LanguagePickerContent(
    title: String,
    choices: CaptionLanguageChoices,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    searchable: Boolean = true,
) {
    val uiText = rememberUiText()
    val television = TvControls.isTvDevice(LocalContext.current)

    var query by rememberSaveable { mutableStateOf("") }
    val pickerCodes = choices.pickerCodes(selected)
    val rows = remember(pickerCodes, query, uiText) {
        val regular = LanguageCatalog.choices(pickerCodes, query).map { it.code }.toSet()
        LanguageCatalog.choices(pickerCodes).filter { it.code in regular || uiText.languageName(it.code).contains(query.trim(), ignoreCase = true) }
    }
    val customCode = choices.customCode(query)
    // The note is lazy item 0; language rows start at 1. Open on the current
    // selection, reset search results to the top, and return to the selection
    // when search is cleared. Manual scrolling does not restart this effect.
    val selectedIndex = rows.indexOfFirst { it.code == selected }
    val openingIndex = if (query.isBlank() && selectedIndex >= 0) selectedIndex + 1 else 0
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = openingIndex)
    LaunchedEffect(query, choices.codes, selected) { listState.scrollToItem(openingIndex) }
    Column(modifier.fillMaxSize().semantics { paneTitle = title }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(UiR.string.ui_back_without_changing_language_4e429))
            }
            Text(title, Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        }
        if (searchable) OutlinedTextField(value = query, onValueChange = { query = it },
            label = { Text(uiText(UiR.string.ui_search_languages_ea93e)) }, placeholder = { Text(uiText(UiR.string.ui_native_name_english_name_or_code_18590)) },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().selectableGroup(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "note") { Text(uiText.note(choices), Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (customCode != null) item(key = "custom-code") {
                TextButton(onClick = { onSelect(customCode) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(uiText(UiR.string.ui_use_language_code_1_s_checked_by_provider_283e3, customCode))
                }
            }
            if (rows.isEmpty() && customCode == null) item(key = "empty") { Text(uiText(UiR.string.ui_no_matching_languages_e9531), Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
            items(rows, key = { it.code }) { language ->
                if (television) RemoteButton(
                    label = if (language.nativeName == uiText.languageName(language.code)) language.nativeName
                        else "${language.nativeName} · ${uiText.languageName(language.code)}",
                    selected = language.code == selected,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 4.dp),
                    onClick = { onSelect(language.code) },
                ) else Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .selectable(selected = language.code == selected, role = Role.RadioButton, onClick = { onSelect(language.code) })
                    .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(language.flag, Modifier.padding(end = 16.dp).clearAndSetSemantics { })
                    Column(Modifier.weight(1f)) {
                        Text(if (language.code in setOf("auto", "model")) uiText.languageName(language.code) else language.nativeName, style = MaterialTheme.typography.bodyLarge)
                        if (language.nativeName != uiText.languageName(language.code)) Text(uiText.languageName(language.code),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    RadioButton(selected = language.code == selected, onClick = null, modifier = Modifier.padding(start = 8.dp))
                }
            }

        }
    }
}
