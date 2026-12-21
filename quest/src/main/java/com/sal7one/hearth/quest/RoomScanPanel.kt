package com.sal7one.hearth.quest

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meta.spatial.mruk.MRUKLabel
import kotlin.math.min

@Composable internal fun RoomScanPanel(state: RoomScanState, onScan: (Boolean) -> Unit) {
    val plan = state.plan
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Box(Modifier.weight(1f).fillMaxHeight().glass(30), contentAlignment = Alignment.Center) {
            if (plan != null) {
                FloorPlan(plan)
            } else {
                RoomIllustration()
                if (state.busy) ScanSweep()
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceEvenly) {
            Text(if (plan == null) "Map your room" else state.message, color = White, fontWeight = FontWeight.SemiBold,
                fontSize = 29.sp, lineHeight = 34.sp)
            if (plan == null) {
                Text(state.message, color = BlueGrey, fontSize = 20.sp, lineHeight = 26.sp)
            } else {
                val walls = plan.surfaces.count { it.label in wallLabels }
                val items = plan.surfaces.mapNotNull { furnitureLabels[it.label] }
                Bar {
                    Legend(Mint, "$walls ${if (walls == 1) "wall" else "walls"}")
                    Legend(Apricot, "${items.size} ${if (items.size == 1) "object" else "objects"}")
                    Legend(White, "You")
                }
                Text(items.distinct().joinToString("  ·  ").ifEmpty { "No furniture in the saved map" },
                    color = BlueGrey, fontSize = 18.sp, lineHeight = 23.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Bar {
                Icon(Icons.Rounded.Info, null, modifier = Modifier.size(20.dp), tint = Apricot)
                Tag("Scan room clears placed speakers.", Apricot)
            }
            Bar {
                Action("Load room", Icons.Rounded.Refresh, selected = plan == null, enabled = !state.busy) { onScan(false) }
                Action("Scan room", Icons.Rounded.CenterFocusStrong, selected = plan != null, enabled = !state.busy) { onScan(true) }
            }
        }
    }
}

@Composable private fun RowScope.Legend(color: Color, label: String) {
    Box(Modifier.size(12.dp).background(color, CircleShape))
    Tag(label, color)
    Spacer(Modifier.width(4.dp))
}

/** An illustrated setup icon, kept separate from the measured floor plan. */
@Composable private fun RoomIllustration() {
    Canvas(Modifier.fillMaxSize()) {
        val unit = min(size.width / 440f, size.height / 284f)
        val origin = center - Offset(220f, 142f) * unit
        drawCircle(Brush.radialGradient(listOf(Color(0x3849E2EE), Color.Transparent), center, 220f * unit),
            radius = 220f * unit)
        withTransform({
            translate(origin.x, origin.y)
            scale(unit, unit, Offset.Zero)
        }) { drawRoomIcon() }
    }
}

private fun DrawScope.drawRoomIcon() {
    val cyan = Color(0xFF72DEFF)
    val glow = Color(0xFFC8FFF0)
    fun p(x: Float, z: Float, height: Float = 0f): Offset {
        val depth = x + z
        val lens = 1f + .009f * (depth - 6)
        return Offset(220f + (x - z) * 28f * lens, 120f + (depth * 11f - height * 26f) * lens)
    }
    fun line(a: Offset, b: Offset, color: Color = Mint, width: Float = 1.5f) {
        drawLine(color, a, b, width, cap = StrokeCap.Round)
    }
    fun facet(a: Offset, b: Offset, c: Offset, d: Offset, edge: Color, top: Color, base: Color) {
        val path = Path().apply {
            moveTo(a.x, a.y)
            lineTo(b.x, b.y)
            lineTo(c.x, c.y)
            lineTo(d.x, d.y)
            close()
        }
        drawPath(path, Brush.linearGradient(listOf(top, base), a, c))
        drawPath(path, edge, style = Stroke(1.4f))
    }
    fun node(at: Offset) {
        drawCircle(Brush.radialGradient(listOf(Mint.copy(.6f), Color.Transparent), at, 15f), 15f, at)
        drawCircle(Mint.copy(.5f), 6f, at, style = Stroke(1f))
        drawCircle(White, 2.7f, at)
    }

    // Corner marks and faint lattice behind the cutaway.
    for (i in 0..16) for (j in 0..10) drawCircle(cyan.copy(.18f), .9f, Offset(28f + i * 24f, 22f + j * 24f))
    for (x in listOf(-1f, 1f)) for (y in listOf(-1f, 1f)) {
        val corner = Offset(220f + 190f*x, 142f + 114f*y)
        line(corner, corner - Offset(x * 20f, 0f), Mint.copy(.72f), 2f)
        line(corner, corner - Offset(0f, y * 20f), Mint.copy(.72f), 2f)
    }
    val rear = p(0f, 0f)
    val left = p(0f, 6f)
    val right = p(6f, 0f)
    val front = p(6f, 6f)
    val lift = Offset(0f, 7f)
    facet(left, front, front + lift, left + lift, Mint.copy(.5f), Mint.copy(.4f), Ink)
    facet(right, front, front + lift, right + lift, cyan.copy(.5f), cyan.copy(.4f), Ink)
    facet(rear, right, front, left, Mint, Color(0xD51A545E), Color(0xD5152F49))
    for (i in 1..5) {
        val f = i.toFloat()
        line(p(f, 0f), p(f, 6f), cyan.copy(.27f), .9f)
        line(p(0f, f), p(6f, f), cyan.copy(.27f), .9f)
    }
    val peak = p(0f, 0f, 4f)
    val west = p(0f, 6f, 4f)
    val east = p(6f, 0f, 4f)
    facet(west, peak, rear, left, Mint, Mint.copy(.25f), Mint.copy(.05f))
    facet(peak, east, right, rear, cyan, cyan.copy(.15f), cyan.copy(.04f))
    line(west, peak, glow, 2f)
    line(peak, east, glow, 2f)
    // Recessed door with jamb and handle, then a two-pane window.
    facet(p(0f, 5f, 3.1f), p(0f, 3.15f, 3.1f), p(0f, 3.15f), p(0f, 5f), Mint, Ink.copy(.86f), Color(0xCD2A6F74))
    line(p(0f, 4.84f), p(0f, 4.84f, 2.88f), cyan.copy(.6f))
    line(p(0f, 4.84f, 2.88f), p(0f, 3.17f, 2.88f), cyan.copy(.6f))
    drawCircle(Apricot, 2.4f, p(0f, 3.5f, 1.35f))
    facet(p(1.05f, 0f, 3.12f), p(4.8f, 0f, 3.12f), p(4.8f, 0f, 1.49f), p(1.05f, 0f, 1.49f),
        cyan, cyan.copy(.34f), Ink.copy(.72f))
    line(p(2.92f, 0f, 3.12f), p(2.92f, 0f, 1.49f), cyan)
    for (x in listOf(1.55f, 1.84f, 3.6f)) line(p(x, 0f, 1.95f), p(x + .55f, 0f, 2.87f), glow.copy(.42f))

    fun slab(x: Float, z: Float, w: Float, d: Float, h: Float, tint: Color) {
        for (u in listOf(x + .12f, x + w - .12f)) for (v in listOf(z + .12f, z + d - .12f)) {
            line(p(u,v), p(u,v,h), Ink.copy(.92f), 4.5f)
            line(p(u,v), p(u,v,h), tint.copy(.95f), 1.8f)
        }
        val a = p(x, z, h)
        val b = p(x+w, z, h)
        val c = p(x+w, z+d, h)
        val e = p(x, z+d, h)
        val lip = Offset(0f, 4f)
        facet(e, c, c + lip, e + lip, tint.copy(.75f), tint.copy(.75f), Ink)
        facet(b, c, c + lip, b + lip, tint.copy(.75f), Ink, tint.copy(.48f))
        facet(a, b, c, e, tint, Color(0xFF19334A), tint.copy(.84f))
    }
    slab(1.38f, 1.68f, 3.05f, 1.72f, 1.51f, Mint)
    // Chair with a raised glass back and a glowing mug on the tabletop.
    slab(3.61f, 3.8f, 1.05f, 1.02f, .87f, Apricot)
    facet(p(3.61f, 4.82f, 2f), p(4.66f, 4.82f, 2f), p(4.66f, 4.82f, .87f), p(3.61f, 4.82f, .87f),
        Apricot, Apricot.copy(.67f), Ink.copy(.91f))
    val cup = p(2.18f, 2.58f, 1.58f)
    drawCircle(Apricot, 4f, cup + Offset(7f, -5f), style = Stroke(2f))
    line(cup, cup - Offset(0f, 9f), Apricot, 12f)
    drawOval(Ink, cup - Offset(5f, 11f), Size(10f, 4f))
    for (at in listOf(west, peak, east, left, front, right)) node(at)
}

/** Only the overlay invalidates each frame, and only during a request. */
@Composable private fun ScanSweep() {
    val progress = rememberInfiniteTransition(label = "Room scan").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2350, easing = LinearEasing)), label = "Scanner height",
    )
    Canvas(Modifier.fillMaxSize().progressSemantics()) {
        val band = size.height * .31f
        val y = (size.height + band) * progress.value
        val aqua = Color(0xFF83FDFD)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, aqua.copy(.08f), aqua.copy(.48f)), y - band, y),
            topLeft = Offset(0f, y - band), size = Size(size.width, band))
        drawLine(aqua, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
    }
}

