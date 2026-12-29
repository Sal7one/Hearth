package com.sal7one.transiber.caption

import com.sal7one.transiber.R as UiR
import com.sal7one.transiber.i18n.*

import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import android.app.UiModeManager
import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sal7one.transiber.caption.CaptionEngineController.State
import com.sal7one.transiber.caption.CaptionEngineController.Status
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class CaptionSettingsPage { APPEARANCE, CAPTIONS, AUDIO }

internal data class OverlayPalette(
    val surface: Color,
    val onSurface: Color,
    val onSurfaceFaded: Color,
    // Brighter than onSurfaceFaded: used for interactive control labels (chips,
    // sliders, toggles) so unselected options stay legible on all four themes.
    val onSurfaceMuted: Color,
    val accent: Color,
    val chip: Color,
)

/** Surface alpha = theme surface alpha scaled by the user's opacity %, clamped.
 *  (Scales instead of replacing so SUBTLE stays subtle and HIGH_CONTRAST solid.) */
internal fun effectiveSurfaceAlpha(baseAlpha: Float, opacityPercent: Int): Float =
    (baseAlpha * opacityPercent / 100f).coerceIn(0f, 1f)

internal fun paletteFor(theme: CaptionTheme): OverlayPalette = when (theme) {
    CaptionTheme.DARK -> OverlayPalette(
        surface = Color(0xF01C1B1F),
        onSurface = Color(0xFFF4EFF4),
        onSurfaceFaded = Color(0xFFBDB8BD),
        onSurfaceMuted = Color(0xCCF4EFF4),
        accent = Color(0xFFD7BCFF),
        chip = Color(0x33D7BCFF),
    )
    CaptionTheme.HIGH_CONTRAST -> OverlayPalette(
        surface = Color(0xFF000000),
        onSurface = Color(0xFFFFFFFF),
        onSurfaceFaded = Color(0xFFCCCCCC),
        onSurfaceMuted = Color(0xFFFFFFFF),
        accent = Color(0xFFFFFF00),
        chip = Color(0x33FFFFFF),
    )
    CaptionTheme.LIGHT -> OverlayPalette(
        surface = Color(0xF6FFFFFF),
        onSurface = Color(0xFF1C1B1F),
        onSurfaceFaded = Color(0x991C1B1F),
        onSurfaceMuted = Color(0xC71C1B1F),
        accent = Color(0xFF6750A4),
        chip = Color(0x1F6750A4),
    )
    CaptionTheme.SUBTLE -> OverlayPalette(
        surface = Color(0x80000000),
        onSurface = Color(0xFFEFEEF0),
        onSurfaceFaded = Color(0x80EFEEF0),
        onSurfaceMuted = Color(0xB3EFEEF0),
        accent = Color(0xFFC6C4FF),
        chip = Color(0x24C6C4FF),
    )
}

/**
 * The caption overlay: a draggable caption bubble with a compact control
 * strip and separate appearance / CC settings. Rendered inside a WindowManager overlay window.
 */
