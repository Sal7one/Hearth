package com.sal7one.hearth.desktop.ui.screens.reading

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.sal7one.hearth.core.vision.OcrRect
import com.sal7one.hearth.core.vision.MangaArtifacts
import com.sal7one.hearth.core.vision.PaddleArtifacts
import com.sal7one.hearth.core.vision.RelativeReadingArea
import com.sal7one.hearth.desktop.DesktopReadingState
import com.sal7one.hearth.desktop.DesktopScreenReadingState
import com.sal7one.hearth.desktop.data.DesktopObsCrops
import com.sal7one.hearth.desktop.ui.components.*
import com.sal7one.hearth.desktop.ui.icons.HearthIcons
import com.sal7one.hearth.desktop.ui.language.LanguageOption
import com.sal7one.hearth.desktop.ui.language.LanguagePicker
import com.sal7one.hearth.desktop.ui.language.languageLabel
import com.sal7one.hearth.desktop.ui.shell.PageScaffold
import com.sal7one.hearth.desktop.ui.theme.HearthTheme
import com.sal7one.hearth.desktop.ui.theme.HearthType
import com.sal7one.hearth.integration.ObsScreenshotClient
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import java.awt.image.BufferedImage

@Composable
internal fun ReadingScreen(
    state: DesktopReadingState = DesktopReadingState(),
    modelReady: Boolean = false, modelActivity: String? = null,
    target: String = "ar", targets: List<LanguageOption> = emptyList(),
    modelId: String = MangaArtifacts.lineProfileId, modelBytes: Long = MangaArtifacts.lineFiles.sumOf { it.bytes },
    translate: Boolean = true, showOriginal: Boolean = false, translationIssue: String? = null,
    onOpen: () -> Unit = {}, onRead: () -> Unit = {}, onCancel: () -> Unit = {},
    onDownload: () -> Unit = {}, onSetup: () -> Unit = {}, onCrop: (OcrRect?) -> Unit = {},
    onTarget: (String) -> Unit = {}, onTranslate: (Boolean) -> Unit = {},
    onOriginal: (Boolean) -> Unit = {}, onCopy: () -> Unit = {}, modifier: Modifier = Modifier,
    onModel: (String) -> Unit = {},
    source: String = "ja", sources: Set<String> = setOf("ja", "zh"), onSource: (String) -> Unit = {},
    screenState: DesktopScreenReadingState = DesktopScreenReadingState(), screenAvailable: Boolean = false,
    workflow: ReadingWorkflow = ReadingWorkflow.Image, onWorkflow: (ReadingWorkflow) -> Unit = {},
    choosingScreen: Boolean = false, onRefresh: () -> Unit = {},
    screenPollMs: Long = 2000, onScreenPoll: (Long)->Unit = {},
    onScreenStart: ()->Unit = {}, onScreenStop: ()->Unit = {}, onWebsiteSetup: ()->Unit = {},
    obsCrops: DesktopObsCrops = DesktopObsCrops.decode(null),
    onObsCrop: (Int, String, RelativeReadingArea?) -> Unit = { _, _, _ -> },
    onObsStart: (ObsScreenshotClient, String, RelativeReadingArea?) -> Unit = { client, _, _ -> client.close() },
    onObsSnapshot: (BufferedImage, String, RelativeReadingArea?) -> Unit = { _, _, _ -> },
    shareScreenWithObs: Boolean = false, onShareScreenWithObs: (Boolean) -> Unit = {},
    obsOutputAvailable: Boolean = false, onObsOutput: () -> Unit = {},
) {
    var selecting by remember(state.image) { mutableStateOf(false) }
    val selected = if (!screenAvailable && workflow.selectsScreenArea) ReadingWorkflow.Image else workflow
    val file = selected == ReadingWorkflow.Image
    val live = selected == ReadingWorkflow.Live || selected == ReadingWorkflow.Obs
    val working = state.busy || screenState.active || choosingScreen
    val ready = !working && modelReady && (!translate || translationIssue == null)
    val sourceOptions = remember(sources) { sources.map { LanguageOption(it, languageLabel(it)) }.sortedBy { it.label } }
    PageScaffold(modifier, bottom = 40) {
        Text("Screen translation", style = HearthType.h1, color = HearthTheme.colors.text)
        Spacer(Modifier.height(20.dp))
        ReadingWorkflowCards(selected, screenAvailable, !working, onWorkflow, onWebsiteSetup)
        Spacer(Modifier.height(22.dp))

        if (screenState.active || state.busy || choosingScreen) {
            val phase = when {
                choosingScreen -> "Select an area on your display"
                screenState.active -> screenState.phase
                else -> state.phase
            }
            Text(buildString {
                append(phase)
                screenState.sourceName?.let { append(" · ").append(it) }
                screenState.lastUpdateMs?.let { append(" · ${it} ms to result") }
                state.ocrElapsedMs?.let { append(" · ${it} ms OCR") }
            }, style = HearthType.small, color = HearthTheme.colors.muted)
            Spacer(Modifier.height(8.dp))
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                screenState.active -> {
                    HearthButton("Stop reading", onScreenStop, tone = ButtonTone.Primary)
                    HearthButton("Read now", onRefresh, enabled = !screenState.paused)
                }
                state.busy -> HearthButton("Cancel", onCancel, tone = ButtonTone.Primary)
                selected.selectsScreenArea -> {
                    HearthButton("Select screen area", onScreenStart, tone = ButtonTone.Primary, enabled = ready)
                }
                file -> {
                    HearthButton("Open image", onOpen,
                        tone = if (state.image == null) ButtonTone.Primary else ButtonTone.Secondary, enabled = !working)
                    if (state.image != null) HearthButton(
                        if (state.crop == null) "Read image" else "Read selected area", onRead,
                        tone = ButtonTone.Primary, enabled = ready,
                    )
                }
            }
        }
        if (selected.selectsScreenArea && !working) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (live) "Draw a small area around the subtitles. Clicks pass through the translation."
                else "Hearth reads after the area settles. Clicks pass through the translation.",
                style = HearthType.small, color = HearthTheme.colors.muted,
            )
        }

        Spacer(Modifier.height(16.dp))
        HearthCard(Modifier.fillMaxWidth(), padding = 18.dp) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ReadingField("Text reader") { ReaderPicker(modelId, !working, onModel) }
                ReadingField("Source language") {
                    LanguagePicker("Source", source, sourceOptions, onSource, enabled = !working && sources.size > 1)
                }
                if (translate) ReadingField("Translate to") {
                    LanguagePicker("Output", target, targets, onTarget, enabled = !working)
                }
            }
            if (live && PaddleArtifacts.desktopProfile(modelId) == null) {
                Spacer(Modifier.height(8.dp))
                Text("For English subtitles, choose the Latin reader.", style = HearthType.small, color = HearthTheme.colors.muted)
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Toggle("Translate", translate, !working, onTranslate)
                if (file && state.image != null && !screenState.active) {
                    Toggle("Original image", showOriginal, true, onOriginal)
                    HearthButton(if (selecting) "Cancel selection" else "Draw an area", { selecting = !selecting },
                        size = ButtonSize.Small, enabled = !working)
                    if (state.crop != null) HearthButton("Whole image", { onCrop(null) },
                        tone = ButtonTone.Ghost, size = ButtonSize.Small, enabled = !working)
                }
            }
            if (selected == ReadingWorkflow.Page) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Check for changes every", Modifier.align(Alignment.CenterVertically),
                        style = HearthType.small, color = HearthTheme.colors.muted)
                    listOf(1000L, 2000L, 5000L).forEach { ms ->
                        HearthButton("${ms / 1000}s", { onScreenPoll(ms) }, size = ButtonSize.Small,
                            tone = if (ms == screenPollMs) ButtonTone.Primary else ButtonTone.Secondary, enabled = !working)
                    }
                }
            }
            if (!modelReady) {
                Spacer(Modifier.height(9.dp))
                Banner(modelActivity ?: "Get the ${modelBytes / 1048576} MiB bundle for this reader.", action = {
                    if (modelActivity == null) HearthButton("Get reader", onDownload, size = ButtonSize.Small)
                })
            }
            if (translate && translationIssue != null) {
                Spacer(Modifier.height(9.dp))
                Banner(translationIssue, tone = BannerTone.Warn, action = {
                    HearthButton("Translation settings", onSetup, size = ButtonSize.Small)
                })
            }
        }
        if (selected == ReadingWorkflow.Obs) {
            Spacer(Modifier.height(14.dp))
            ObsReadingCard(ready, screenState.sourceName.takeIf { screenState.active }, obsCrops, onObsCrop, onObsStart, onObsSnapshot)
        }
        if (live) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Toggle("Send live text to OBS", shareScreenWithObs, true, onShareScreenWithObs)
                if (shareScreenWithObs) HearthButton(if (obsOutputAvailable) "Copy OBS browser link" else "Set up OBS output",
                    onObsOutput, size = ButtonSize.Small, tone = ButtonTone.Ghost)
            }
        }
        state.error?.let {
            Spacer(Modifier.height(14.dp))
            Banner(it, tone = BannerTone.Err)
        }
        if (state.image != null && !screenState.active) {
            Spacer(Modifier.height(18.dp))
            Text(state.phase + (state.ocrElapsedMs?.let { " · ${it} ms OCR" } ?: ""), color = HearthTheme.colors.muted, style = HearthType.small)
            Spacer(Modifier.height(10.dp))
            val onSelectArea: (OcrRect) -> Unit = { selecting = false; onCrop(it) }
            BoxWithConstraints {
                if (maxWidth < 900.dp) Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    PageImage(state, showOriginal, file && selecting, onSelectArea, Modifier.fillMaxWidth().height(460.dp))
                    Results(state, translate, source, onCopy, Modifier.fillMaxWidth())
                } else Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    PageImage(state, showOriginal, file && selecting, onSelectArea, Modifier.weight(1.3f).height(660.dp))
                    Results(state, translate, source, onCopy, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ReadingField(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = HearthType.small, color = HearthTheme.colors.muted)
        content()
    }
}

