package com.sal7one.hearth.quest

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val dark = Color(0xFF101827)
private val teal = Color(0xFF94EFDC)
private val peach = Color(0xFFFFBF90)
private val cloud = Color(0xFFBAC9DE)
private val slate = Color(0xFF233247)
private val snow = Color(0xFFF6FAFF)

@Composable private fun TutorButton(
    title: String, color: Color = slate, icon: ImageVector? = null, onlyIcon: Boolean = false,
    enabled: Boolean = true, onTap: () -> Unit,
) {
    val foreground = if (!enabled) Color(0xFF96A7BD) else if (color == slate) snow else dark
    Row(Modifier.heightIn(min = 52.dp).clip(CircleShape).background(if (enabled) color else slate)
        .clickable(enabled = enabled, onClick = onTap).padding(horizontal = if (onlyIcon) 13.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        icon?.let { Icon(it, if (onlyIcon) title else null, Modifier.size(26.dp), tint = foreground) }
        if (!onlyIcon) Text(title, color = foreground, fontSize = 20.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable private fun Phrase(phrase: TutorReply, language: String, answer: Boolean) {
    val size = if (answer) 23 else 32
    Text(phrase.text, color = if (answer) teal else snow, fontSize = size.sp,
        lineHeight = (size + 7).sp, fontWeight = FontWeight.SemiBold,
        style = TextStyle(textDirection = if (language == "ar") TextDirection.Rtl else TextDirection.Ltr))
    if (phrase.pronunciation.isNotBlank()) Text(phrase.pronunciation, color = peach, fontSize = 20.sp, lineHeight = 25.sp)
    Text(phrase.english, color = cloud, fontSize = 20.sp, lineHeight = 25.sp)
}

@Composable internal fun TutorPanel(
    language: String,
    voice: Pronunciation,
    requestMicrophone: () -> Unit,
    conversation: TutorConversation? = null,
    sessionEpoch: Int = 0,
    onMood: (PipMood) -> Unit = {},
) = key(language, conversation) {
    val context = LocalContext.current
    val mic = remember(context) { TutorMic(context) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val speaking by voice.playing.collectAsState()
    var autoVoice by remember { mutableStateOf(false) }
    var scene by remember { mutableStateOf(TutorScene.Cafe) }
    var turn by remember { mutableStateOf(tutorLesson(language, scene)) }
    var replies by remember { mutableIntStateOf(0) }
    var draft by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(emptyList<TutorMessage>()) }
    var request by remember { mutableStateOf<Job?>(null) }
    val chat = scene == TutorScene.Chat
    val complete = !chat && turn.options.isEmpty()
    val busy = request != null
    val scroll = rememberScrollState()

    fun interrupt() {
        request?.cancel()
        request = null
        mic.stop()
        voice.stop()
    }

    DisposableEffect(sessionEpoch, voice) { onDispose { interrupt() } }
    val mood = when {
        mic.listening -> PipMood.Listen
        busy -> PipMood.Think
        complete -> PipMood.Happy
        else -> PipMood.Idle
    }
    SideEffect { onMood(mood) }
    DisposableEffect(Unit) { onDispose { onMood(PipMood.Idle) } }
    LaunchedEffect(turn, scene) { scroll.scrollTo(0) }

    fun begin(next: TutorScene) {
        interrupt()
        focus.clearFocus()
        scene = next
        turn = tutorLesson(language, next)
        replies = 0
        draft = ""
        feedback = ""
        problem = ""
        history = emptyList()
    }

    fun advance(next: TutorTurn, tip: String) {
        draft = ""
        replies++
        turn = next
        feedback = tip
        if (autoVoice) voice.speak(next.prompt.text, language)
    }

    fun send(input: String) {
        val text = input.trim()
        if (text.isEmpty() || request != null) return
        interrupt()
        focus.clearFocus()
        problem = ""
        if (!chat) {
            val match = turn.match(text)
            if (match == null) {
                problem = if (language == "zh") "Try a full reply in Chinese or pinyin." else "Try the full phrase on one of the two cards."
                return
            }
            advance(match.next, "Nice!  “${match.phrase.text}”   ·   ${match.phrase.english}")
            return
        }
        // Only this explicit Send can share chat text. Dictation never calls the adapter.
        val adapter = conversation ?: return
        val messages = history.takeLast(10) + TutorMessage(true, text)
        val pending = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withTimeoutOrNull(30_000) {
                    withContext(Dispatchers.IO) { adapter.reply(language, messages) }
                }
                ensureActive()
                when {
                    result == null -> problem = "The tutor timed out. Your reply is still here."
                    result.text.isBlank() || result.english.isBlank() -> problem = "The tutor returned an incomplete reply."
                    else -> {
                        history = messages + TutorMessage(false, result.text)
                        advance(TutorTurn(result), result.feedback)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ServiceFailure) {
                ensureActive()
                problem = failure.message ?: "The tutor could not answer. Try sending again."
            } catch (_: Exception) {
                ensureActive()
                problem = "Couldn’t reach the tutor. Check your connection or try a lesson."
            } finally {
                if (request === coroutineContext[Job]) request = null
            }
        }
        request = pending
        pending.start()
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.width(205.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            PipAvatar(speaking, mic.listening, busy, complete)
            Text("Pip", fontSize = 27.sp, fontWeight = FontWeight.SemiBold, color = peach)
            Spacer(Modifier.height(12.dp))
            TutorButton(if (speaking) "Stop" else "Hear Pip", teal,
                if (speaking) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                enabled = !mic.listening && !busy) {
                if (speaking) voice.stop() else voice.speak(turn.prompt.text, language)
            }
            Row(Modifier.height(55.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Auto voice", color = cloud, fontSize = 20.sp)
                Spacer(Modifier.width(8.dp))
                Switch(checked = autoVoice, onCheckedChange = { autoVoice = it; if (!it) voice.stop() })
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (item in TutorScene.entries) {
                    if (item == TutorScene.Chat && conversation == null) continue
                    TutorButton(item.title, if (scene == item) peach else slate) { if (scene != item) begin(item) }
                }
                Spacer(Modifier.weight(1f))
                Text(if (chat) "Server chat" else "$replies / 4 replies", color = cloud, fontSize = 20.sp)
                TutorButton("Restart", icon = Icons.Rounded.Refresh, onlyIcon = true) { begin(scene) }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                if (chat && history.isNotEmpty()) {
                    Text("You  ·  ${history[history.lastIndex - 1].text}", color = cloud, fontSize = 20.sp, lineHeight = 26.sp)
                }
                Column { Phrase(turn.prompt, language, answer = false) }
                if (complete) {
                    Text(if (scene == TutorScene.Cafe) "Order complete!" else "Trip planned!", fontSize = 24.sp, color = teal)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TutorButton("Try again") { begin(scene) }
                        val next = if (scene == TutorScene.Cafe) TutorScene.Trip else TutorScene.Cafe
                        TutorButton("Next · ${next.title}", teal) { begin(next) }
                    }
                } else if (!chat) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (option in turn.options) {
                            Row(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(slate)
                                .clickable { send(option.phrase.text) }.padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Phrase(option.phrase, language, answer = true) }
                                IconButton(onClick = { voice.speak(option.phrase.text, language) }, enabled = !mic.listening) {
                                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Hear ${option.phrase.english}", tint = cloud)
                                }
                            }
                        }
                    }
                } else if (feedback.isNotBlank()) {
                    Text(feedback, color = teal, fontSize = 20.sp, lineHeight = 26.sp)
                }
            }
            val notice = when {
                mic.status.isNotBlank() -> mic.status
                busy -> "Pip is thinking…"
                problem.isNotBlank() -> problem
                chat -> "Send shares chat text with your selected server."
                feedback.isNotBlank() -> feedback
                language == "zh" -> "Pick a reply or try typing pinyin."
                else -> "Pick a reply, say it or type it yourself."
            }
            Text(notice, fontSize = 20.sp, lineHeight = 24.sp, color = if (problem.isNotBlank()) peach else cloud)
            if (!complete) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = draft, onValueChange = {
                    if (it.length <= 320) draft = it
                    problem = ""
                    mic.stop()
                }, modifier = Modifier.weight(1f), singleLine = true, enabled = !busy && !mic.listening,
                    textStyle = TextStyle(color = snow, fontSize = 21.sp, textDirection = TextDirection.Content),
                    shape = RoundedCornerShape(17.dp),
                    placeholder = { Text("Your reply", color = cloud, fontSize = 20.sp) })
                TutorButton(if (mic.listening) "Cancel" else "Speak", if (mic.listening) peach else slate,
                    if (mic.listening) Icons.Rounded.Stop else Icons.Rounded.Mic, enabled = !busy) {
                    if (mic.listening) mic.stop() else {
                        voice.stop()
                        focus.clearFocus()
                        problem = ""
                        mic.listen(language, requestMicrophone) { text ->
                            if (text.length <= 320) draft = text
                            else mic.stop("That reply is too long. Try a shorter phrase.")
                        }
                    }
                }
                if (busy) TutorButton("Cancel", peach) { interrupt() }
                else TutorButton("Send", teal, enabled = draft.isNotBlank() && !mic.listening) { send(draft) }
            }
        }
    }
}