@Composable
fun CaptionOverlayWindow(
    config: StateFlow<CaptionOverlayConfig>,
    engineState: StateFlow<State>,
    onConfigChange: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
    onDrag: (Int, Int) -> Unit,
    onDragFinished: () -> Unit = {},
    onClose: () -> Unit,
    onClear: () -> Unit,
    availableHeightDp: Float = 240f,
    onConfigPreview: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit = onConfigChange,
    onHeaderVisibilityChange: (Boolean) -> Unit = { expanded ->
        onConfigChange { it.copy(minimalHeaderExpanded = expanded) }
    },
) {
    val uiText = rememberUiText()

    val cfg by config.collectAsStateWithLifecycle()
    val state by engineState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val television = remember(context) { TvControls.isTvDevice(context) }
    val liveHistory = remember(state.history) { state.history.takeLast(CaptionReading.MAX_HISTORY) }
    val live = remember(liveHistory, state.partial, state.partialTranslation, state.partialRole, state.partialLanguage, cfg.showPartial) {
        CaptionReading.snapshot(state, cfg.showPartial, liveHistory)
    }
    if (television) {
        val historyNotice = state.historyError?.let { uiText(UiR.string.caption_history_error, it) }
        val message = state.error ?: tvCaptionText(live, cfg, historyNotice, state.translationNotice)
        TvOverlayText(message, cfg, Modifier.fillMaxWidth().height(availableHeightDp.coerceAtLeast(1f).dp))
        return
    }

    val palette = paletteFor(cfg.theme)
    val scrollState = rememberScrollState()
    // Keep settings navigation alive while the panel is replaced by live captions.
    val appearanceScrollState = rememberScrollState()
    val translationScrollState = rememberScrollState()
    val audioScrollState = rememberScrollState()
    var settingsPage by remember { mutableStateOf(CaptionSettingsPage.APPEARANCE) }
    var held by remember { mutableStateOf<CaptionReadingSnapshot?>(null) }
    val clipboard = LocalClipboardManager.current
    val content = held ?: live
    val bodyScroll = if (held == null) scrollState else rememberScrollState(initial = Int.MAX_VALUE)
    val controlsVisible = !cfg.tapThrough && (!cfg.minimalHeader || cfg.minimalHeaderExpanded || cfg.showSettings)
    val minimalReading = cfg.minimalHeader && !controlsVisible
    var interacting by remember { mutableStateOf(false) }
    var interactionRevision by remember { mutableIntStateOf(0) }
    val accessibility = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
    }

    LaunchedEffect(cfg.tapThrough, cfg.minimalHeader, cfg.minimalHeaderExpanded, cfg.showSettings) {
        if (cfg.tapThrough || (cfg.minimalHeader && !cfg.minimalHeaderExpanded && !cfg.showSettings)) held = null
    }
    // Live transcript updates must not keep controls open. Only user interaction
    // resets the timer; settings, history and an in-progress drag keep it suspended.
    LaunchedEffect(cfg.minimalHeader, cfg.minimalHeaderExpanded, cfg.showSettings,
        cfg.tapThrough, held != null, interacting, interactionRevision) {
        if (cfg.minimalHeader && cfg.minimalHeaderExpanded && !cfg.showSettings &&
            !cfg.tapThrough && held == null && !interacting && !accessibility.isTouchExplorationEnabled) {
            val timeout = if (Build.VERSION.SDK_INT >= 29) accessibility.getRecommendedTimeoutMillis(
                5_000, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS,
            ).toLong() else 5_000L
            delay(timeout)
            if (!accessibility.isTouchExplorationEnabled) onHeaderVisibilityChange(false)
        }
    }
    val height = availableHeightDp.coerceAtLeast(1f)
    Column(
        modifier = Modifier.fillMaxWidth().height(height.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    interacting = true
                    try {
                        do { val event = awaitPointerEvent(PointerEventPass.Initial) }
                        while (event.changes.any { it.pressed })
                    } finally {
                        interacting = false
                        interactionRevision++
                    }
                }
            }
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface.copy(alpha = if (cfg.showSettings) 0.97f else effectiveSurfaceAlpha(palette.surface.alpha, cfg.backgroundOpacity)))
            .border(0.5.dp, palette.onSurfaceFaded, RoundedCornerShape(16.dp)),
    ) {
        if (cfg.tapThrough && !cfg.minimalHeader) Text(uiText(UiR.string.ui_tap_lock_to_restore_controls_drag_lock_to_move_20d73),
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = palette.onSurface, fontSize = 12.sp)
        else if (controlsVisible) ControlStrip(cfg, state, palette, true, onDrag, onDragFinished, onClose,
            { held = null; onClear() }, onConfigChange, heightDp = height,
            onHideHeader = { held = null; onHeaderVisibilityChange(false) })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (cfg.showSettings && cfg.languagePicker != null) {
                val which = cfg.languagePicker
                val cloudMode = com.sal7one.transiber.byok.CloudConfigStore.sttMode(LocalContext.current)
                MaterialTheme(colorScheme = if (cfg.theme == CaptionTheme.LIGHT) androidx.compose.material3.lightColorScheme()
                    else androidx.compose.material3.darkColorScheme()) {
                    Surface(Modifier.fillMaxSize()) {
                        val languageModel = rememberCaptionLanguageModel(cfg)
                        val sourceChoices = CaptionLanguages.source(cfg, cloudMode, languageModel)
                        LanguagePickerContent(
                            title = if (which == CaptionLanguagePicker.SOURCE) uiText(UiR.string.ui_spoken_language_cc_c652a) else uiText(UiR.string.ui_translate_to_a1ba6),
                            choices = if (which == CaptionLanguagePicker.SOURCE) sourceChoices else com.sal7one.transiber.translation.captionTranslationChoices(cfg, cloudMode),
                            selected = if (which == CaptionLanguagePicker.SOURCE) {
                                if (sourceChoices.codes == setOf("model")) "model" else CaptionLanguages.effectiveSource(cfg, cloudMode, languageModel)
                            } else cfg.target.languageTag,
                            onSelect = { code -> onConfigChange {
                                if (which == CaptionLanguagePicker.SOURCE) it.selectSpokenLanguage(code).copy(languagePicker = null)
                                else it.copy(target = TranslationTarget.of(code), languagePicker = null)
                            } },
                            onDismiss = { onConfigChange { it.copy(languagePicker = null) } },
                            searchable = false,
                        )
                    }
                }
            } else if (cfg.showSettings) {
                SettingsPanel(
                    supportsSpeakerLabels = state.supportsSpeakerLabels,
                    cfg = cfg, palette = palette, currentHeightDp = height,
                    page = settingsPage,
                    onPageChange = { page -> onConfigChange { it }; settingsPage = page },
                    scrollState = when (settingsPage) {
                        CaptionSettingsPage.AUDIO -> audioScrollState
                        CaptionSettingsPage.CAPTIONS -> translationScrollState
                        CaptionSettingsPage.APPEARANCE -> appearanceScrollState
                    },
                    onConfigChange = onConfigChange,
                    onConfigPreview = onConfigPreview,
                    onClear = { held = null; onClear() },
                )
            } else {
                Column {
                    if (controlsVisible) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            held = if (held == null) live else null
                        }) {
                            Text(if (held == null) uiText(UiR.string.ui_read_history_2f89b) else uiText(UiR.string.ui_back_to_live_e83c9), color = palette.accent)
                        }
                        if (held != null) {
                            TextButton(onClick = {
                                val text = CaptionPresentation.copyText(content, cfg)
                                clipboard.setText(AnnotatedString(text))
                            }) { Text(uiText(UiR.string.ui_copy_text_06a76), color = palette.accent) }
                        }
                    }
                    val reveal = if (cfg.minimalHeader && !controlsVisible && !cfg.tapThrough) Modifier.clickable(
                        onClickLabel = uiText(UiR.string.caption_show_controls),
                    ) { onHeaderVisibilityChange(true) } else Modifier
                    Box(Modifier.weight(1f).fillMaxWidth().then(reveal)) {
                        if (minimalReading) CaptionBody(cfg, state, content, false, palette, bodyScroll, minimal = true)
                        else SelectionContainer { CaptionBody(cfg, state, content, held != null, palette, bodyScroll) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlStrip(
    cfg: CaptionOverlayConfig,
    state: State,
    palette: OverlayPalette,
    dragEnabled: Boolean,
    onDrag: (Int, Int) -> Unit,
    onDragFinished: () -> Unit,
    onClose: () -> Unit,
    onClear: () -> Unit,
    onConfigChange: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
    heightDp: Float,
    onHideHeader: () -> Unit,
) {
    val uiText = rememberUiText()

    val moveStep = with(LocalDensity.current) { 32.dp.roundToPx() }
    val orientation = OverlayOrientation.from(LocalConfiguration.current.orientation)
    val showReset = cfg.showSettings && orientation == OverlayOrientation.PORTRAIT && heightDp < 250f
    val moveActions = listOf(
        CustomAccessibilityAction(uiText(UiR.string.ui_move_captions_up_d94cb)) { onDrag(0, -moveStep); onDragFinished(); true },
        CustomAccessibilityAction(uiText(UiR.string.ui_move_captions_down_f1f06)) { onDrag(0, moveStep); onDragFinished(); true },
        CustomAccessibilityAction(uiText(UiR.string.ui_move_captions_left_920be)) { onDrag(-moveStep, 0); onDragFinished(); true },
        CustomAccessibilityAction(uiText(UiR.string.ui_move_captions_right_a939e)) { onDrag(moveStep, 0); onDragFinished(); true },
    )
    val stripDrag = if (dragEnabled) {
        Modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragEnd = { onDragFinished() },
            ) { change, dragAmount ->
                change.consume()
                onDrag(dragAmount.x.toInt(), dragAmount.y.toInt())
            }
        }
    } else {
        Modifier
    }
    if (cfg.minimalHeader) {
        // A single scrolling toolbar keeps every action reachable on narrow phones
        // without wrapping into the caption's separately saved reading height.
        Row(Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.DragIndicator, uiText(UiR.string.ui_drag_to_move_captions_51a37),
                tint = palette.onSurfaceFaded,
                modifier = Modifier.size(48.dp).then(stripDrag).semantics { customActions = moveActions })
            IconButton(onClick = { onConfigChange { it.copy(paused = !it.paused) } },
                enabled = state.status != Status.ERROR, modifier = Modifier.size(48.dp)) {
                Icon(if (cfg.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    uiText(if (cfg.paused) UiR.string.ui_resume_captions_b31f8 else UiR.string.ui_pause_captions_dc66c), tint = palette.onSurfaceFaded)
            }
            if (!cfg.showSettings) IconButton(onClick = onClear, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Delete, uiText(UiR.string.ui_clear_previous_text_and_pending_translations_4cbd5), tint = palette.onSurfaceFaded)
            }
            IconButton(onClick = { onConfigChange { it.copy(showSettings = !it.showSettings, languagePicker = null) } }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Settings, uiText(UiR.string.ui_caption_settings_da0c8), tint = palette.onSurfaceFaded)
            }
            if (!cfg.showSettings) IconButton(onClick = onHideHeader, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.KeyboardArrowDown, uiText(UiR.string.caption_hide_controls), tint = palette.onSurfaceFaded)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, uiText(UiR.string.ui_stop_captions_58b64), tint = palette.onSurfaceFaded)
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val controlSize = 48.dp
    val narrow = maxWidth < 320.dp
    Column {
    if (narrow) StatusBadge(state, cfg, palette, Modifier.fillMaxWidth().padding(horizontal = 12.dp))
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Compact portrait panels retain a recovery control outside their scroll area.
        if (showReset) TextButton(
            onClick = { onConfigChange { it.resetOverlayPresentation(orientation) } },
            modifier = Modifier.height(controlSize).semantics {
                contentDescription = uiText(UiR.string.ui_reset_overlay_presentation)
            },
        ) { Text(uiText(UiR.string.ui_reset_44c57), color = palette.accent) }
        // Only this handle drags the window; scrolling and buttons own their gestures.
        Icon(
            Icons.Default.DragIndicator,
            contentDescription = uiText(UiR.string.ui_drag_to_move_captions_51a37),
            tint = palette.onSurfaceFaded,
            modifier = Modifier.size(48.dp).then(stripDrag).semantics { customActions = moveActions },
        )

        if (!narrow) StatusBadge(state = state, cfg = cfg, palette = palette, modifier = Modifier.weight(1f).align(Alignment.CenterVertically))

        IconButton(onClick = { onConfigChange { it.copy(paused = !it.paused) } }, enabled = state.status != Status.ERROR, modifier = Modifier.size(controlSize)) {
            Icon(
                if (cfg.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                if (cfg.paused) uiText(UiR.string.ui_resume_captions_b31f8) else uiText(UiR.string.ui_pause_captions_dc66c),
                tint = palette.onSurfaceFaded,
            )
        }
        if (!cfg.showSettings) IconButton(onClick = onClear, modifier = Modifier.size(controlSize)) {
            Icon(Icons.Default.Delete, uiText(UiR.string.ui_clear_previous_text_and_pending_translations_4cbd5), tint = palette.onSurfaceFaded)
        }
        IconButton(onClick = { onConfigChange { it.copy(showSettings = !it.showSettings, languagePicker = null) } }, modifier = Modifier.size(controlSize)) {
            Icon(Icons.Default.Settings, uiText(UiR.string.ui_caption_settings_da0c8), tint = palette.onSurfaceFaded)
        }
        IconButton(onClick = onClose, modifier = Modifier.size(controlSize)) {
            Icon(Icons.Default.Close, uiText(UiR.string.ui_stop_captions_58b64), tint = palette.onSurfaceFaded)
        }
    }
    }
    }
}