/** World +Z is up in the map. Viewer direction shares the same projection as room anchors. */
@Composable private fun FloorPlan(plan: RoomPlan) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Room map and your position" }) {
        val points = plan.surfaces.flatMap { it.points } + plan.viewer
        val left = points.minOf { it.x }
        val right = points.maxOf { it.x }
        val bottom = points.minOf { it.z }
        val top = points.maxOf { it.z }
        val inset = 26.dp.toPx()
        val metres = min((size.width - inset * 2) / (right - left).coerceAtLeast(.25f),
            (size.height - inset * 2) / (top - bottom).coerceAtLeast(.25f))
        if (!metres.isFinite() || metres <= 0) return@Canvas
        fun at(p: MapPoint) = center + Offset(p.x - (left + right) / 2f, (top + bottom) / 2f - p.z) * metres
        val step = (metres / 2).coerceAtLeast(15.dp.toPx())
        val grid = BlueGrey.copy(.09f)
        for (i in 0..(size.width / step).toInt()) {
            drawLine(grid, Offset(i * step, 0f), Offset(i * step, size.height), 1.dp.toPx())
        }
        for (i in 0..(size.height / step).toInt()) {
            drawLine(grid, Offset(0f, i * step), Offset(size.width, i * step), 1.dp.toPx())
        }
        fun polygon(surface: RoomSurface): Path = Path().apply {
            surface.points.forEachIndexed { index, point ->
                val p = at(point)
                if (index == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
            close()
        }
        for (surface in plan.surfaces) {
            if (surface.label != MRUKLabel.FLOOR) continue
            val path = polygon(surface)
            drawPath(path, Mint.copy(.11f))
            drawPath(path, Mint.copy(.55f), style = Stroke(1.5.dp.toPx()))
        }
        for (surface in plan.surfaces) {
            val wall = surface.label in wallLabels
            if (!wall && surface.label !in furnitureLabels) continue
            val tint = if (wall) Mint else Apricot
            val path = polygon(surface)
            if (wall) {
                drawPath(path, tint.copy(.09f), style = Stroke(10.dp.toPx()))
                drawPath(path, tint.copy(.16f), style = Stroke(6.dp.toPx()))
            } else drawPath(path, Brush.linearGradient(listOf(tint.copy(.40f), tint.copy(.16f))))
            drawPath(path, tint, style = Stroke((if (wall) 3 else 2).dp.toPx(), cap = StrokeCap.Round))
            if (wall) drawPath(path, White.copy(.72f), style = Stroke(1.dp.toPx()))
        }
        val you = at(plan.viewer)
        val dir = plan.heading
        if (dir != null) {
            val forward = Offset(dir.x, -dir.z)
            val tangent = Offset(-forward.y, forward.x)
            val radius = 54.dp.toPx()
            val a = you + (forward - tangent * .52f) * radius
            val b = you + (forward + tangent * .52f) * radius
            val cone = Path().apply {
                moveTo(you.x, you.y)
                lineTo(a.x, a.y)
                lineTo(b.x, b.y)
                close()
            }
            drawPath(cone, Brush.radialGradient(listOf(White.copy(.65f), Color.Transparent), you, radius))
            drawLine(White, you, you + forward * 15.dp.toPx(), 3.dp.toPx(), cap = StrokeCap.Round)
        }
        drawCircle(Brush.radialGradient(listOf(Mint.copy(.62f), Color.Transparent), you, 22.dp.toPx()), 22.dp.toPx(), you)
        drawCircle(White.copy(.40f), 14.dp.toPx(), you, style = Stroke(1.dp.toPx()))
        drawCircle(Ink, 9.dp.toPx(), you)
        drawCircle(White, 6.dp.toPx(), you)
    }
}
