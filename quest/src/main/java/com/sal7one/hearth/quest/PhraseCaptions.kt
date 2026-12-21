package com.sal7one.hearth.quest

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal data class ShortCaption(val original: String, val translation: String?)

internal fun lookupPhrase(english: String, language: String, cards: List<WordCard>): String? {
    fun key(text: String) = text.trim().trimEnd('.', '!', '?').lowercase()
    val phrase = key(english)
    if (phrase.isBlank()) return null
    val saved = cards.filter { it.targetLanguage == language && key(it.term) == phrase }
    if (saved.isNotEmpty()) return saved.map { it.translation }.distinct().singleOrNull()
    for (word in RoomWords.forLanguage(language)) {
        if (key(word.term) == phrase) return word.translation
        if (RoomWords.englishExample(word)?.let(::key) == phrase) return word.example
    }
    return null
}

/** Each display is a separate, time-limited opt-in. Speech never submits a network request. */
@Composable internal fun PhraseCaptions(desk: QuestDesk) {
    val context = LocalContext.current
    val mic = remember(context) { TutorMic(context) }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val cards = desk.store?.cards?.collectAsState()?.value.orEmpty()
    var draft by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    val epoch = desk.sessionEpoch
    val current = desk.caption
    DisposableEffect(epoch) { onDispose { mic.stop(); desk.people.resetSpeech() } }
    LaunchedEffect(mic.listening) {
        desk.people.listening = mic.listening
        if (!mic.listening && desk.caption == null) {
            desk.room.speechWindow(false)
            desk.people.estimate = null
        }
    }
    LaunchedEffect(generation, epoch) {
        if (desk.caption != null) {
            delay(20_000)
            desk.caption = null
            desk.people.estimate = null
        }
    }

    fun display(text: String, translated: String? = lookupPhrase(text, desk.language, cards)) {
        focus.clearFocus()
        mic.stop()
        desk.status = ""
        draft = text.trim().take(WordCards.MAX_TERM)
        desk.caption = ShortCaption(draft, translated)
        generation++
    }

    Column(Modifier.fillMaxWidth().padding(top = 12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Bar {
            OutlinedTextField(draft, {
                draft = it.take(WordCards.MAX_TERM)
                desk.caption = null
                desk.status = ""
                mic.stop()
            }, Modifier.weight(1f), singleLine = true, enabled = !mic.listening && !waiting,
                label = { Text("Short English phrase") }, textStyle = TextStyle(fontSize = 23.sp))
            Action(if (mic.listening) "Cancel" else "Speak", if (mic.listening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                enabled = !waiting) {
                desk.status = ""
                desk.caption = null
                desk.people.estimate = null
                if (mic.listening) mic.stop() else mic.listen("en", desk.room::requestMic, desk.room::speechWindow) {
                    if (desk.sessionEpoch == epoch) display(it.take(WordCards.MAX_TERM))
                }
            }
            Action("Show", Icons.Rounded.Subtitles, selected = true,
                enabled = draft.isNotBlank() && !mic.listening && !waiting) {
                desk.people.estimate = null
                display(draft)
            }
        }
        SpeakerChoices(desk)
        if (current == null) {
            Tag(mic.status.ifBlank { "Speak once or type, then tap Show. Try “cup” or “Where is my cup?”" })
            Tag(if (desk.people.placed.isEmpty()) "Open Room → People to add spatial name tags."
                else "Face follow estimates one speaking seat during speech. Select a name to override it.")
        } else {
            Words(current.original, false, desk.font, 5)
            if (current.translation != null) Words(current.translation, desk.language == "ar", desk.font, 6, Mint)
            else Words("No exact match in your local words.", false, 19, color = Apricot)
            Bar {
                Space()
                val service = desk.translator
                if (service != null && current.translation == null) {
                    Action(if (waiting) "Translating…" else "Translate", Icons.Rounded.Translate, enabled = !waiting) {
                        waiting = true
                        scope.launch {
                            try {
                                val translation = service.translate(current.original, desk.language)
                                ensureActive()
                                require(translation.isNotBlank() && translation.length <= WordCards.MAX_TRANSLATION)
                                if (epoch == desk.sessionEpoch && desk.caption === current) display(current.original, translation)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (error: Exception) {
                                desk.status = (error as? ServiceFailure)?.message ?: "Translation unavailable."
                            } finally { waiting = false }
                        }
                    }
                }
                Action("Make a card", Icons.Rounded.Sell) {
                    desk.edit(null)
                    desk.term = current.original
                    desk.translation = current.translation.orEmpty()
                }
                Action("Stop", Icons.Rounded.Stop, selected = true) { desk.caption = null }
                Space()
            }
        }
    }
}