@Composable
private fun StatusBadge(state: State, cfg: CaptionOverlayConfig, palette: OverlayPalette, modifier: Modifier) {
    val uiText = rememberUiText()

    val label = when {
        cfg.paused -> uiText(UiR.string.ui_paused_c7dfb)
        state.status == Status.LOADING_MODEL -> uiText(UiR.string.ui_loading_1_s_aba14, state.modelName ?: "model")
        state.status == Status.ERROR -> state.error ?: uiText(UiR.string.ui_error_7f2f6)
        state.status == Status.CAPTURE_SILENT && cfg.source == CaptionSource.PLAYBACK_CAPTURE ->
            uiText(UiR.string.ui_no_capturable_audio_app_may_block_capture_try_microphone_input_709c8)
        state.status == Status.RUNNING && cfg.paused -> uiText(UiR.string.ui_paused_c7dfb)
        state.status == Status.RUNNING && cfg.mode == CaptionMode.TRANSLATE ->
            uiText(UiR.string.ui_translating_1_s_0d960, state.engineLabel)
        state.status == Status.RUNNING -> uiText(UiR.string.ui_captions_1_s_31caa, state.engineLabel)
        else -> state.status.name.lowercase(java.util.Locale.ROOT)
    }
    Text(
        text = label,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(palette.chip)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        color = palette.accent,
        fontSize = 10.sp,
        maxLines = 1,
    )
}

