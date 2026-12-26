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

internal val Ink = Color(0xFF101827)
internal val Mint = Color(0xFF94EFDC)
internal val Apricot = Color(0xFFFFBF90)
internal val BlueGrey = Color(0xFFBAC9DE)
internal val Soft = Color(0xFF233247)
internal val Edge = Color(0xFF405067)
internal val White = Color(0xFFF6FAFF)
internal val theme = darkColorScheme(primary = Mint, onPrimary = Ink, surface = Ink, onSurface = White,
    outline = Edge, onSurfaceVariant = BlueGrey, error = Apricot)

@Composable internal fun Action(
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

@Composable internal fun Tag(title: String, color: Color = BlueGrey) {
    Text(title, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium, color = color)
}

@Composable internal fun RowScope.Space() = Spacer(Modifier.weight(1f))

@Composable internal fun Bar(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable private fun MainBar(desk: QuestDesk) = Bar {
    Row(Modifier.clip(CircleShape).background(Soft).padding(4.dp)) {
        for (page in Page.entries) {
            val active = desk.page == page && desk.overlay == null
            val icon = when (page) {
                Page.Room -> Icons.Rounded.ViewInAr
                Page.Game -> Icons.Rounded.SportsEsports
                Page.Tutor -> Icons.Rounded.Pets
                Page.Listen -> Icons.Rounded.GraphicEq
                Page.Label -> Icons.Rounded.Sell
                Page.Review -> Icons.Rounded.Style
            }
            Action(page.name, if (active) icon else null, selected = active, quiet = true, enabled = !desk.busy) {
                desk.open(page)
            }
        }
    }
    Space()
    Action(desk.target, Icons.Rounded.Language, selected = desk.overlay == Overlay.Languages, enabled = !desk.busy) {
        desk.show(if (desk.overlay == Overlay.Languages) null else Overlay.Languages)
    }
    Action("Recenter", Icons.Rounded.CenterFocusStrong, compact = true) { desk.room.recenter(desk.distance) }
    Action("Settings", Icons.Rounded.Tune, selected = desk.overlay != null && desk.overlay != Overlay.Languages,
        compact = true, enabled = !desk.busy) { desk.show(if (desk.overlay == null) Overlay.Settings else null) }
}

@Composable private fun Languages(desk: QuestDesk) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        Words("What would you like to practise?", false, 32)
        Spacer(Modifier.height(30.dp))
        Bar {
            for (code in RoomWords.languages) {
                val selected = desk.language == code
                val color = if (selected) Ink else White
                Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(if (selected) Mint else Soft)
                    .clickable { desk.switchLanguage(code) }.padding(vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(languageScripts.getValue(code), color = color, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                    Text(languageNames.getValue(code), color = color, fontSize = 20.sp)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Words("Each language has its own daily round and saved cards.", false, 20, color = BlueGrey)
    }
}

@Composable internal fun HearthPanel(desk: QuestDesk) {
    val playback by desk.replay.state.collectAsState()
    val cards = desk.store?.cards?.collectAsState()?.value.orEmpty().filter { it.targetLanguage == desk.language }
    val speaking by desk.voice.playing.collectAsState()
    val listen = desk.page == Page.Listen && desk.overlay == null
    val seats = desk.people.placed.isNotEmpty()
    val associating = seats && desk.phraseMode && desk.people.manual == null && desk.people.listening
    val live = desk.live
    val camera = listen && if (live.active) live.follow && live.microphone else
        desk.followFace && (playback.running || (!seats && desk.caption != null) || associating)
    val hasText = when {
        live.active -> live.faceLine?.let { desk.lines != Lines.Target || it.translation != null } == true
        desk.phraseMode -> !seats && desk.caption != null
        else -> playback.presentation.turns.isNotEmpty()
    }
    val showSeats = desk.overlay == null && ((desk.page == Page.Room && desk.showPeople) || (listen && desk.phraseMode))
    LaunchedEffect(showSeats, desk.people.placed) { desk.room.showSeats(showSeats) }
    LaunchedEffect(camera, hasText, desk.sessionEpoch) { desk.room.camera(camera, hasText) }
    DisposableEffect(desk) { onDispose { live.stop(); desk.room.camera(false, false) } }
    LaunchedEffect(desk.page, desk.store, desk.language, desk.round == null) {
        if (desk.page == Page.Game && desk.round == null && desk.store != null) desk.loadRound()
    }
    val focused = when (desk.page) {
        Page.Game -> desk.challenge?.id
        Page.Review -> cards.firstOrNull()?.id
        else -> null
    }
    LaunchedEffect(desk.page, focused, desk.pins) {
        if (desk.page == Page.Game || desk.page == Page.Review) desk.focus(focused)
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        MaterialTheme(colorScheme = theme) {
            if (listen && live.active) {
                LiveMonitor(desk)
                return@MaterialTheme
            }
            Column(Modifier.fillMaxSize().glass(38, Mint, desk.contrast).padding(horizontal = 30.dp, vertical = 22.dp)) {
                MainBar(desk)
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = Edge)
                Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 14.dp)) {
                    when (desk.overlay) {
                        Overlay.Settings -> Settings(desk)
                        Overlay.Sizes -> SizeSettings(desk)
                        Overlay.Languages -> Languages(desk)
                        Overlay.Plugins -> Plugins(desk, cards)
                        Overlay.Services -> Services(desk)
                        Overlay.Speech -> SpeechSettings(desk)
                        Overlay.LiveSetup -> LiveSetup(desk)
                        Overlay.Voice -> VoiceSettings(desk)
                        null -> when (desk.page) {
                            Page.Room -> RoomPanel(desk)
                            Page.Game -> GamePanel(desk, speaking)
                            Page.Tutor -> TutorPanel(desk.language, desk.voice, desk.room::requestMic, desk.conversation, desk.sessionEpoch) { desk.tutorMood = it }
                            Page.Label -> if (desk.showLibrary) Library(desk, cards) else Editor(desk)
                            Page.Review -> Review(desk, cards, speaking)
                            Page.Listen -> Listen(desk, playback)
                        }
                    }
                }
                HorizontalDivider(color = Edge)
                Spacer(Modifier.height(14.dp))
                Bar {
                    val connected = desk.conversation != null || desk.translator != null || desk.speech.isNotEmpty() || desk.voice.network != null
                    val tint = if (connected) Apricot else Mint
                    Box(Modifier.size(10.dp).background(tint, CircleShape))
                    Tag(desk.voice.network?.let { "AI voice  ·  ${it.provider.label}" }
                        ?: if (connected) "Configured" else "Offline", tint)
                    val message = desk.status.ifBlank {
                        when {
                            listen && desk.phraseMode && seats -> when {
                                desk.people.manual != null -> "Manual seat · Camera idle"
                                desk.people.estimate != null -> "Estimated from mouth movement · Tap a name to correct"
                                desk.followFace -> "Speech + visible mouth movement · Uncertain phrases stay here"
                                else -> "Select a name to place the subtitle · Camera off"
                            }
                            listen && desk.phraseMode -> "Short phrases · Face follow uses the camera locally for 20 seconds."
                            desk.page == Page.Room && desk.overlay == null -> if (desk.showPeople)
                                "Pick a speaker manually or enable Face follow while speaking." else "Room geometry stays on this headset."
                            listen -> playback.error ?: when {
                                playback.paused -> "Sample paused"
                                playback.running -> "Sample captions · Mic off"
                                playback.finished -> "Sample finished · Mic off"
                                else -> live.status.ifBlank { "Mic off · Live listens until you stop." }
                            }
                            desk.overlay == Overlay.Sizes -> "Sizes are saved on this headset. Pins stay in place."
                            desk.overlay == Overlay.LiveSetup -> "Ask everyone first. The mic stays off until you start Live."
                            desk.overlay != null -> "Hearth Quest   ·   Settings"
                            desk.page == Page.Game -> "Find the item, say its name, then pick a translation."
                            desk.page == Page.Tutor -> "Practise with Pip   ·   Voice availability depends on your headset."
                            desk.page == Page.Label -> "Drag a label to the item or area, then tap Pin."
                            else -> "Cards and progress stay on this headset."
                        }
                    }
                    Text(message, color = BlueGrey, modifier = Modifier.weight(1f), fontSize = 17.sp, lineHeight = 21.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (speaking) Action("Silence", Icons.AutoMirrored.Rounded.VolumeOff, compact = true) { desk.voice.stop() }
                    if (listen && (playback.running || playback.paused)) {
                        Action("Stop", Icons.Rounded.Stop) { desk.replay.stop(); desk.voice.stop() }
                    }
                    if (listen && desk.phraseMode) {
                        Action("Back to demo", Icons.Rounded.GraphicEq) {
                            desk.suspendSession()
                            desk.phraseMode = false
                            desk.status = ""
                        }
                    } else if (listen) {
                        if (playback.finished) Action("Live", Icons.Rounded.GraphicEq) {
                            desk.replay.stop()
                            desk.status = ""
                        }
                        if (!playback.running && !playback.paused) Action("My phrase", Icons.Rounded.Mic) {
                            desk.replay.stop()
                            desk.status = ""
                            desk.phraseMode = true
                        }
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
                    } else if (desk.overlay == null && desk.page == Page.Game) {
                        Spacer(Modifier.height(56.dp))
                        val streak = desk.round?.streak ?: 0
                        Icon(Icons.Rounded.LocalFireDepartment, null, tint = Apricot, modifier = Modifier.size(27.dp))
                        Tag(if (streak == 0) "Start a streak" else "$streak day streak", Apricot)
                    } else if (desk.overlay == null) {
                        Action(if (desk.dream) "Return to my room" else "Enter the dream", Icons.Rounded.Bedtime,
                            selected = desk.dream, compact = true) { desk.switchDream() }
                        Action("Plugins", Icons.Rounded.Extension, quiet = true, enabled = !desk.busy) { desk.show(Overlay.Plugins) }
                    } else Spacer(Modifier.height(56.dp))
                }
            }
        }
    }
}

@Composable internal fun Words(text: String, arabic: Boolean, size: Int, lines: Int = 1, color: Color = if (arabic) Mint else White) {
    Text(text, Modifier.fillMaxWidth(), color = color, fontSize = size.sp, fontWeight = FontWeight.Medium,
        lineHeight = (size * 1.34f).sp, textAlign = TextAlign.Center, maxLines = lines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(textDirection = if (arabic) TextDirection.Rtl else TextDirection.Ltr))
}

@Composable private fun Listen(desk: QuestDesk, state: ReplayState) {
    if (!desk.phraseMode && !state.running && !state.paused && !state.finished) {
        LiveStart(desk)
        return
    }
    val turns = state.presentation.turns.values.toList().takeLast(2)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Bar {
            Tag("English", White)
            Icon(Icons.Rounded.East, null, tint = BlueGrey)
            Tag(languageScripts.getValue(desk.language), Mint)
            Space()
            Tag(if (!desk.followFace) "Camera off" else when (desk.faceState) {
                FaceState.OFF -> if (desk.phraseMode) "Ready for a phrase" else "Ready for sample"
                FaceState.SEARCHING -> "Looking for a face"
                FaceState.FOLLOWING -> "One face in view"
                FaceState.AMBIGUOUS -> if (desk.phraseMode && desk.people.placed.isNotEmpty())
                    "Checking visible seats" else "Multiple faces · Panel only"
                FaceState.UNAVAILABLE -> "Unavailable · Panel only"
            })
            Action("Face follow", Icons.Rounded.Face, selected = desk.followFace) {
                desk.status = ""
                if (desk.followFace) desk.followFace = false else desk.room.requestCamera()
            }
            if (!desk.phraseMode) state.suggestion?.let {
                Action("Label “${it.original}”", Icons.Rounded.Add, quiet = true) {
                    desk.edit(RoomWords.forLanguage(desk.language).first { word -> word.term == it.original })
                }
            } ?: Box(Modifier.height(56.dp), contentAlignment = Alignment.Center) { Tag("5-second sample") }
        }
        if (desk.phraseMode) {
            key(desk.language) { PhraseCaptions(desk) }
        } else if (turns.isEmpty()) {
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
                Text("Face follow uses the headset camera locally during playback.", color = BlueGrey, fontSize = 22.sp)
            }
        } else for ((index, turn) in turns.withIndex()) {
            if (index > 0) HorizontalDivider(Modifier.fillMaxWidth(.65f), color = Edge)
            val segment = turn.caption.segment
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                segment.speaker?.let { Tag("Speaker $it", Apricot) }
                if (desk.lines != Lines.Target) Words(segment.original, false, desk.font,
                    color = if (segment.final || desk.contrast) White else BlueGrey)
                if (desk.lines != Lines.English) {
                    segment.translation?.let { Words(sample(desk.language, segment.original, it), desk.language == "ar", desk.font + 4, color = Mint) }
                        ?: Box(Modifier.height((desk.font * 1.4).dp), contentAlignment = Alignment.Center) {
                            if (desk.lines == Lines.Target) Tag(if (segment.final) "Translating…" else "Listening to sample…")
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
            Action("Live setup", Icons.Rounded.GraphicEq) { desk.show(Overlay.LiveSetup) }
            Space()
            for (mode in Lines.entries) Action(if (mode == Lines.Target) desk.target else mode.name, selected = desk.lines == mode) { desk.lines = mode }
        }
        Bar {
            Tag("Caption text")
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
            Tag("Surroundings")
            Space()
            Action("Music", if (desk.music) Icons.Rounded.MusicNote else Icons.Rounded.MusicOff, selected = desk.music) { desk.switchMusic() }
            Action("My room", selected = !desk.dream) { if (desk.dream) desk.switchDream() }
            Action("Dream", Icons.Rounded.Bedtime, selected = desk.dream) { if (!desk.dream) desk.switchDream() }
        }
        Bar {
            Action("High contrast", Icons.Rounded.Contrast, selected = desk.contrast) { desk.contrast = !desk.contrast }
            Action("Lock panel", Icons.Rounded.PushPin, selected = desk.locked) {
                desk.locked = !desk.locked
                desk.room.lock(desk.locked)
            }
            Space()
            Action("Panel sizes", Icons.Rounded.AspectRatio) { desk.show(Overlay.Sizes) }
            Action("Plugins", Icons.Rounded.Extension) { desk.show(Overlay.Plugins) }
            Action("Done", Icons.Rounded.Check, selected = true) { desk.show(null) }
        }
    }
}

@Composable private fun Editor(desk: QuestDesk) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Bar {
            Text(if (desk.editing == null) "New word or phrase" else "Edit card", fontSize = 28.sp, color = White)
            Space()
            Action("Library", Icons.Rounded.Style, quiet = true, enabled = !desk.translating) { desk.showLibrary = true }
            Action("Clear", Icons.Rounded.Refresh, quiet = true) { desk.edit(null) }
        }
        Bar {
            OutlinedTextField(desk.term, { desk.term = it.take(WordCards.MAX_TERM) }, Modifier.weight(1f).height(82.dp),
                label = { Text("English") }, singleLine = true, enabled = !desk.busy && !desk.translating,
                textStyle = TextStyle(fontSize = 26.sp, textDirection = TextDirection.Ltr))
            Icon(Icons.Rounded.East, null, tint = Apricot)
            OutlinedTextField(desk.translation, { desk.translation = it.take(WordCards.MAX_TRANSLATION) }, Modifier.weight(1f).height(82.dp),
                label = { Text(desk.target) }, singleLine = true, enabled = !desk.busy && !desk.translating,
                textStyle = TextStyle(fontSize = 28.sp, textDirection = if (desk.language == "ar") TextDirection.Rtl else TextDirection.Ltr))
        }
        Bar {
            OutlinedTextField(desk.example, { desk.example = it.take(WordCards.MAX_EXAMPLE) }, Modifier.weight(2f),
                label = { Text("Example sentence (optional)") }, singleLine = true, enabled = !desk.busy,
                textStyle = TextStyle(fontSize = 23.sp))
            if (desk.language == "zh") OutlinedTextField(desk.pinyin, { desk.pinyin = it.take(WordCards.MAX_PINYIN) },
                Modifier.weight(1f), label = { Text("Pinyin") }, singleLine = true, enabled = !desk.busy && !desk.translating)
        }
        val valid = !desk.busy && !desk.translating && desk.store != null && desk.term.isNotBlank() && desk.translation.isNotBlank()
        Bar {
            if (desk.translator != null) Action(if (desk.translating) "Translating…" else "Translate", Icons.Rounded.Translate,
                enabled = !desk.busy && !desk.translating && desk.term.isNotBlank()) { desk.translate() }
            Space()
            Action("Save card", Icons.Rounded.Bookmark, enabled = valid) { desk.save(false) }
            Action("Save & place", Icons.Rounded.Place, selected = true, enabled = valid) { desk.save(true) }
        }
    }
}

