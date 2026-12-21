package com.sal7one.hearth.quest

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sal7one.hearth.core.live.ReplayState

private val Ink = Color(0xFF101827)
private val Mint = Color(0xFF94EFDC)
private val Apricot = Color(0xFFFFBF90)
private val BlueGrey = Color(0xFFBAC9DE)
private val Soft = Color(0xFF233247)
private val Edge = Color(0xFF405067)
private val White = Color(0xFFF6FAFF)
private val theme = darkColorScheme(primary = Mint, onPrimary = Ink, surface = Ink, onSurface = White,
    outline = Edge, onSurfaceVariant = BlueGrey, error = Apricot)

@Composable private fun Action(
    title: String, icon: ImageVector? = null, selected: Boolean = false, compact: Boolean = false,
    enabled: Boolean = true, tint: Color = Mint, quiet: Boolean = false, onClick: () -> Unit,
) {
    val fg = when { !enabled -> Color(0xFF8796AA); selected -> Ink; else -> White }
    val bg = when { selected && enabled -> tint; quiet -> Color.Transparent; else -> Soft }
    Row(Modifier.height(56.dp).clip(CircleShape).background(bg).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = if (compact) 15.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        if (icon != null) Icon(icon, if (compact) title else null, Modifier.size(26.dp), tint = fg)
        if (!compact) Text(title, color = fg, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable private fun Tag(title: String, color: Color = BlueGrey) {
    Text(title, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium, color = color)
}

@Composable private fun RowScope.Space() = Spacer(Modifier.weight(1f))

@Composable private fun Bar(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable private fun MainBar(desk: QuestDesk) = Bar {
    Icon(Icons.Rounded.Forum, null, Modifier.size(34.dp), tint = Apricot)
    Text("Hearth", fontSize = 27.sp, fontWeight = FontWeight.SemiBold, color = White)
    Space()
    Row(Modifier.clip(CircleShape).background(Soft).padding(4.dp)) {
        for (page in Page.entries) {
            val icon = when (page) {
                Page.Listen -> Icons.Rounded.GraphicEq
                Page.Label -> Icons.Rounded.Sell
                Page.Review -> Icons.Rounded.Style
            }
            Action(page.name, icon, selected = desk.page == page && !desk.settings, quiet = true) { desk.open(page) }
        }
    }
    Space()
    Action("Recenter", Icons.Rounded.CenterFocusStrong, compact = true) { desk.room.recenter(desk.distance) }
    Action(if (desk.locked) "Unlock panel" else "Lock panel", Icons.Rounded.PushPin,
        selected = desk.locked, compact = true) { desk.locked = !desk.locked; desk.room.lock(desk.locked) }
    Action("Caption settings", Icons.Rounded.Tune, selected = desk.settings, compact = true) {
        desk.settings = !desk.settings
    }
}

@Composable internal fun HearthPanel(desk: QuestDesk) {
    val playback by desk.replay.state.collectAsState()
    val cards = desk.store?.cards?.collectAsState()?.value.orEmpty()
    val speaking by desk.voice.playing.collectAsState()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        MaterialTheme(colorScheme = theme) {
            val shape = RoundedCornerShape(38.dp)
            Column(Modifier.fillMaxSize().clip(shape).background(if (desk.contrast) Color.Black else Ink.copy(alpha = .96f))
                .border(1.5.dp, Edge, shape).padding(horizontal = 30.dp, vertical = 22.dp)) {
                MainBar(desk)
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = Edge)
                Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 14.dp)) {
                    when {
                        desk.settings -> Settings(desk)
                        desk.page == Page.Label -> Editor(desk)
                        desk.page == Page.Review -> Review(desk, cards, speaking)
                        else -> Listen(desk, playback)
                    }
                }
                HorizontalDivider(color = Edge)
                Spacer(Modifier.height(14.dp))
                Bar {
                    Box(Modifier.size(10.dp).background(Mint, CircleShape))
                    Tag("Offline demo", Mint)
                    val message = playback.error ?: desk.status.ifBlank {
                        when {
                            playback.paused -> "Paused"
                            playback.running && playback.presentation.playing != null -> "Voice preview · simulated"
                            playback.running -> "Playing sample captions"
                            desk.page == Page.Listen -> "Mic off  ·  Nothing leaves the headset"
                            else -> "Cards stay on this headset"
                        }
                    }
                    Text(message, color = BlueGrey, modifier = Modifier.weight(1f), fontSize = 17.sp, lineHeight = 21.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (speaking) Action("Silence", Icons.AutoMirrored.Rounded.VolumeOff, compact = true) { desk.voice.stop() }
                    if (playback.running || playback.paused) {
                        Action("Stop", Icons.Rounded.Stop) { desk.replay.stop(); desk.voice.stop() }
                    }
                    if (desk.page == Page.Listen || playback.paused || playback.running) {
                        val label = when {
                            playback.running -> "Pause"
                            playback.paused -> "Resume"
                            playback.finished -> "Replay"
                            else -> "Play demo"
                        }
                        Action(label, if (playback.running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, selected = true) {
                            desk.status = ""
                            when {
                                playback.running -> desk.replay.pause()
                                playback.paused -> desk.replay.resume()
                                else -> desk.replay.start()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Words(text: String, arabic: Boolean, size: Int, lines: Int = 1, color: Color = if (arabic) Mint else White) {
    Text(text, Modifier.fillMaxWidth(), color = color, fontSize = size.sp, fontWeight = FontWeight.Medium,
        lineHeight = (size * 1.34f).sp, textAlign = TextAlign.Center, maxLines = lines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(textDirection = if (arabic) TextDirection.Rtl else TextDirection.Ltr))
}

@Composable private fun Listen(desk: QuestDesk, state: ReplayState) {
    val turns = state.presentation.turns.values.toList().takeLast(2)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Bar {
            Tag("English", White)
            Icon(Icons.Rounded.East, null, tint = BlueGrey)
            Tag("العربية", Mint)
            Space()
            state.suggestion?.let {
                Action("Label “${it.original}”", Icons.Rounded.Add, quiet = true) {
                    desk.edit(null)
                    desk.term = it.original
                    desk.translation = it.translation
                }
            } ?: Box(Modifier.height(56.dp), contentAlignment = Alignment.Center) { Tag("5-second sample") }
        }
        if (turns.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Canvas(Modifier.size(208.dp, 84.dp)) {
                    val peaks = listOf(10, 21, 13, 32, 60, 30, 48, 76, 38, 24, 54, 38, 13, 28, 35, 15, 9)
                    peaks.forEachIndexed { i, level ->
                        val x = (i + .5f) * size.width / peaks.size
                        val half = level.dp.toPx() / 2
                        drawLine(if (i < 8) Apricot else Mint, Offset(x, center.y - half), Offset(x, center.y + half),
                            strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Words("Captions in your room", false, 39)
                Spacer(Modifier.height(9.dp))
                Text("Play a short conversation, then pin a word to a surface.", color = BlueGrey, fontSize = 22.sp)
            }
        } else for ((index, turn) in turns.withIndex()) {
            if (index > 0) HorizontalDivider(Modifier.fillMaxWidth(.65f), color = Edge)
            val segment = turn.caption.segment
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                segment.speaker?.let { Tag("Speaker $it", Apricot) }
                if (desk.lines != Lines.Arabic) Words(segment.original, false, desk.font,
                    color = if (segment.final || desk.contrast) White else BlueGrey)
                if (desk.lines != Lines.English) {
                    segment.translation?.let { Words(it, true, desk.font + 4) }
                        ?: Box(Modifier.height((desk.font * 1.4).dp), contentAlignment = Alignment.Center) {
                            if (desk.lines == Lines.Arabic) Tag(if (segment.final) "Translating…" else "Listening to sample…")
                        }
                }
            }
        }
    }
}

@Composable private fun Settings(desk: QuestDesk) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
        Bar {
            Tag("Show")
            Space()
            for (mode in Lines.entries) Action(mode.name, selected = desk.lines == mode) { desk.lines = mode }
        }
        Bar {
            Tag("Caption size")
            Space()
            for ((size, name) in listOf(26 to "Small", 32 to "Medium", 40 to "Large")) {
                Action(name, selected = desk.font == size) { desk.font = size }
            }
        }
        Bar {
            Tag("Panel distance")
            Space()
            for (meters in listOf(1.2f, 1.5f, 2f)) Action("$meters m", selected = desk.distance == meters) {
                desk.distance = meters
                desk.room.recenter(meters)
            }
        }
        Bar {
            Action("High contrast", Icons.Rounded.Contrast, selected = desk.contrast) { desk.contrast = !desk.contrast }
            Space()
            Action("Done", Icons.Rounded.Check, selected = true) { desk.settings = false }
        }
    }
}

@Composable private fun Editor(desk: QuestDesk) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Bar {
            Text(if (desk.editing == null) "New word or phrase" else "Edit card", fontSize = 28.sp, color = White)
            Space()
            Action("Clear", Icons.Rounded.Refresh, quiet = true) { desk.edit(null) }
        }
        Bar {
            OutlinedTextField(desk.term, { desk.term = it.take(WordCards.MAX_TERM) }, Modifier.weight(1f).height(82.dp),
                label = { Text("English") }, singleLine = true, enabled = !desk.busy,
                textStyle = TextStyle(fontSize = 26.sp, textDirection = TextDirection.Ltr))
            Icon(Icons.Rounded.East, null, tint = Apricot)
            OutlinedTextField(desk.translation, { desk.translation = it.take(WordCards.MAX_TRANSLATION) }, Modifier.weight(1f).height(82.dp),
                label = { Text("العربية") }, singleLine = true, enabled = !desk.busy,
                textStyle = TextStyle(fontSize = 28.sp, textDirection = TextDirection.Rtl, textAlign = TextAlign.Right))
        }
        OutlinedTextField(desk.example, { desk.example = it.take(WordCards.MAX_EXAMPLE) }, Modifier.fillMaxWidth(),
            label = { Text("Example sentence (optional)") }, singleLine = true, enabled = !desk.busy,
            textStyle = TextStyle(fontSize = 23.sp))
        Tag("Place one label at a time. Move it over a surface, then tap Pin.")
        val valid = !desk.busy && desk.store != null && desk.term.isNotBlank() && desk.translation.isNotBlank()
        Bar {
            Space()
            Action("Save card", Icons.Rounded.Bookmark, enabled = valid) { desk.save(false) }
            Action("Save & place", Icons.Rounded.Place, selected = true, enabled = valid) { desk.save(true) }
        }
    }
}

@Composable private fun Pronounce(desk: QuestDesk, card: WordCard, speaking: Boolean) {
    Action(if (speaking) "Stop voice" else "Hear Arabic", if (speaking) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
        compact = true) { if (speaking) desk.voice.stop() else desk.voice.speak(card.translation) }
}

@Composable private fun Review(desk: QuestDesk, cards: List<WordCard>, speaking: Boolean) {
    val card = cards.firstOrNull()
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        if (card == null) {
            Icon(Icons.Rounded.Style, null, Modifier.size(62.dp), tint = Apricot)
            Spacer(Modifier.height(18.dp))
            Words("No saved words yet", false, 32)
            Spacer(Modifier.height(20.dp))
            Action("Add a card", Icons.Rounded.Add, selected = true) { desk.open(Page.Label) }
            return@Column
        }
        Bar {
            Tag(if (cards.size == 1) "1 card" else "${cards.size} cards", Apricot)
            Tag(if (card.reviewCount == 0) "·   New word" else "·   Remembered ${card.knownCount} of ${card.reviewCount} times")
            Space()
            if (desk.confirmDelete) {
                Action("Cancel") { desk.confirmDelete = false }
                Action("Delete card", selected = true, tint = Apricot, enabled = !desk.busy) { desk.remove(card) }
            } else {
                if (desk.placedId == card.id) Action("Detach", Icons.Rounded.LinkOff) { desk.detach() }
                Action(if (desk.placedId == card.id) "Move" else "Place", Icons.Rounded.Place) { desk.place(card) }
                Action("Edit card", Icons.Rounded.Edit, compact = true) { desk.edit(card) }
                Action("Remove card", Icons.Rounded.DeleteOutline, compact = true) { desk.confirmDelete = true }
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Words(card.term, false, 36, 4)
            Spacer(Modifier.height(8.dp))
            if (desk.revealed) {
                Words(card.translation, true, 40, 5)
                if (card.example.isNotEmpty()) Words(card.example, false, 21, 6, BlueGrey)
            } else Tag("Can you say it in Arabic?")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (desk.revealed) {
                Pronounce(desk, card, speaking)
                Action("Practise again", Icons.Rounded.Replay, enabled = !desk.busy) { desk.grade(card, false) }
                Action("I knew it", Icons.Rounded.Check, selected = true, enabled = !desk.busy) { desk.grade(card, true) }
            } else Action("Reveal answer", Icons.Rounded.Visibility, selected = true) { desk.revealed = true }
        }
    }
}

@Composable internal fun WordPanel(desk: QuestDesk) {
    val cards = desk.store?.cards?.collectAsState()?.value.orEmpty()
    val card = cards.find { it.id == desk.placedId } ?: return
    val speaking by desk.voice.playing.collectAsState()
    val quiz = desk.page == Page.Review && !desk.revealed && cards.firstOrNull()?.id == card.id
    MaterialTheme(colorScheme = theme) {
        Column(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(Ink).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center) {
                Words(card.term, false, 31, 8)
                if (!quiz) Words(card.translation, true, 36, 10)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!quiz) Pronounce(desk, card, speaking)
                else Action("Reveal", Icons.Rounded.Visibility, compact = true) { desk.revealed = true }
                Action("Pin", Icons.Rounded.PushPin, selected = true) { desk.room.pin() }
                Action("Move", Icons.Rounded.OpenWith, compact = true) { desk.place(card) }
                Action("Detach", Icons.Rounded.Close, compact = true) { desk.detach() }
            }
        }
    }
}