@Composable
private fun CaptionBody(
    cfg: CaptionOverlayConfig,
    state: State,
    content: CaptionReadingSnapshot,
    reading: Boolean,
    palette: OverlayPalette,
    scrollState: ScrollState,
    minimal: Boolean = false,
) {
    val uiText = rememberUiText()

    // A final remains the current caption even when previous-history is disabled.
    // One bounded scrolling viewport; no content-height feedback or whole-card drag.
    val lines = remember(content.history, cfg, reading) { CaptionPresentation.finals(content, cfg, reading) }
    val partial = remember(content, cfg) { CaptionPresentation.partial(content, cfg) }
    val paragraphs = remember(lines, partial, cfg, reading) {
        if (reading) emptyList() else CaptionLiveText.paragraphs(lines, partial, cfg)
    }
    val hasVisibleCaptions = lines.isNotEmpty() || !partial.empty
    LaunchedEffect(paragraphs, reading, scrollState.maxValue) {
        if (!reading && !scrollState.isScrollInProgress) scrollState.scrollTo(scrollState.maxValue)
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(scrollState).padding(horizontal = 12.dp, vertical = if (minimal) 6.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (reading) Text(
            uiText(UiR.string.ui_text_held_capture_continues_latest_120_segments_retained_ff712),
            color = palette.onSurfaceMuted, fontSize = 11.sp,
        )
        if (cfg.paused) {
            Text(uiText(UiR.string.ui_paused_resume_from_the_bubble_or_notification_58a85), color = palette.accent, fontSize = 13.sp)
        }
        if (!hasVisibleCaptions) {
            Text(when (state.status) {
                Status.LOADING_MODEL -> uiText(UiR.string.ui_connecting_loading_44380)
                Status.ERROR -> state.error ?: uiText(UiR.string.ui_caption_engine_failed_fa936)
                Status.CAPTURE_SILENT -> uiText(UiR.string.ui_no_capturable_audio_play_a_stream_if_it_stays_silent_the_app_may_fdefa)
                else -> uiText(when (CaptionPresentation.emptyText(content, cfg)) {
                    CaptionEmptyText.WAITING_TRANSLATION -> UiR.string.caption_waiting_translation
                    CaptionEmptyText.ORIGINAL_UNAVAILABLE -> UiR.string.caption_original_unavailable
                    CaptionEmptyText.LISTENING -> UiR.string.ui_listening_6c19a
                })
            }, color = palette.onSurface, fontSize = 14.sp)
        }
        // A slow translator or a failed history write must never scroll live CC off screen.
        state.historyError?.let {
            Text(uiText(UiR.string.caption_history_error, it), color = palette.accent, fontSize = 12.sp)
        }
        state.translationNotice?.let {
            Text(it, color = palette.accent, fontSize = 12.sp)
        }
        state.localTranslationMetrics?.takeUnless { minimal }?.let {
            Text(it, color = palette.onSurfaceMuted, fontSize = 11.sp)
        }
        state.localSpeechMetrics?.takeUnless { minimal }?.let {
            Text(it, color = palette.onSurfaceMuted, fontSize = 11.sp)
        }
        if (reading) {
            // Held history keeps its original segment boundaries for reading/copying.
            lines.forEachIndexed { index, line ->
                LinePair(CaptionPresentation.line(line, cfg), cfg, palette,
                    faded = !partial.empty || index < lines.lastIndex)
            }
            if (!partial.empty) LinePair(partial, cfg, palette, false)
        } else {
            paragraphs.forEach { paragraph ->
                val text = remember(paragraph, cfg, palette) {
                    buildAnnotatedString {
                        paragraph.chunks.forEachIndexed { index, chunk ->
                            if (index != 0) append(" ")
                            val color = captionTextColor(cfg, palette, paragraph.translated, chunk.faded)
                            withStyle(SpanStyle(color = color, shadow = captionTextShadow(color, cfg))) {
                                append(chunk.text)
                            }
                        }
                    }
                }
                val rtlTarget = paragraph.translated && cfg.translationRtl
                Text(
                    text = text,
                    modifier = Modifier.fillMaxWidth().testTag(
                        if (paragraph.translated) "caption-live-translation" else "caption-live-original"),
                    fontSize = (if (paragraph.translated) 15.sp else 14.sp) * cfg.fontScale.multiplier,
                    lineHeight = (if (paragraph.translated) 21.sp else 20.sp) * cfg.fontScale.multiplier,
                    textAlign = if (rtlTarget) TextAlign.Right else TextAlign.Start,
                    style = LocalTextStyle.current.copy(textDirection =
                        if (rtlTarget) TextDirection.ContentOrRtl else TextDirection.Content),
                )
            }
        }
        state.error?.takeIf { hasVisibleCaptions }?.let {
            Text(it, color = palette.accent, fontSize = 12.sp)
        }
    }
}

/**
 * One utterance rendered per the display setting: original only, translation
 * only, or both. Arabic (RTL) translation text is right-aligned and uses
 * Compose's bidi-aware text resolution.
 */
@Composable
private fun LinePair(
    pair: CaptionVisiblePair,
    cfg: CaptionOverlayConfig,
    palette: OverlayPalette,
    faded: Boolean,
) {
    pair.original?.let { original ->
        Text(
            text = original,
            modifier = Modifier.fillMaxWidth(),
            color = captionTextColor(cfg, palette, faded = faded),
            fontSize = (14.sp * cfg.fontScale.multiplier),
            lineHeight = (20.sp * cfg.fontScale.multiplier),
            textAlign = TextAlign.Start,
            style = LocalTextStyle.current.copy(textDirection = TextDirection.Content,
                shadow = captionTextShadow(captionTextColor(cfg, palette, faded = faded), cfg)),
        )
    }
    pair.translation?.let { translation ->
        Text(
            text = translation,
            modifier = Modifier.fillMaxWidth(),
            color = captionTextColor(cfg, palette, translated = true, faded = faded),
            fontSize = (15.sp * cfg.fontScale.multiplier),
            lineHeight = (21.sp * cfg.fontScale.multiplier),
            // RTL targets render right-aligned; Compose handles bidi runs in
            // mixed-script lines automatically.
            textAlign = if (cfg.translationRtl) TextAlign.Right else TextAlign.Start,
            style = LocalTextStyle.current.copy(textDirection =
                if (cfg.translationRtl) TextDirection.ContentOrRtl else TextDirection.Content,
                shadow = captionTextShadow(captionTextColor(cfg, palette, translated = true, faded = faded), cfg)),
        )
    }
}

@Composable
private fun SettingsPanel(
    supportsSpeakerLabels: Boolean,
    cfg: CaptionOverlayConfig,
    palette: OverlayPalette,
    currentHeightDp: Float,
    page: CaptionSettingsPage,
    onPageChange: (CaptionSettingsPage) -> Unit,
    scrollState: ScrollState,
    onConfigChange: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
    onConfigPreview: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
    onClear: () -> Unit,
) {
    val uiText = rememberUiText()

    val context = LocalContext.current
    fun openSetup(page: Int) {
        context.startActivity(android.content.Intent(context, com.sal7one.transiber.MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("page", page))
        onConfigChange { it.copy(showSettings = false) }
    }
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(
        primary = palette.accent, onPrimary = palette.surface,
        secondaryContainer = palette.chip, onSecondaryContainer = palette.accent,
        surface = palette.surface, onSurface = palette.onSurface,
        surfaceVariant = palette.chip, onSurfaceVariant = palette.onSurfaceMuted,
        outline = palette.onSurfaceFaded.copy(alpha = 0.4f),
    )) {
      CompositionLocalProvider(LocalContentColor provides palette.onSurface) {
      Column(Modifier.fillMaxWidth().verticalScroll(scrollState)) {
        ChipRow(Modifier.padding(horizontal = 14.dp)) {
            FilterChip(selected = page == CaptionSettingsPage.APPEARANCE, onClick = { onPageChange(CaptionSettingsPage.APPEARANCE) }, label = { Text(uiText(UiR.string.ui_appearance_41def)) })
            FilterChip(selected = page == CaptionSettingsPage.CAPTIONS, onClick = { onPageChange(CaptionSettingsPage.CAPTIONS) }, label = { Text(uiText(UiR.string.ui_cc_translation_508d4)) })
            FilterChip(selected = page == CaptionSettingsPage.AUDIO, onClick = { onPageChange(CaptionSettingsPage.AUDIO) }, label = { Text(uiText(UiR.string.ui_overlay_audio_tab)) })
        }
        androidx.compose.runtime.key(page) {
        Column(Modifier.fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (page == CaptionSettingsPage.AUDIO) {
            com.sal7one.transiber.settings.SettingsSpeechAloudUi(
                cfg, onConfigChange, showDeviceMediaVolume = true, onOpenVoices = { openSetup(12) },
            )
        } else if (page == CaptionSettingsPage.APPEARANCE) {
            ToggleRow(uiText(UiR.string.caption_minimal_header), cfg.minimalHeader, palette) { checked ->
                onConfigChange { it.copy(minimalHeader = checked, minimalHeaderExpanded = false) }
            }
            SettingsCaption(uiText(UiR.string.caption_minimal_header_help), palette)
            if (cfg.minimalHeader && cfg.tapThrough) SettingsCaption(uiText(UiR.string.caption_minimal_header_lock_help), palette)
            val selectedHeight = if (cfg.minimalHeader) cfg.minimalHeightDp.toFloat()
                else cfg.bubbleHeightDp?.toFloat() ?: currentHeightDp
            val minimumHeight = if (cfg.minimalHeader) 48f else 144f
            SliderRow(uiText(UiR.string.ui_height_dp, selectedHeight.toInt()), selectedHeight.coerceIn(minimumHeight, 600f),
                minimumHeight..600f, palette,
                onPreview = { value -> onConfigPreview { it.withActiveOverlayHeightDp(value.toInt()) } },
            ) { value -> onConfigChange { it.withActiveOverlayHeightDp(value.toInt()) } }
            ChipRow {
                listOf(uiText(UiR.string.ui_compact_1df39) to if (cfg.minimalHeader) 64 else 160,
                    uiText(UiR.string.ui_comfortable_23137) to if (cfg.minimalHeader) 96 else 240,
                    uiText(UiR.string.ui_large_738fd) to if (cfg.minimalHeader) 144 else 320).forEach { (label, size) ->
                    FilterChip(selected = selectedHeight.toInt() == size,
                        onClick = { onConfigChange { it.withActiveOverlayHeightDp(size) } }, label = { Text(label) })
                }
            }
        SettingsLabel(uiText(UiR.string.ui_text_size_3cc6e), palette)
        ChipRow {
            CaptionFontScale.entries.forEach { scale ->
                FilterChip(
                    selected = cfg.fontScale == scale,
                    onClick = { onConfigChange { it.copy(fontScale = scale) } },
                    label = { Text(uiText.label(scale), fontSize = 11.sp) },
                )
            }
        }

        CaptionTextAppearanceControls(cfg, onConfigChange, onConfigPreview)

        SettingsLabel(uiText(UiR.string.ui_theme_a797e), palette)
        ChipRow {
            CaptionTheme.entries.forEach { theme ->
                FilterChip(
                    selected = cfg.theme == theme,
                    onClick = { onConfigChange { it.copy(theme = theme) } },
                    label = { Text(uiText.label(theme), fontSize = 11.sp) },
                )
            }
        }

        SettingsLabel(uiText(UiR.string.ui_position_cf1c8), palette)
        ChipRow {
            CaptionAnchor.entries.forEach { anchor ->
                FilterChip(
                    selected = cfg.anchor == anchor,
                    onClick = { onConfigChange { it.copy(anchor = anchor, xOffsetPx = 0, yOffsetPx = 0) } },
                    label = { Text(uiText.label(anchor), fontSize = 11.sp) },
                )
            }
            // Recovery from the panel too: snap a dragged bubble back to its
            // anchored default (same action as the notification button).
            FilterChip(
                selected = false,
                onClick = { onConfigChange { it.copy(xOffsetPx = 0, yOffsetPx = 0) } },
                label = { Text(uiText(UiR.string.ui_re_center_a540d), fontSize = 11.sp) },
            )
        }

        SliderRow(
            label = uiText(UiR.string.ui_width_1_s_f9552, cfg.widthPercent),
            value = cfg.widthPercent.toFloat(),
            range = 40f..100f,
            palette = palette,
            onPreview = { value -> onConfigPreview { it.copy(widthPercent = value.toInt()) } },
        ) { value -> onConfigChange { it.copy(widthPercent = value.toInt()) } }

        SliderRow(
            label = uiText(UiR.string.ui_background_1_s_6f4b0, cfg.backgroundOpacity),
            value = cfg.backgroundOpacity.toFloat(),
            range = 0f..100f,
            palette = palette,
        ) { value -> onConfigChange { it.copy(backgroundOpacity = value.toInt()) } }

        SettingsLabel(uiText(UiR.string.ui_previous_segments_1_s_5e486, cfg.historyLines), palette)
        ChipRow {
            listOf(0, 1, 2, 4, 8).forEach { lines ->
                FilterChip(
                    selected = cfg.historyLines == lines,
                    onClick = { onConfigChange { it.copy(historyLines = lines) } },
                    label = { Text("$lines", fontSize = 11.sp) },
                )
            }
        }

        ToggleRow(
            label = uiText(UiR.string.ui_show_live_partial_text_27286),
            checked = cfg.showPartial,
            palette = palette,
        ) { checked -> onConfigChange { it.copy(showPartial = checked) } }
        if (supportsSpeakerLabels) ToggleRow(
            label = uiText(UiR.string.caption_infer_speaker_names),
            checked = cfg.inferSpeakerNames,
            palette = palette,
        ) { checked -> onConfigChange { it.copy(inferSpeakerNames = checked) } }

        ToggleRow(
            label = uiText(UiR.string.ui_tap_through_keep_unlock_handle_a2050),
            checked = cfg.tapThrough,
            palette = palette,
        ) { checked -> onConfigChange { it.copy(tapThrough = checked) } }

        } else {
            CaptionSpeechModelPicker(cfg, onConfigChange, { openSetup(1) })
            CaptionSpeechTimingControls(cfg, onConfigChange)
            com.sal7one.transiber.caption.history.CaptionHistoryOptions(cfg, onConfigChange, { openSetup(16) })
            androidx.compose.material3.HorizontalDivider()
        SettingsLabel(uiText(UiR.string.ui_mode_a7b93), palette)
        ChipRow {
            CaptionMode.entries.forEach { mode ->
                FilterChip(
                    selected = cfg.mode == mode,
                    onClick = { onConfigChange { it.withCaptionMode(mode) } },
                    label = { Text(uiText.label(mode), fontSize = 11.sp, maxLines = 1) },
                )
            }
        }

        if (cfg.effectiveEngine.speechBackend != null) {
            ToggleRow(uiText(UiR.string.ui_text_translation_9f474), cfg.localTranslationEnabled, palette) { enabled ->
                onConfigChange { it.copy(localTranslationEnabled = enabled,
                    mode = if (enabled) CaptionMode.TRANSLATE else CaptionMode.CAPTIONS) }
            }
        }

        com.sal7one.transiber.translation.CaptionTranslatorChooser(cfg, onConfigChange, { openSetup(1) })
        CaptionLanguageFields(cfg, onConfigChange, onOpenOverlay = { which ->
            onConfigChange { it.copy(languagePicker = which) }
        })
        if (cfg.mode == CaptionMode.TRANSLATE) {
            SettingsLabel(uiText(UiR.string.ui_show_d97d1), palette)
            ChipRow {
                CaptionDisplay.entries.forEach { display ->
                    FilterChip(
                        selected = cfg.display == display,
                        onClick = { onConfigChange { it.copy(display = display) } },
                        label = { Text(uiText.label(display), fontSize = 11.sp, maxLines = 1) },
                    )
                }
            }
            if (cfg.display == CaptionDisplay.TRANSLATED) {
                ToggleRow(
                    label = uiText(UiR.string.caption_show_original_while_translating),
                    checked = cfg.showOriginalWhileTranslating,
                    palette = palette,
                ) { checked -> onConfigChange { it.copy(showOriginalWhileTranslating = checked) } }
                SettingsCaption(uiText(UiR.string.caption_show_original_while_translating_help), palette)
            }
        }

            if (cfg.effectiveEngine.speechBackend == null) {
                SettingsLabel(uiText(UiR.string.ui_current_speech_model_29c90), palette)
                Text(uiText.label(cfg.effectiveEngine), color = palette.onSurface)
                TextButton(onClick = { openSetup(1) }) { Text(uiText(UiR.string.ui_choose_or_download_models_a1983)) }
            }
            TextButton(onClick = { openSetup(3) }) { Text(uiText(UiR.string.ui_full_setup_cloud_settings_ac020)) }
            TextButton(onClick = onClear) { Text(uiText(UiR.string.ui_clear_transcript_05690)) }
        }
        Spacer(Modifier.height(8.dp))
        }
        }
      }
      }
    }
}

@Composable
private fun PresetRow(
    cfg: CaptionOverlayConfig,
    palette: OverlayPalette,
    onConfigChange: ((CaptionOverlayConfig) -> CaptionOverlayConfig) -> Unit,
) {
    val selectedId = CaptionPresets.selected(cfg)?.id
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        items(CaptionPresets.ALL, key = { it.id }) { preset ->
            PresetCard(
                preset = preset,
                selected = preset.id == selectedId,
                palette = palette,
                onClick = { onConfigChange { preset.applyTo(it) } },
            )
        }
    }
}

