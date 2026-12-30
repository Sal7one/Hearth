package com.sal7one.hearth.bench

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.util.Locale

internal val Peach = Color(0xFFFFAD76)
internal val Seafoam = Color(0xFF79E6CE)
internal val Ink = Color(0xFF101219)
internal val Purple = Color(0xFFBEB3FF)
internal val Panel = RoundedCornerShape(24.dp)
internal val Soft = RoundedCornerShape(16.dp)
internal val colors @Composable get() = MaterialTheme.colorScheme
internal val mint @Composable get() = colors.tertiary
internal val mute @Composable get() = colors.onSurfaceVariant
internal val tile @Composable get() = colors.surfaceContainer
internal val high @Composable get() = colors.surfaceContainerHigh

private val Night = darkColorScheme(
    primary = Peach, onPrimary = Ink, secondary = Purple, tertiary = Seafoam,
    background = Color(0xFF101118), surface = Color(0xFF101118),
    onSurface = Color(0xFFF6F5FC), onBackground = Color(0xFFF6F5FC),
    onSurfaceVariant = Color(0xFFADB0C2), surfaceContainerLow = Color(0xFF181A24),
    surfaceContainer = Color(0xFF1D1F2B), surfaceContainerHigh = Color(0xFF2A2C3B),
    surfaceContainerHighest = Color(0xFF36384B), outlineVariant = Color(0xFF343644),
    error = Color(0xFFFFA09C)
)
private val Day = lightColorScheme(
    primary = Color(0xFF934214), onPrimary = Color.White,
    secondary = Color(0xFF5844AE), tertiary = Color(0xFF006857),
    background = Color(0xFFF4F4FA), surface = Color(0xFFF4F4FA),
    onSurface = Ink, onBackground = Ink, onSurfaceVariant = Color(0xFF555969),
    surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEAEAF4), surfaceContainerHighest = Color(0xFFDDDEED),
    outlineVariant = Color(0xFFD9DBE7), error = Color(0xFFAE2C30)
)

@Composable
internal fun BenchTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Night else Day, content = content)
}

internal fun speed(n: Double) = String.format(Locale.US, "%.2f×", n)
internal fun seconds(ms: Double) = String.format(Locale.US, "%.2f s", ms / 1000)
internal fun percent(n: Double) = String.format(Locale.US, "%.1f%%", n * 100)
internal fun memory(kb: Long) = if (kb <= 0L) "Unavailable" else String.format(Locale.US, "%.0f MiB", kb / 1024.0)
internal val BenchModel.speech get() = kind != Kind.TRANSLATION
// Keep the engine and quantization visible when switching between similar speech exports.
internal val BenchModel.shortLabel get() = if (kind == Kind.SPEECH) label.replace("Cohere Transcribe ", "Cohere ")
    else label.substringBefore(" Q").substringBefore(" q")
internal fun Config.title() = when (variant) {
    Variant.SHIPPED -> "Hearth reference"
    Variant.BASELINE -> "Standard CPU"
    Variant.DOTPROD -> "Dot product"
    Variant.DOTPROD_REPACK -> "Dot product · repacked"
    Variant.I8MM -> "Matrix multiply"
    Variant.I8MM_REPACK -> "Matrix multiply · repacked"
    Variant.I8MM_Q8 -> "Hearth I8MM Q8"
    Variant.OPENCL -> "OpenCL GPU"
    Variant.VULKAN -> "Vulkan GPU"
}

internal enum class IconId {
    Brand, Grid, Layers, Bars, Device, Arrow, Go, Next, Back, Wave, Text, Play,
    Close, Check, Info, Share, Search, Alert, Stop, Download, Cpu, Bolt, Sliders, Clock, Snow
}