private val readerChoices = listOf(
    "paddle-latin" to "Latin", "paddle-arabic" to "Arabic", "paddle-cjk" to "CJK", "paddle-cyrillic" to "Cyrillic",
    MangaArtifacts.lineProfileId to "Fast manga lines", "manga-page" to "Manga bubbles",
    "manga-koharu-page" to "Koharu", "manga-koharu-clean-page" to "Koharu + cleanup",
)

@Composable
private fun ReaderPicker(modelId: String, enabled: Boolean, onModel: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        HearthButton(readerChoices.firstOrNull { it.first == modelId }?.second ?: "Choose reader",
            { expanded = true }, size = ButtonSize.Small, icon = HearthIcons.ChevronDown, iconAfter = true, enabled = enabled)
        DropdownMenu(expanded, { expanded = false }) {
            readerChoices.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name, color = if (id == modelId) HearthTheme.colors.accent else HearthTheme.colors.text) },
                    onClick = { expanded = false; onModel(id) })
            }
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange, enabled = enabled)
        Text(label, style = HearthType.small, color = HearthTheme.colors.textDim)
    }
}

@Composable
private fun Results(state: DesktopReadingState, translate: Boolean, source: String, onCopy: () -> Unit, modifier: Modifier) {
    SectionCard("Page text", modifier, detail = "${state.text.size} read · ${state.translations.size} translated",
        action = { HearthButton("Copy", onCopy, tone = ButtonTone.Ghost, size = ButtonSize.Small, enabled = state.text.isNotEmpty()) }) {
        if(state.text.isEmpty()) Text("Detected text will appear here. Draw an area for a small bubble or a crowded page.",
            style = HearthType.small, color = HearthTheme.colors.muted)
        state.text.forEachIndexed { index, item ->
            if(index > 0) { Spacer(Modifier.height(18.dp)); HorizontalDivider(color = HearthTheme.colors.border); Spacer(Modifier.height(18.dp)) }
            Text("${index + 1} · ${languageLabel(source)}", style = HearthType.micro, color = HearthTheme.colors.muted)
            Spacer(Modifier.height(8.dp))
            Text(item.text, color = HearthTheme.colors.textDim, style = HearthType.body)
            if(translate) {
                Spacer(Modifier.height(10.dp))
                Text(state.translations[item.region.bounds] ?: if(state.busy) "Translating…" else "No translation",
                    color = HearthTheme.colors.text, style = HearthType.body.copy(textDirection = TextDirection.Content))
            }
        }
    }
}

