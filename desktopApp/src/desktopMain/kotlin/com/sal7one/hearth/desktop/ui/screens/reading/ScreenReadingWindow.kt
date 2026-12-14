package com.sal7one.hearth.desktop.ui.screens.reading

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.sal7one.hearth.desktop.DesktopReadingState
import com.sal7one.hearth.desktop.DesktopScreenReadingState
import com.sal7one.hearth.desktop.platform.DesktopScreenCapture
import com.sal7one.hearth.desktop.platform.OverlayWindowPresentation
import com.sal7one.hearth.desktop.ui.components.*
import com.sal7one.hearth.desktop.ui.screens.overlay.OverlayBounds
import com.sal7one.hearth.desktop.ui.screens.overlay.clampOverlayBounds
import com.sal7one.hearth.desktop.ui.screens.overlay.overlayDisplayFor
import com.sal7one.hearth.desktop.ui.screens.overlay.overlayDisplays
import com.sal7one.hearth.desktop.ui.theme.AccentPreset
import com.sal7one.hearth.desktop.ui.theme.HearthTheme
import com.sal7one.hearth.desktop.ui.theme.HearthType
import java.awt.image.BufferedImage

internal data class ReadingWindowPlacement(val captions: OverlayBounds, val controls: OverlayBounds)

/** A live overlay inside the input crop has to disappear before every screen capture. */
internal fun readingWindowPlacement(selection: OverlayBounds, display: OverlayBounds, live: Boolean): ReadingWindowPlacement {
    val gap = 8
    val above = selection.y - gap - selection.height
    val below = selection.y + selection.height + gap
    val bottom = display.y + display.height
    val captions = when {
        !live -> selection
        above >= display.y -> selection.copy(y = above)
        below + selection.height <= bottom -> selection.copy(y = below)
        else -> selection
    }
    val height = if (display.width < 480) 148 else 108
    val controls = OverlayBounds(selection.x, below, 480, height)
    val top = minOf(selection.y, captions.y)
    val end = maxOf(selection.y + selection.height, captions.y + captions.height)
    val candidates = listOf(
        controls.copy(y = end + gap),
        controls.copy(y = top - gap - height),
        controls.copy(x = selection.x + selection.width + gap, y = selection.y),
        controls.copy(x = selection.x - gap - controls.width, y = selection.y),
    ).map { clampOverlayBounds(it, display) }
    fun OverlayBounds.overlaps(other: OverlayBounds) =
        x < other.x + other.width && x + width > other.x && y < other.y + other.height && y + height > other.y
    val initial = candidates.firstOrNull { !it.overlaps(selection) && !it.overlaps(captions) }
        ?: candidates.firstOrNull { !it.overlaps(selection) } ?: candidates.first()
    return ReadingWindowPlacement(captions, initial)
}