@Composable internal fun Pronounce(desk: QuestDesk, card: WordCard, speaking: Boolean) {
    Action(if (speaking) "Stop voice" else "Hear ${desk.target}", if (speaking) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
        compact = true) { if (speaking) desk.voice.stop() else desk.voice.speak(card.translation, card.targetLanguage) }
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
                if (card.imported) Action("Copy", Icons.Rounded.ContentCopy) { desk.edit(card) } else {
                    Action("Edit card", Icons.Rounded.Edit, compact = true) { desk.edit(card) }
                    Action("Remove card", Icons.Rounded.DeleteOutline, compact = true) { desk.confirmDelete = true }
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Words(card.term, false, 36, 4)
            Spacer(Modifier.height(8.dp))
            if (desk.revealed) {
                Words(card.translation, desk.language == "ar", 40, 5, Mint)
                if (card.pinyin.isNotBlank()) Words(card.pinyin, false, 22, 4, Apricot)
                if (card.example.isNotEmpty()) Words(card.example, false, 21, 6, BlueGrey)
            } else Tag("Can you say it in ${desk.target}?")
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
    val card = cards.find { it.id == desk.placedId } ?: desk.placedId?.let(RoomWords::byId) ?: return
    val speaking by desk.voice.playing.collectAsState()
    val game = desk.page == Page.Game && desk.feedback == null
    val quiz = game || (desk.page == Page.Review && !desk.revealed &&
        cards.firstOrNull { it.targetLanguage == desk.language }?.id == card.id)
    MaterialTheme(colorScheme = theme) {
        Column(Modifier.fillMaxSize().glass(28, Mint, desk.contrast).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center) {
                Words(card.term, false, 31, 8)
                if (!quiz) {
                    Words(card.translation, desk.language == "ar", 36, 10, Mint)
                    if (card.pinyin.isNotEmpty()) Words(card.pinyin, false, 19, 4, Apricot)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!quiz) Pronounce(desk, card, speaking)
                else if (!game) Action("Reveal", Icons.Rounded.Visibility, compact = true) { desk.revealed = true }
                Action("Pin", Icons.Rounded.PushPin, selected = true) { desk.room.pin() }
                Action("Move", Icons.Rounded.OpenWith, compact = true) { desk.place(card) }
                Action("Detach", Icons.Rounded.Close, compact = true) { desk.detach() }
            }
        }
    }
}

