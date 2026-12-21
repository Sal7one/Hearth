package com.sal7one.hearth.quest

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val seatColors = listOf(Mint, Apricot, Color(0xffcfb2ff))

internal fun Modifier.glass(radius: Int, tint: Color = Mint, opaque: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return clip(shape).background(Brush.linearGradient(if (opaque) listOf(Color.Black, Color.Black) else listOf(
        Color(0xDE294558), Color(0xEB101B2B), Color(0xCF111B2D), Color(0xDA21404F))))
        .border(1.6.dp, Brush.linearGradient(listOf(Color.White.copy(.86f), tint.copy(.28f),
            Color.White.copy(.12f), tint.copy(.68f))), shape)
}

internal class People {
    var names by mutableStateOf(listOf("Person 1", "Person 2", "Person 3"))
    var placed by mutableStateOf(emptySet<Int>())
    var manual by mutableStateOf<Int?>(null)
    var estimate by mutableStateOf<Int?>(null)
    var listening by mutableStateOf(false)
    val speaker get() = manual ?: estimate
    fun name(index: Int) = names[index].trim().ifBlank { "Person ${index + 1}" }
    fun resetSpeech() {
        estimate = null
        listening = false
    }
    fun reset() {
        placed = emptySet()
        manual = null
        names = listOf("Person 1", "Person 2", "Person 3")
        resetSpeech()
    }
}

@Composable internal fun RoomPanel(desk: QuestDesk) {
    val people = desk.people
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Bar {
            Action("Room scan", Icons.Rounded.ViewInAr, selected = !desk.showPeople) { desk.showPeople = false }
            Action("People", Icons.Rounded.Groups, selected = desk.showPeople) { desk.showPeople = true }
            Space()
            if (desk.showPeople) {
                Action("Clear", quiet = true) { desk.room.clearSeats(); people.reset() }
                Action("Caption a phrase", Icons.Rounded.Subtitles, selected = true) {
                    desk.open(Page.Listen)
                    desk.phraseMode = true
                }
            }
        }
        if (!desk.showPeople) {
            RoomScanPanel(desk.scanState, desk.room::scan)
        } else {
            Tag("Drag each name just below the person’s face. Removing the headset clears the names.")
            for (i in people.names.indices) {
                Bar {
                    Box(Modifier.size(20.dp).background(seatColors[i], CircleShape))
                    OutlinedTextField(people.names[i], { text ->
                        people.names = people.names.toMutableList().also { it[i] = text.take(16) }
                    }, Modifier.weight(1f), singleLine = true, textStyle = TextStyle(fontSize = 21.sp),
                        label = { Text("Name or seat ${i + 1}") })
                    Action(if (i in people.placed) "Move" else "Place", Icons.Rounded.Place) {
                        if (desk.room.seat(i)) people.placed = people.placed + i
                        else desk.status = "Wait for headset tracking and try again."
                    }
                    Action("Select", Icons.Rounded.GraphicEq, enabled = i in people.placed,
                        selected = people.manual == i, tint = seatColors[i]) {
                        people.manual = if (people.manual == i) null else i
                        people.estimate = null
                    }
                }
            }
        }
    }
}

@Composable internal fun SpeakerChoices(desk: QuestDesk) {
    val people = desk.people
    if (people.placed.isEmpty()) return
    Bar {
        Action(if (desk.followFace) "Estimate" else "Unassigned", selected = people.manual == null) {
            people.manual = null
            people.estimate = null
        }
        for (i in people.placed.sorted()) {
            Action(people.name(i).take(12), selected = people.speaker == i, tint = seatColors[i]) {
                people.manual = i
                people.estimate = null
            }
        }
    }
}

@Composable internal fun SeatSubtitle(desk: QuestDesk, index: Int) {
    val people = desk.people
    val caption = desk.caption?.takeIf { people.speaker == index }
    val active = caption != null || (people.listening && people.speaker == index)
    val tint = seatColors[index]
    MaterialTheme(colorScheme = theme) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (active && !desk.contrast) {
                Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(tint.copy(.24f), Color.Transparent))))
            }
            Column(Modifier.glass(if (active) 32 else 42, tint, desk.contrast)
                .padding(horizontal = 20.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (active) SeatSignal(tint, people.listening)
                    else Icon(Icons.Rounded.Person, null, tint = tint)
                    Text(people.name(index), color = tint, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (active) Tag(if (people.manual == null) "Estimate" else "Selected")
                    if (active) SeatSignal(tint, people.listening)
                }
                if (caption != null) {
                    val font = if (maxOf(caption.original.length, caption.translation.orEmpty().length) > 26) 20 else desk.font.coerceAtMost(32)
                    if (desk.lines != Lines.Target || caption.translation == null) Words(caption.original, false, font, 2)
                    if (desk.lines != Lines.English) caption.translation?.let { Words(it, desk.language == "ar", font, 2, tint) }
                }
            }
        }
    }
}

/** Gentle breathing while the recognizer is open. No synthetic level claims. */
@Composable private fun SeatSignal(tint: Color, listening: Boolean) {
    val gain = if (listening) {
        val pulse = rememberInfiniteTransition(label = "Listening")
        pulse.animateFloat(.55f, 1f, infiniteRepeatable(tween(640), RepeatMode.Reverse), label = "Glow").value
    } else 1f
    Canvas(Modifier.size(44.dp, 22.dp)) {
        for ((i, weight) in listOf(.15f, .39f, .73f, .42f, .89f, .38f, .15f).withIndex()) {
            val x = (i + .5f) * size.width / 7f
            val extent = size.height * .5f * weight * gain
            drawLine(tint.copy(.5f + weight * .5f), Offset(x, center.y - extent), Offset(x, center.y + extent),
                3.dp.toPx(), StrokeCap.Round)
        }
    }
}
