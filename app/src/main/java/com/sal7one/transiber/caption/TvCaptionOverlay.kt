package com.sal7one.transiber.caption

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Keep captions at the bottom of the viewport even when related services report a problem. */
internal fun tvCaptionText(
    content: CaptionReadingSnapshot,
    config: CaptionOverlayConfig,
    historyNotice: String? = null,
    translationNotice: String? = null,
): String {
    val partial = CaptionPresentation.partial(content, config).text
    val finals = CaptionPresentation.finals(content, config, reading = false)
    return buildList {
        historyNotice?.let { add(it) }
        translationNotice?.let { add(it) }
        if (config.tvSubtitleMode) {
            add(partial.ifBlank { finals.lastOrNull()?.let { CaptionPresentation.line(it, config).text }.orEmpty() })
        } else {
            finals.forEach { add(CaptionPresentation.line(it, config).text) }
            add(partial)
        }
    }.filter { it.isNotBlank() }.joinToString("\n")
}

/** Shared by the live TV window and editor preview: no controls, indicators, borders or handles. */
@Composable
internal fun TvOverlayText(text: String, config: CaptionOverlayConfig, modifier: Modifier = Modifier, scale: Float = 1f) {
    val palette = paletteFor(config.theme)
    val scroll = rememberScrollState()
    LaunchedEffect(text, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    val subtitles = config.tvSubtitleMode
    val ink = if (subtitles && config.textColorArgb == null) Color.White.copy(alpha = config.textOpacity.coerceIn(10, 100) / 100f)
        else captionTextColor(config, palette)
    Box(modifier.fillMaxSize().clipToBounds().then(if (subtitles) Modifier else Modifier.background(
        palette.surface.copy(alpha = effectiveSurfaceAlpha(palette.surface.alpha, config.backgroundOpacity))))) {
        Text(text, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().verticalScroll(scroll)
            .padding(horizontal = (6 * scale).dp, vertical = (2 * scale).dp),
            color = ink,
            fontSize = ((if (subtitles) 22 else 18) * config.fontScale.multiplier * scale).sp,
            lineHeight = ((if (subtitles) 28 else 24) * config.fontScale.multiplier * scale).sp,
            textAlign = if (subtitles) TextAlign.Center else TextAlign.Start,
            style = TextStyle(textDirection = TextDirection.Content,
                shadow = captionTextShadow(ink, config, scale, force = subtitles)))
    }
}
