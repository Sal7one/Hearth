package com.sal7one.hearth.quest

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun roomIcon(room: String?) = when (room) {
    "Kitchen" -> Icons.Rounded.Restaurant
    "Entryway" -> Icons.Rounded.DoorFront
    "Living room" -> Icons.Rounded.Weekend
    "Study" -> Icons.Rounded.Desk
    "Bedroom & bath" -> Icons.Rounded.Bed
    else -> Icons.Rounded.Bookmarks
}

@Composable internal fun GamePanel(desk: QuestDesk, speaking: Boolean) {
    val game = desk.round
    val card = desk.challenge
    val result = desk.feedback
    if (game == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (desk.busy) CircularProgressIndicator()
            else if (desk.store != null) Action("Start round", selected = true) { desk.loadRound() }
            else Tag("Opening your word cards…")
        }
        return
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Bar {
            Icon(Icons.Rounded.Explore, null, tint = Mint, modifier = Modifier.size(30.dp))
            Text(if (game.practice) "Extra practice" else "Daily hunt", color = White, fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold)
            Space()
            repeat(game.questions.size) { index ->
                val color = when {
                    index < game.answered -> Mint
                    index == game.answered -> Apricot
                    else -> Edge
                }
                Box(Modifier.size(48.dp, 9.dp).clip(CircleShape).background(color))
            }
            Space()
            Icon(Icons.Rounded.Star, null, tint = Apricot)
            Text("${game.correct} / ${game.questions.size}", fontSize = 23.sp, color = White)
        }
        if (card == null) {
            Spacer(Modifier.weight(1f))
            Icon(Icons.Rounded.EmojiEvents, null, Modifier.size(74.dp), tint = Apricot)
            Words(if (game.correct == game.questions.size) "Perfect round!" else "Round complete", false, 37)
            Words("You got ${game.correct} out of ${game.questions.size}. Missed words come back for practice.", false, 21, color = BlueGrey)
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Action("Talk to Pip", Icons.Rounded.Pets) { desk.open(Page.Tutor) }
                Action("Play again", Icons.Rounded.Replay, selected = true, enabled = !desk.busy) { desk.loadRound(true) }
            }
            Spacer(Modifier.weight(1f))
            return@Column
        }

        Spacer(Modifier.height(22.dp))
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(28.dp))
                .background(Soft).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val room = RoomWords.room(card)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Icon(roomIcon(room), null, tint = Apricot, modifier = Modifier.size(26.dp))
                    Tag(room ?: if (card.imported) "Anki" else "My words", Apricot)
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center) {
                    Words(card.term, false, if (card.term.length > 18) 27 else 46, 12)
                    if (result == null) Words("How do you say it in ${desk.target}?", false, 19, 2, BlueGrey)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (desk.placedId == card.id) Action("Detach", Icons.Rounded.LinkOff, compact = true) { desk.detach() }
                    Action(if (desk.placedId == card.id) "Move label" else "Mark in room", Icons.Rounded.Place,
                        selected = true, tint = Apricot) { desk.place(card) }
                }
            }
            Column(Modifier.weight(1.07f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (result == null) {
                    game.current?.choices?.forEachIndexed { index, choice ->
                        Row(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(23.dp)).background(Soft)
                            .clickable(enabled = !desk.busy) { desk.answer(choice) }.padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp).background(Edge, CircleShape), contentAlignment = Alignment.Center) {
                                Text(('A' + index).toString(), color = Mint, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                Words(choice, desk.language == "ar", if (choice.length > 20) 21 else 29, 10, White)
                            }
                            Icon(Icons.Rounded.ChevronRight, null, tint = BlueGrey)
                        }
                    }
                } else {
                    val tint = if (result.right) Mint else Apricot
                    Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(if (result.right) Icons.Rounded.CheckCircle else Icons.Rounded.Replay, null, tint = tint)
                        Tag(if (result.right) "You got it!" else "Try this one again later", tint)
                    }
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center) {
                        Words(card.translation, desk.language == "ar", 32, 12, Mint)
                        if (card.pinyin.isNotEmpty()) Words(card.pinyin, false, 21, 10, Apricot)
                        if (card.example.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Words(card.example, desk.language == "ar", 21, 18, White)
                            RoomWords.englishExample(card)?.let { Words(it, false, 18, 5, BlueGrey) }
                        }
                    }
                    Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Pronounce(desk, card, speaking)
                        Action(if (game.complete) "See score" else "Next word", Icons.Rounded.East, selected = true) {
                            desk.voice.stop()
                            desk.feedback = null
                            desk.status = ""
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun Library(desk: QuestDesk, cards: List<WordCard>) {
    val starter = RoomWords.forLanguage(desk.language)
    val marks = (starter + cards).filter { it.id in desk.pins }
    var pinned by remember(desk.language) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Bar {
            Action("Room words", Icons.Rounded.Home, selected = !pinned) { pinned = false }
            Action("Pinned · ${marks.size}", Icons.Rounded.PushPin, selected = pinned) { pinned = true }
            Space()
            Action("New word or area", Icons.Rounded.Add, selected = true, tint = Apricot) { desk.edit(null) }
        }
        if (pinned && marks.isEmpty()) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Words("Place a word over a surface, then tap Pin to remember it.", false, 23, 2, BlueGrey)
            }
        } else key(pinned, desk.language) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(if (pinned) marks else starter, key = { it.id }) { card ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Soft).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val room = RoomWords.room(card)
                        Icon(roomIcon(room), room, tint = Apricot, modifier = Modifier.size(30.dp))
                        Column(Modifier.weight(1f)) {
                            Text(card.term, fontSize = 23.sp, color = White)
                            Tag(room ?: if (card.imported) "Anki" else "My words")
                        }
                        Column(Modifier.weight(1.1f)) {
                            Text(card.translation, color = Mint, fontSize = 24.sp)
                            if (card.pinyin.isNotEmpty()) Tag(card.pinyin)
                        }
                        if (desk.placedId == card.id) Action("Detach", Icons.Rounded.LinkOff, compact = true) { desk.detach() }
                        Action("Use as template", Icons.Rounded.Edit, compact = true) { desk.edit(card) }
                        Action(when {
                            desk.placedId == card.id -> "Move"
                            card.id in desk.pins -> "Find"
                            else -> "Place"
                        }, Icons.Rounded.Place, selected = true) {
                            if (card.id in desk.pins && desk.placedId != card.id) desk.focus(card.id) else desk.place(card)
                        }
                    }
                }
            }
        }
    }
}