/** Only replacement pixels are drawn; the browser beneath remains interactive and visible. */
@Composable
internal fun ScreenReadingWindow(
    screen: DesktopScreenReadingState, reading: DesktopReadingState,
    original: Boolean, live: Boolean, dark: Boolean, preset: AccentPreset,
    onPause: ()->Unit, onStop: ()->Unit, onRefresh: () -> Unit, onShowApp: ()->Unit, onOriginal: ()->Unit,
    onNativeError: (String)->Unit,
) {
    val region=screen.region ?: return
    val placement = remember(region, live) {
        val selection = OverlayBounds(region.x, region.y, region.width, region.height)
        readingWindowPlacement(selection, overlayDisplayFor(selection, overlayDisplays()).area, live)
    }
    val captions = placement.captions
    if(screen.overlayReady && !original) {
        Window(onCloseRequest=onStop,title="Hearth screen translations",icon=painterResource("hearth.png"),
            alwaysOnTop=true,undecorated=true,transparent=true,resizable=false,
            state=rememberWindowState(position=WindowPosition.Absolute(captions.x.dp,captions.y.dp),width=captions.width.dp,height=captions.height.dp)) {
            DisposableEffect(window, captions) {
                window.isAutoRequestFocus=false
                window.setBounds(captions.x,captions.y,captions.width,captions.height)
                DesktopScreenCapture.register(window)
                onDispose {DesktopScreenCapture.unregister(window)}
            }
            OverlayWindowPresentation(window,true,onNativeError)
            ScreenReadingLayer(screen.presented ?: reading, live)
        }
    }
    val initial = placement.controls
    Window(
        onCloseRequest = onStop, title = if (live) "Hearth · Live subtitles" else "Hearth · Page translation",
        icon = painterResource("hearth.png"), alwaysOnTop = true, resizable = false,
        state = rememberWindowState(
            position = WindowPosition.Absolute(initial.x.dp, initial.y.dp),
            width = initial.width.dp, height = initial.height.dp,
        ),
    ) {
        DisposableEffect(window) {
            window.isAutoRequestFocus = false
            DesktopScreenCapture.register(window)
            onDispose { DesktopScreenCapture.unregister(window) }
        }
        HearthTheme(dark = dark, preset = preset) {
            Column(
                Modifier.fillMaxSize().background(HearthTheme.colors.bg).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    if (reading.busy && !screen.paused) reading.phase else screen.phase,
                    style = HearthType.small, color = HearthTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HearthButton(if (screen.paused) "Resume" else "Pause", onPause, size = ButtonSize.Small)
                    HearthButton(if (original) "Translations" else "Original", onOriginal, size = ButtonSize.Small)
                    HearthButton("Read now", onRefresh, size = ButtonSize.Small, enabled = !screen.paused)
                    HearthButton("Show Hearth", onShowApp, size = ButtonSize.Small)
                    HearthButton("Stop", onStop, tone = ButtonTone.Ghost, size = ButtonSize.Small)
                }
            }
        }
    }
}

@Composable
internal fun ScreenReadingLayer(state: DesktopReadingState, live: Boolean = false) {
    val image = state.image ?: return
    val cleanup = remember(image, state.text, state.translations.keys, live) {
        if (!live && state.text.any { it.region.paint != null && it.region.bounds in state.translations }) {
            readingCleanupLayer(state).toComposeImageBitmap()
        } else null
    }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = with(density) { maxWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        val sx = width / image.width
        val sy = height / image.height
        if (cleanup != null) Canvas(Modifier.fillMaxSize()) {
            drawImage(cleanup, dstSize = IntSize(width.toInt(), height.toInt()))
        }
        state.text.forEach { item ->
            val translated = state.translations[item.region.bounds] ?: return@forEach
            val paint = item.region.paint.takeUnless { live }
            val rect = paint?.layout ?: item.region.bounds
            val scrim = when {
                live -> Color(0xED101720)
                paint != null -> Color.Transparent
                else -> Color.White
            }
            val foreground = if (live) Color.White else paint?.foreground?.let(::Color) ?: Color.Black
            Box(
                Modifier.offset { IntOffset((rect.x * sx).toInt(), (rect.y * sy).toInt()) }
                    .size(with(density) { (rect.width * sx).toDp() }, with(density) { (rect.height * sy).toDp() })
                    .background(scrim, RoundedCornerShape(if (live) 4.dp else 0.dp))
                    .padding(horizontal = if (live) 4.dp else 2.dp, vertical = if (live) 1.dp else 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    translated,
                    style = TextStyle(color = foreground, textAlign = TextAlign.Center,
                        textDirection = TextDirection.Content, fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal),
                    autoSize = TextAutoSize.StepBased(8.sp, 28.sp, 1.sp), overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Transparent replacement-only bitmap: artwork and unrecognized/untranslated text are never covered. */
internal fun readingCleanupLayer(state: DesktopReadingState): BufferedImage {
    val image=checkNotNull(state.image)
    val result=BufferedImage(image.width,image.height,BufferedImage.TYPE_INT_ARGB)
    val pixels=IntArray(image.width*image.height)
    state.text.filter {state.translations.containsKey(it.region.bounds)}.forEach {item ->item.region.paint?.let {paint ->
        val patch=paint.patch
        if(patch!=null)patch.forEachPixel {x,y,color ->pixels[y*image.width+x]=color}
        else paint.mask.forEachSpan {y,x,length ->java.util.Arrays.fill(pixels,y*image.width+x,y*image.width+x+length,paint.background)}
    }}
    result.setRGB(0,0,image.width,image.height,pixels,0,image.width)
    return result
}