/** A single optical size for navigation, status, actions and the Bench mark. */
@Composable
internal fun Glyph(id: IconId, tint: Color = LocalContentColor.current, size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        val scale = this.size.width / 24f
        scale(scale, scale, Offset.Zero) {
            val stroke = Stroke(1.85f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(x: Number, y: Number, a: Number, b: Number, width: Float = 1.85f) {
                drawLine(tint, Offset(x.toFloat(), y.toFloat()), Offset(a.toFloat(), b.toFloat()), width, StrokeCap.Round)
            }
            fun dot(x: Float, y: Float, r: Float) = drawCircle(tint, r, Offset(x,y))
            fun square(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Boolean = false) {
                drawRoundRect(tint, Offset(x,y), Size(w,h), androidx.compose.ui.geometry.CornerRadius(r,r),
                    style = if (fill) Fill else stroke)
            }
            fun path(vararg pts: Int, fill: Boolean = false) {
                val p = Path().apply {
                    moveTo(pts[0].toFloat(), pts[1].toFloat())
                    for (i in 2 until pts.size step 2) lineTo(pts[i].toFloat(), pts[i+1].toFloat())
                    if (fill) close()
                }
                drawPath(p,tint,style = if (fill) Fill else stroke)
            }
            when(id) {
                IconId.Brand -> {
                    line(2,11,2,15,3.2f); line(7,7,7,18,3.2f); line(12,3,12,21,3.2f)
                    line(17,9,17,18,3.2f); line(22,11,22,15,3.2f)
                    drawCircle(Seafoam, 1.68f, Offset(17f,3.8f))
                }
                IconId.Grid -> for(x in listOf(3f,13.5f)) for(y in listOf(3f,13.5f)) square(x,y,7.5f,7.5f,2.1f)
                IconId.Layers -> { path(2,7,12,2,22,7,12,12,2,7); path(2,12,12,17,22,12); path(2,17,12,22,22,17) }
                IconId.Bars -> { line(4,13,4,20,3.4f); line(12,4,12,20,3.4f); line(20,9,20,20,3.4f) }
                IconId.Device -> { square(5.5f,2f,13f,20f,3f); line(10,19,14,19) }
                IconId.Arrow -> { line(5,19,19,5); path(7,5,19,5,19,17) }
                IconId.Go -> { line(3,12,21,12); path(14,5,21,12,14,19) }
                IconId.Next -> path(9,5,16,12,9,19)
                IconId.Back -> { line(3,12,21,12); path(10,5,3,12,10,19) }
                IconId.Wave -> { line(3,10,3,14); line(7.5,5,7.5,19); line(12,2,12,22); line(16.5,7,16.5,17); line(21,10,21,14) }
                IconId.Text -> { line(2,5,14,5); line(8,2,8,5); path(12,5,10,10,7,14,3,17); path(5,9,8,13,11,15); path(12,22,17,10,22,22); line(14,18,20,18) }
                IconId.Play -> path(6,3,21,12,6,21,fill=true)
                IconId.Close -> { line(5,5,19,19); line(19,5,5,19) }
                IconId.Check -> path(4,12,9,17,20,6)
                IconId.Info -> { drawCircle(tint,9.3f,Offset(12f,12f),style=stroke); dot(12f,7.7f,1.2f); line(12,12,12,16.5) }
                IconId.Share -> {
                    line(6,11,17,5); line(6,13,17,19)
                    dot(5f,12f,3f); dot(18.4f,5f,3f); dot(18.4f,19f,3f)
                }
                IconId.Search -> { drawCircle(tint,7.2f,Offset(10f,10f),style=stroke); line(15.5,15.5,21,21) }
                IconId.Alert -> { path(12,3,22,21,2,21,12,3); line(12,10,12,14); dot(12f,17.5f,1f) }
                IconId.Stop -> square(5f,5f,14f,14f,3f,true)
                IconId.Download -> { line(12,3,12,16); path(6,10,12,16,18,10); path(3,17,3,21,21,21,21,17) }
                IconId.Cpu -> {
                    square(5f,5f,14f,14f,2.5f); square(9f,9f,6f,6f,1f)
                    for(i in 8..16 step 4) { line(i,2,i,5); line(i,19,i,22); line(2,i,5,i); line(19,i,22,i) }
                }
                IconId.Bolt -> path(14,2,4,14,11,14,10,22,20,9,13,9,14,2)
                IconId.Sliders -> { line(3,7,21,7); line(3,17,21,17); dot(8f,7f,3f); dot(16f,17f,3f) }
                IconId.Clock -> { drawCircle(tint,9.4f,Offset(12f,12f),style=stroke); path(12,6,12,12,16,14) }
                IconId.Snow -> { line(12,2,12,22); line(3,7,21,17); line(3,17,21,7); path(9,4,12,7,15,4); path(9,20,12,17,15,20) }
            }
        }
    }
}

@Composable
internal fun CircleAction(icon: IconId, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).background(tile, CircleShape), contentAlignment = Alignment.Center) {
            Glyph(icon, colors.onSurface, 20.dp)
        }
    }
}

@Composable
internal fun Symbol(icon: IconId, tint: Color, dimension: Dp = 42.dp) {
    Box(Modifier.size(dimension).background(tint.copy(alpha = 0.12f), RoundedCornerShape(13.dp)),
        contentAlignment = Alignment.Center) { Glyph(icon, tint, dimension * 0.52f) }
}

@Composable
internal fun Headline(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 26.sp, letterSpacing = (-0.55).sp)
}

@Composable
internal fun PrimaryAction(label: String, icon: IconId, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled, shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Peach, contentColor = Ink),
        contentPadding = PaddingValues(vertical = 14.dp, horizontal = 18.dp)) {
        Glyph(icon, size = 19.dp)
        Spacer(Modifier.width(9.dp))
        Text(label, fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun LineTitle(title: String, sub: String?, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp)
        if (sub != null) Text(sub, color = mute, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
