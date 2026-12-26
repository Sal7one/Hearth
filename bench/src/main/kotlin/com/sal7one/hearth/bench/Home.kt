package com.sal7one.hearth.bench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import kotlin.math.sin

internal fun RunMode.description() = when (this) {
    RunMode.QUICK -> "Compare the standard build with one CPU option where available."
    RunMode.CPU -> "Try compatible CPU builds and thread counts."
    RunMode.FULL -> "Run the CPU tests and supported GPU options."
}

internal fun modelCount(count: Int) = if (count == 1) "1 model" else "$count models"

@Composable
internal fun Home(
    state: UiState, scores: List<Score>, selected: List<BenchModel>, bytes: Long,
    mode: RunMode, chooseMode: (RunMode) -> Unit, onDevice: () -> Unit, onGuide: () -> Unit,
    onModels: () -> Unit, onResults: () -> Unit, onDetails: (String) -> Unit, onRun: () -> Unit,
) {
    val best = scores.filter { (it.insight.recommended?.speedUp ?: 0.0) > 1.0 }
        .maxByOrNull { it.insight.recommended!!.speedUp!! }
    val testCount = selected.sumOf { it.planFor(mode, Device.features).size } * 2
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(IconId.Brand, colors.primary, 28.dp)
            Spacer(Modifier.width(10.dp))
            Headline("Hearth Bench", Modifier.weight(1f))
            CircleAction(IconId.Device, "Device details", onClick = onDevice)
        }
        Spotlight(best, scores.size, if (best == null) onResults else { { onDetails(best.model.id) } })
        if (Device.emulator) Body("Emulator timings are for testing only.", Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Headline("New benchmark", Modifier.weight(1f))
            TextButton(onClick = onGuide) {
                Glyph(IconId.Info, size = 16.dp)
                Spacer(Modifier.width(6.dp))
                Text("Guide")
            }
        }
        Row(Modifier.fillMaxWidth().clip(Soft).background(tile).clickable(role = Role.Button, onClick = onModels)
            .padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Symbol(IconId.Layers, colors.secondary)
            val labels = selected.joinToString("  ·  ") { it.shortLabel }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (selected.isEmpty()) "Choose models" else "${modelCount(selected.size)} selected",
                    fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp)
                Text(labels.ifEmpty { "Speech or translation" }, color = mute, fontSize = 13.sp, lineHeight = 18.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Glyph(IconId.Next, mute, 19.dp)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().clip(Soft).background(tile).selectableGroup().padding(4.dp)) {
            RunMode.entries.forEach { choice ->
                val active = choice == mode
                val color = if (active) colors.onSurface else mute
                Row(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(if (active) high else Color.Transparent)
                    .selectable(active, role = Role.RadioButton, onClick = { chooseMode(choice) })
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    if (active) {
                        Glyph(when (choice) {
                            RunMode.QUICK -> IconId.Bolt
                            RunMode.CPU -> IconId.Cpu
                            RunMode.FULL -> IconId.Sliders
                        }, colors.primary, 17.dp)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(choice.title, fontSize = 15.sp, color = color, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val hint = when {
            selected.isEmpty() -> "Select models to see the test plan."
            bytes > 0L -> "Up to ${ModelStore.size(bytes)} to download  ·  $testCount runs"
            mode == RunMode.FULL -> "CPU + available GPU tests  ·  $testCount runs"
            mode == RunMode.CPU -> "CPU builds and threads  ·  $testCount runs"
            else -> "CPU only  ·  2 passes  ·  $testCount runs total"
        }
        Text(hint, Modifier.padding(vertical = 10.dp, horizontal = 2.dp), color = mute, fontSize = 14.sp, lineHeight = 19.sp)
        PrimaryAction(when {
            selected.isEmpty() -> "Choose models"
            bytes > 0L -> "Review download"
            mode == RunMode.QUICK -> "Run quick test"
            mode == RunMode.CPU -> "Run CPU test"
            else -> "Review full test"
        }, when {
            selected.isEmpty() -> IconId.Layers
            bytes > 0L -> IconId.Download
            else -> IconId.Play
        }, onClick = onRun)
        if (scores.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Headline("Saved results", Modifier.weight(1f))
                TextButton(onClick = onResults) {
                    Text("See all")
                    Spacer(Modifier.width(5.dp))
                    Glyph(IconId.Go, size = 17.dp)
                }
            }
            scores.take(2).forEach { score ->
                Row(Modifier.fillMaxWidth().clip(Soft).clickable { onDetails(score.model.id) }.padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
                    ModelMark(score.model, 36)
                    Text(score.model.shortLabel, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                    Text(score.badge, fontSize = 16.sp, color = if (score.hasGain) mint else mute, fontWeight = FontWeight.Bold)
                    Glyph(IconId.Next, mute, 16.dp)
                }
            }
        } else Body("Tests use bundled samples. You won’t need a microphone or a network once the models are installed.",
            Modifier.padding(top = 20.dp))
        Spacer(Modifier.height(5.dp))
    }
}

@Composable
internal fun ModelMark(model: BenchModel, size: Int = 42) {
    val tint = when (model.kind) {
        Kind.TRANSLATION -> colors.primary
        Kind.WHISPER -> colors.secondary
        Kind.SPEECH, Kind.VOSK -> mint
    }
    Symbol(if (model.speech) IconId.Wave else IconId.Text, tint, size.dp)
}

@Composable
private fun Spotlight(best: Score?, count: Int, open: () -> Unit) {
    val row = best?.insight?.recommended
    val start = best?.insight?.baseline?.totalMs
    val measured = row?.speedUp != null && row.totalMs != null && start != null
    Box(Modifier.fillMaxWidth().heightIn(min = 168.dp).clip(Panel).ribbon()
        .border(1.dp, Color.White.copy(alpha = 0.11f), Panel).then(
            if (count == 0) Modifier else Modifier.clickable(role = Role.Button, onClick = open)
        )) {
        Column(Modifier.padding(21.dp, 16.dp)) {
            Text(when {
                measured -> "BEST SPEEDUP"
                count > 0 -> "SAVED RESULTS"
                else -> "ON-DEVICE TESTS"
            }, color = Seafoam, fontSize = 11.sp, letterSpacing = 1.55.sp, fontWeight = FontWeight.Bold, lineHeight = 17.sp)
            if (measured) {
                Text(speed(row!!.speedUp!!), Modifier.padding(top = 4.dp, bottom = 6.dp),
                    color = Color.White, fontSize = 56.sp, lineHeight = 64.sp, fontWeight = FontWeight.Bold, letterSpacing = (-2.8).sp)
                Text(best.model.shortLabel, Modifier.fillMaxWidth(0.76f), color = Color.White, fontSize = 16.sp,
                    lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("${seconds(start!!)}   →   ${seconds(row.totalMs!!)}", Modifier.padding(top = 3.dp),
                    color = Color(0xFFCDCDE3), fontSize = 14.sp, lineHeight = 19.sp)
            } else {
                Text(if (count > 0) modelCount(count) else "Ready to test", Modifier.padding(top = 14.dp, bottom = 8.dp),
                    color = Color.White, fontSize = 30.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
                Text(if (count > 0) "See timings, accuracy and test details." else "Find the fastest settings for your phone.",
                    Modifier.fillMaxWidth(0.66f), color = Color(0xFFE1DFF4), fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
        if (count > 0) Box(Modifier.align(Alignment.TopEnd).padding(14.dp).size(34.dp)
            .background(Ink.copy(alpha = 0.52f), CircleShape), contentAlignment = Alignment.Center) {
            Glyph(IconId.Arrow, Color.White, 18.dp)
        }
    }
}

/** A static, cached bundle of Bézier curves. No frame loop runs alongside inference. */
private fun Modifier.ribbon() = drawWithCache {
    val w = size.width
    val h = size.height
    val base = Brush.linearGradient(listOf(Color(0xFF26253D), Color(0xFF211F40), Color(0xFF393166)))
    val glow = Brush.radialGradient(listOf(Color(0x807F61FF), Color.Transparent), Offset(w * .81f, h * .55f), w * .46f)
    val veil = Brush.horizontalGradient(0f to Color(0xFF232338), .36f to Color(0xE623233D), .73f to Color.Transparent)
    val front = Brush.linearGradient(listOf(Purple, Color(0xFFBB8BFF), Color(0xFFFF8C99), Color(0xFFFFD290)),
        Offset(w * .57f, h * .92f), Offset(w * .87f, h * .27f))
    val back = Brush.horizontalGradient(listOf(Purple, Color(0xFF9172FF), Color(0xFF5DC9F9), Seafoam), w * .42f, w)
    val strands = List(84) { i ->
        val t = (i % 42) / 41f
        Path().apply {
            if (i < 42) {
                moveTo(w * .29f, h * (.32f + .32f * t))
                cubicTo(w * .6f, h * (.1f + .22f * t), w * .65f, h * (1.38f - .76f * t), w * .88f, h * (.64f - .13f * t))
                cubicTo(w * .99f, h * (.24f + .12f * t), w * 1.06f, h * (.42f * t), w * 1.13f, h * .41f)
            } else {
                moveTo(w * .25f, h * (.63f + .45f * t))
                cubicTo(w * .53f, h * (.92f + .18f * t), w * .58f, h * (.44f - .34f * t), w * .74f, h * (.33f + .22f * t))
                cubicTo(w * (.87f + .05f * t), h * (.24f + .8f * t), w * .87f, h * (1.27f - .6f * t), w * 1.12f, h * (.57f + .26f * t))
            }
        }
    }
    val fine = Stroke(width = .72.dp.toPx())
    onDrawBehind {
        drawRect(base)
        drawRect(glow)
        repeat(60) { i ->
            val x = ((i * 37) % 61) / 61f
            val y = ((i * 19) % 59) / 59f
            drawCircle(Color.White.copy(alpha = .23f), if (i % 3 == 0) 1.dp.toPx() else .52.dp.toPx(), Offset(x * w, y * h))
        }
        strands.forEachIndexed { i, path ->
            val alpha = (.86f - .53f * sin((i % 42) / 41f * 3.14f)) * if (i < 42) .82f else 1f
            drawPath(path, if (i < 42) back else front, alpha = alpha, style = fine)
        }
        drawRect(veil)
    }
}
