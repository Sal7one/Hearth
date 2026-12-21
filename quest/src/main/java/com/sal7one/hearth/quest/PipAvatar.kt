package com.sal7one.hearth.quest

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Pip's mouth follows playback activity. A resting portrait needs no animation clock. */
@Composable internal fun PipAvatar(speaking: Boolean, listening: Boolean, thinking: Boolean, happy: Boolean) {
    val wave = if (speaking || listening || thinking) {
        rememberInfiniteTransition(label = "Pip").animateFloat(0f, 1f,
            infiniteRepeatable(tween(if (speaking) 165 else 420), RepeatMode.Reverse), label = "Voice")
    } else null
    val ink = Color(0xFF17253A)
    val cream = Color(0xFFFFEFCD)
    val mint = Color(0xFF94EFDC)
    val peach = Color(0xFFFFBF90)
    Canvas(Modifier.size(200.dp, 180.dp).semantics { contentDescription = "Pip the fox" }) {
        val lift = wave?.value ?: 0f
        scale(size.width / 200f, size.height / 180f, Offset.Zero) {
            drawCircle(Color(0xFF1B424D), 77f, Offset(100f, 90f))
            drawCircle(mint.copy(alpha = .25f + lift * .45f), 77f + lift * 6f, Offset(100f, 90f), style = Stroke(2f))
            fun star(x: Float, y: Float, radius: Float) {
                drawPath(Path().apply {
                    moveTo(x, y - radius)
                    for (sign in listOf(1f, -1f)) {
                        quadraticTo(x, y, x + radius * sign, y)
                        quadraticTo(x, y, x, y + radius * sign)
                    }
                }, if (happy) Color(0xFFFFD45F) else mint)
            }
            star(17f, 69f, 10f)
            star(175f, 138f, if (happy) 18f else 11f)
            star(187f, 120f, 6f)
            // Two folded ends of the neckerchief sit behind the chin.
            drawOval(Color(0xFF3CC1B1), Offset(51f, 120f), Size(98f, 49f))
            drawOval(mint, Offset(57f, 121f), Size(85f, 40f))
            drawCircle(ink, 10f, Offset(100f, 159f))
            drawCircle(Color(0xFFFFCC66), 6f, Offset(100f, 159f))
            rotate(if (listening) -9f else if (happy) 5f else lift * 2f, Offset(100f, 98f)) {
                for (side in listOf(1f, -1f)) scale(side, 1f, Offset(100f, 90f)) {
                    drawPath(Path().apply {
                        moveTo(40f, 87f)
                        quadraticTo(22f, 11f, 37f, 10f)
                        quadraticTo(53f, 8f, 92f, 51f)
                        close()
                    }, peach)
                    drawPath(Path().apply {
                        moveTo(47f, 70f)
                        quadraticTo(37f, 29f, 43f, 25f)
                        lineTo(77f, 53f)
                        close()
                    }, Color(0xFFB45453))
                }
                drawPath(Path().apply {
                    moveTo(26f, 103f)
                    cubicTo(36f, 51f, 67f, 43f, 89f, 39f)
                    lineTo(80f, 28f)
                    quadraticTo(99f, 29f, 109f, 38f)
                    lineTo(111f, 29f)
                    cubicTo(155f, 44f, 163f, 69f, 174f, 103f)
                    quadraticTo(100f, 189f, 26f, 103f)
                }, Brush.verticalGradient(listOf(Color(0xFFFFB469), Color(0xFFF16E36)), 30f, 132f))
                drawPath(Path().apply {
                    moveTo(25f, 102f)
                    quadraticTo(67f, 89f, 100f, 113f)
                    quadraticTo(133f, 89f, 175f, 102f)
                    quadraticTo(147f, 146f, 100f, 148f)
                    quadraticTo(53f, 146f, 25f, 102f)
                }, cream)
                for (x in listOf(69f, 131f)) {
                    if (happy && !speaking) {
                        drawArc(ink, 195f, 150f, false, Offset(x - 9, 82f), Size(18f, 21f), style = Stroke(5f, cap = StrokeCap.Round))
                    } else {
                        drawOval(ink, Offset(x - 8f, 75f), Size(16f, 23f))
                        drawCircle(Color.White, 3.5f, Offset(x - 2f, if (thinking) 78f else 82f))
                    }
                    drawOval(Color(0xFFEF927F), Offset(x - 10f, 105f), Size(20f, 6f))
                }
                drawRoundRect(ink, Offset(91f, 103f), Size(18f, 10f), CornerRadius(5f))
                if (speaking) {
                    val mouth = 8f + lift * 13f
                    drawOval(ink, Offset(89f, 116f), Size(22f, mouth))
                    drawOval(Color(0xFFFF9583), Offset(94f, 115f + mouth * .6f), Size(12f, mouth * .35f))
                } else {
                    drawArc(ink, 18f, 144f, false, Offset(85f, 107f), Size(30f, 20f), style = Stroke(4f, cap = StrokeCap.Round))
                }
                if (listening) {
                    drawRoundRect(ink, Offset(22f, 70f), Size(21f, 39f), CornerRadius(9f))
                    drawRoundRect(mint, Offset(23f, 75f), Size(11f, 27f), CornerRadius(6f))
                    drawArc(ink, 90f, 90f, false, Offset(32f, 53f), Size(80f, 78f), style = Stroke(4f))
                    drawCircle(ink, 6f, Offset(73f, 131f))
                }
            }
        }
    }
}