/** Shown beside a lantern for a few seconds after it is tapped. */
@Composable internal fun LanternLabel(desk: QuestDesk) {
    val card = desk.lantern ?: return
    val speaking by desk.voice.playing.collectAsState()
    MaterialTheme(colorScheme = theme) {
        Column(Modifier.fillMaxSize().glass(28, Apricot, desk.contrast).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center) {
                Words(card.translation, card.targetLanguage == "ar", 38, 10, Apricot)
                if (card.pinyin.isNotEmpty()) Words(card.pinyin, false, 19, 4, White)
                Words(card.term, false, 23, 8, BlueGrey)
            }
            Pronounce(desk, card, speaking)
        }
    }
}

// The event trace is English–Arabic. Only display a paired line after its translation event.
private fun sample(language: String, original: String, arabic: String): String {
    val question = original == "Where is the cup?"
    return when (language) {
        "es" -> if (question) "¿Dónde está la taza?" else "En el estante."
        "zh" -> if (question) "杯子在哪里？" else "在架子上。"
        "ru" -> if (question) "Где чашка?" else "На полке."
        else -> arabic
    }
}

@Composable internal fun FaceSubtitle(desk: QuestDesk) {
    val replay by desk.replay.state.collectAsState()
    val caption = if (desk.live.active) desk.live.faceLine ?: return
    else if (desk.phraseMode) desk.caption ?: return else {
        val segment = replay.presentation.turns.values.lastOrNull()?.caption?.segment ?: return
        ShortCaption(segment.original, segment.translation?.let { sample(desk.language, segment.original, it) })
    }
    val text = caption.translation
    if (text == null && desk.lines == Lines.Target) return
    Column(Modifier.fillMaxSize().glass(26, Mint, desk.contrast)
        .padding(12.dp), verticalArrangement = Arrangement.Center) {
        val length = maxOf(caption.original.length, text.orEmpty().length)
        val size = when { length > 78 -> 19; length > 24 -> 23; else -> desk.font }
        if (desk.lines != Lines.Target) Words(caption.original, false, size, if (desk.lines == Lines.English) 4 else 2)
        if (desk.lines != Lines.English && text != null) Words(text, desk.language == "ar", size,
            if (desk.lines == Lines.Target) 4 else if (length > 78) 3 else 2, Mint)
    }
}