@Composable
internal fun PageImage(state: DesktopReadingState, original: Boolean, selecting: Boolean, onCrop: (OcrRect) -> Unit, modifier: Modifier) {
    val image = state.image
    val bitmap = remember(image,state.text,state.translations.keys,original) {
        if(image==null)null else if(original || state.translations.isEmpty())image.toComposeImageBitmap()
        else BufferedImage(image.width,image.height,BufferedImage.TYPE_INT_ARGB).apply {
            val pixels=image.getRGB(0,0,image.width,image.height,null,0,image.width)
            state.text.filter {state.translations.containsKey(it.region.bounds)}.forEach { item -> item.region.paint?.let {paint ->
                val patch=paint.patch
                if(patch!=null)patch.forEachPixel {x,y,color -> pixels[y*image.width+x]=color}
                else paint.mask.forEachSpan {y,x,length -> java.util.Arrays.fill(pixels,y*image.width+x,y*image.width+x+length,paint.background)}
            } }
            setRGB(0,0,image.width,image.height,pixels,0,image.width)
        }.toComposeImageBitmap()
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    val selectedCrop by rememberUpdatedState(onCrop)
    val density = LocalDensity.current
    val scale = if(image == null) 1f else min(viewport.width.toFloat()/image.width, viewport.height.toFloat()/image.height).coerceAtLeast(.001f)
    val dx = (viewport.width - (image?.width ?: 0)*scale)/2f
    val dy = (viewport.height - (image?.height ?: 0)*scale)/2f
    fun rect(a: Offset, b: Offset): OcrRect? {
        image ?: return null
        val x = floor((minOf(a.x,b.x)-dx)/scale).toInt().coerceIn(0,image.width)
        val y = floor((minOf(a.y,b.y)-dy)/scale).toInt().coerceIn(0,image.height)
        val right = ceil((maxOf(a.x,b.x)-dx)/scale).toInt().coerceIn(x,image.width)
        val bottom = ceil((maxOf(a.y,b.y)-dy)/scale).toInt().coerceIn(y,image.height)
        return OcrRect(x,y,right-x,bottom-y).takeIf {it.width >= 8 && it.height >= 8}
    }
    Box(modifier.background(HearthTheme.colors.surface, RoundedCornerShape(16.dp)).onSizeChanged { viewport = it }) {
        if(bitmap == null) Text("Open a PNG or JPEG manga page", Modifier.align(Alignment.Center),
            color = HearthTheme.colors.muted, style = HearthType.small)
        Canvas(Modifier.fillMaxSize().pointerInput(image, viewport, selecting, state.busy) {
            if(selecting && !state.busy) detectDragGestures(
                orientationLock = null,
                onDragStart = { down, _, _ -> dragStart = down.position; dragEnd = down.position },
                onDragCancel = { dragStart = null; dragEnd = null },
                onDragEnd = { up ->
                    dragStart?.let { rect(it, up.position)?.let(selectedCrop) }
                    dragStart = null; dragEnd = null
                },
                onDrag = { change, _ -> change.consume(); dragEnd = change.position },
            )
        }) {
            if(bitmap != null && image != null) drawImage(bitmap, dstOffset = IntOffset(dx.toInt(),dy.toInt()),
                dstSize = IntSize((image.width*scale).toInt(),(image.height*scale).toInt()))
            fun outline(r: OcrRect, color: Color, fill: Boolean) {
                val at = Offset(dx+r.x*scale,dy+r.y*scale); val size = Size(r.width*scale,r.height*scale)
                if(fill) drawRect(color.copy(alpha = .08f),at,size)
                drawRect(color,at,size,style = Stroke(1.5.dp.toPx()))
            }
            if(!original) state.regions.filter { !state.translations.containsKey(it.bounds) }.forEach { outline(it.bounds,Color(0xff18a99b),true) }
            state.crop?.let { outline(it,Color(0xffffbf55),false) }
            val a = dragStart; val b = dragEnd
            if(a != null && b != null) rect(a,b)?.let { outline(it,Color(0xffffbf55),true) }
        }
        if(!original) state.text.forEach { item ->
            val translated = state.translations[item.region.bounds] ?: return@forEach
            val paint=item.region.paint
            val r = paint?.layout ?: item.region.bounds
            Box(Modifier.offset { IntOffset((dx+r.x*scale).toInt(),(dy+r.y*scale).toInt()) }
                .size(with(density) {(r.width*scale).toDp()},with(density) {(r.height*scale).toDp()})
                .background(if(paint==null)Color.White else Color.Transparent,RoundedCornerShape(4.dp)).padding(3.dp), contentAlignment = Alignment.Center) {
                BasicText(translated, style = TextStyle(color = paint?.foreground?.let(::Color) ?: Color.Black,textAlign = TextAlign.Center,textDirection = TextDirection.Content),
                    autoSize = TextAutoSize.StepBased(8.sp,22.sp,1.sp), overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
