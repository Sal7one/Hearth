package com.sal7one.hearth.quest

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val Lilac = Color(0xFFBFB2FC)

@Composable internal fun SizeSettings(desk: QuestDesk) {
    val sizes = desk.sizes
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Bar {
            Icon(Icons.Rounded.AspectRatio, null, tint = Mint, modifier = Modifier.size(33.dp))
            Text("Panel sizes", color = White, fontSize = 29.sp, fontWeight = FontWeight.SemiBold)
            Space()
            Action("Reset sizes", Icons.Rounded.RestartAlt, enabled = sizes != PanelSizes()) { desk.resize(PanelSizes()) }
            Action("Done", Icons.Rounded.Check, selected = true) { desk.show(Overlay.Settings) }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(30.dp)) {
            SizePreview(sizes)
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceEvenly) {
                SizeSelector(PanelKind.Desk, sizes.desk, Mint) { desk.resize(sizes.copy(desk = it)) }
                SizeSelector(PanelKind.Word, sizes.word, Apricot) { desk.resize(sizes.copy(word = it)) }
                SizeSelector(PanelKind.Face, sizes.face, Lilac) { desk.resize(sizes.copy(face = it)) }
            }
        }
    }
}

@Composable private fun SizeSelector(kind: PanelKind, size: PanelSize, tint: Color, choose: (PanelSize) -> Unit) {
    fun cm(metres: Float) = (metres * size.factor * 100).roundToInt()
    Bar {
        Box(Modifier.size(6.dp, 46.dp).background(tint, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(kind.title, fontSize = 22.sp, color = White, fontWeight = FontWeight.Medium)
            Tag("${cm(kind.width)} × ${cm(kind.height)} cm")
        }
        Row(Modifier.clip(CircleShape).background(Soft).selectableGroup().padding(4.dp)) {
            for (option in PanelSize.entries) {
                val selected = option == size
                val percentage = "${option.percent}%"
                Box(Modifier.size(110.dp, 56.dp).clip(CircleShape)
                    .background(if (selected) tint else Color.Transparent)
                    .semantics { contentDescription = "${kind.title} $percentage" }
                    .selectable(selected, role = Role.RadioButton) { choose(option) },
                    contentAlignment = Alignment.Center) {
                    Text(percentage, color = if (selected) Ink else White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Same metre scale for all three miniatures. No camera access or room data is needed. */
@Composable private fun SizePreview(sizes: PanelSizes) {
    val main by animateFloatAsState(sizes.desk.factor, tween(180), label = "Main panel")
    val label by animateFloatAsState(sizes.word.factor, tween(180), label = "Room label")
    val face by animateFloatAsState(sizes.face.factor, tween(180), label = "Face subtitle")
    Canvas(Modifier.width(334.dp).fillMaxHeight().clip(RoundedCornerShape(28.dp))
        .background(Brush.verticalGradient(listOf(Soft, Ink)))) {
        val unit = size.width * .54f
        val horizon = size.height * .66f
        for (i in -6..6) {
            drawLine(Edge.copy(.6f), Offset(center.x + i * 19, horizon), Offset(center.x + i * 61, size.height))
        }
        repeat(6) { i ->
            val y = horizon + i * i * size.height * .015f
            drawLine(Edge.copy(.55f), Offset(0f, y), Offset(size.width, y))
        }
        fun panel(kind: PanelKind, factor: Float, tint: Color, x: Float, y: Float, rotation: Float) {
            val c = Offset(size.width * x, size.height * y)
            val span = Size(unit * factor * kind.width, unit * factor * kind.height)
            val h = span.height
            val w = span.width
            val top = c - Offset(w / 2, h / 2)
            val radius = CornerRadius(h * .13f)
            rotate(rotation, c) {
                drawRoundRect(tint.copy(.35f), top + Offset(-2f, 4f), span, radius)
                drawRoundRect(Ink, top, span, radius)
                drawRoundRect(tint.copy(.12f), top, span, radius)
                drawRoundRect(tint, top, span, radius, style = Stroke(1.6.dp.toPx()))
                fun bar(a: Float, b: Float, v: Float, color: Color, thickness: Float) {
                    drawLine(color, top + Offset(a*w, v*h), top + Offset(b*w, v*h), h*thickness, StrokeCap.Round)
                }
                when (kind) {
                    PanelKind.Desk -> {
                        bar(.10f, .27f, .16f, tint, .065f)
                        bar(.35f, .69f, .16f, Edge, .05f)
                        drawCircle(tint, h*.04f, top + Offset(w*.90f, h*.16f))
                        drawRoundRect(tint.copy(.22f), top + Offset(.08f*w, h*.31f), Size(.42f*w, h*.56f), radius)
                        drawCircle(tint, .097f*h, top + Offset(.29f*w, .54f*h))
                        bar(.23f, .35f, .74f, tint, .04f)
                        repeat(3) { bar(.61f, .86f, .39f + it*.20f, if (it == 1) tint else Edge, .108f) }
                    }
                    PanelKind.Word -> {
                        bar(.3f, .7f, .37f, White, .10f)
                        bar(.2f, .8f, .65f, tint, .11f)
                    }
                    PanelKind.Face -> {
                        drawCircle(tint, .21f*h, top + Offset(.15f*w, .5f*h))
                        bar(.3f, .85f, .39f, White, .10f)
                        bar(.3f, .72f, .67f, tint, .10f)
                    }
                }
            }
        }
        panel(PanelKind.Desk, main, Mint, .43f, .50f, -6f)
        panel(PanelKind.Face, face, Lilac, .72f, .17f, 6f)
        panel(PanelKind.Word, label, Apricot, .72f, .78f, 6f)
    }
}