@Composable
private fun PresetCard(
    preset: CaptionPreset,
    selected: Boolean,
    palette: OverlayPalette,
    onClick: () -> Unit,
) {
    val uiText = rememberUiText()

    Surface(
        onClick = onClick,
        modifier = Modifier.width(132.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) palette.chip else palette.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) palette.accent else palette.onSurfaceFaded.copy(alpha = 0.4f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = uiText.label(preset),
                color = if (selected) palette.accent else palette.onSurface,
                fontSize = 12.sp,
                maxLines = 1,
            )
            Text(
                text = preset.description,
                color = palette.onSurfaceFaded,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun SettingsLabel(text: String, palette: OverlayPalette) {
    Text(text = text, color = palette.accent, fontSize = 11.sp)
}

@Composable
private fun SettingsCaption(text: String, palette: OverlayPalette) {
    Text(text = text, color = palette.onSurfaceFaded, fontSize = 10.sp)
}

@Composable
private fun ChipRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        content()
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    palette: OverlayPalette,
    onPreview: ((Float) -> Unit)? = null,
    onChange: (Float) -> Unit,
) {
    Column {
        SettingsLabel(label, palette)
        // Resize previews update the window, while release commits once to disk.
        var local by remember(value) { mutableFloatStateOf(value) }
        Slider(
            value = local,
            onValueChange = { local = it; onPreview?.invoke(it) },
            onValueChangeFinished = { onChange(local) },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
                inactiveTrackColor = palette.onSurfaceFaded.copy(alpha = 0.35f),
                activeTickColor = palette.surface,
                inactiveTickColor = palette.onSurfaceFaded.copy(alpha = 0.35f),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp).semantics { contentDescription = label },
        )
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    palette: OverlayPalette,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = palette.onSurface,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}
