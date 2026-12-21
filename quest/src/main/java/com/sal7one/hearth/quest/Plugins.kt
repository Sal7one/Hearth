package com.sal7one.hearth.quest

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun interface LabelTranslator {
    suspend fun translate(english: String, language: String): String
}

internal class ServiceFailure(message: String) : Exception(message)

internal enum class SpeechProvider(val defaultModel: String, val host: String) {
    OpenAI("gpt-transcribe", "api.openai.com"),
    OpenRouter("openai/whisper-large-v3-turbo", "openrouter.ai"),
    ElevenLabs("scribe_v3_live", "api.elevenlabs.io"),
}

/** Session-only credentials stay in the connected client, never in Compose saved state. */
internal class SpeechConnection(val model: String, val input: (android.content.Context) -> LiveInput)

internal interface ServiceFactory {
    fun chat(endpoint: String, model: String, key: String): TutorConversation
    fun labels(endpoint: String, key: String): LabelTranslator
    fun speech(provider: SpeechProvider, model: String, key: String): SpeechConnection
}

@Composable internal fun Plugins(desk: QuestDesk, cards: List<WordCard>) {
    val incoming = desk.snapshot
    val count = cards.count { it.imported }
    val ready = !desk.busy && desk.store != null
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
        if (incoming != null) {
            val target = languageNames.getValue(incoming.language)
            val existing = desk.store?.cards?.collectAsState()?.value.orEmpty()
                .filter { it.imported && it.targetLanguage == incoming.language }
            val ids = incoming.cards.map { it.id }.toSet()
            val removed = existing.count { it.id !in ids }
            Words(when (ids.size) {
                0 -> "Clear $target imports?"
                1 -> "Use 1 $target note from Anki?"
                else -> "Use ${ids.size} $target notes from Anki?"
            }, false, 31)
            Words("${existing.size} existing imports · $removed will be removed with their pins.", false, 22, 2, Apricot)
            Words("Matching notes keep their progress. Your own cards and other languages stay as they are.",
                false, 21, 2, BlueGrey)
            Bar {
                Space()
                Action("Cancel", enabled = ready) { desk.snapshot = null }
                Action(if (ids.isEmpty()) "Clear imports" else "Use this deck", selected = true,
                    tint = if (removed > 0) Apricot else Mint, enabled = ready) { desk.applyDeck(incoming) }
                Space()
            }
        } else {
            Bar {
                Text("Anki", color = Mint, fontSize = 26.sp)
                Tag("$count ${if (count == 1) "note" else "notes"} in ${desk.target}")
                Space()
                if (count > 0) Action("Clear", enabled = ready) { desk.snapshot = AnkiSnapshot(desk.language, emptyList()) }
                Action("Import file", Icons.Rounded.FileOpen, selected = true, enabled = ready) { desk.room.chooseDeck() }
            }
            Tag("Export a deck with the Hearth add-on for Anki. Import its JSON file to refresh one language. Edit the originals in Anki or copy a note to make your own card.")
            HorizontalDivider(color = Edge)
            Bar {
                Text("Tutor & translation", color = Mint, fontSize = 26.sp)
                Space()
                if (onlineVoices != null) Action("ElevenLabs voice", Icons.Rounded.RecordVoiceOver,
                    selected = desk.voice.network != null, tint = Apricot) { desk.show(Overlay.Voice) }
                if (services != null) Action("Configure", Icons.Rounded.Tune) { desk.show(Overlay.Services) }
                else Tag("Available in Hearth Quest +", Apricot)
            }
            Tag(if (services == null) "This build works offline. Pip’s lessons, daily games and the Anki importer are included."
                else "Choose a reading voice here. For speech recognition, select OpenAI, OpenRouter or ElevenLabs in Listen.")
            Bar {
                Space()
                Action("Done", Icons.Rounded.Check, selected = true) { desk.show(null) }
            }
        }
    }
}

@Composable internal fun Services(desk: QuestDesk) {
    val factory = services ?: return
    var chat by remember { mutableStateOf(desk.page != Page.Listen) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Bar {
            Action("Free chat", selected = chat) { chat = true }
            Action("LibreTranslate", selected = !chat) { chat = false }
            Space()
            Action("Done", Icons.Rounded.Check) { desk.show(null) }
        }
        key(chat) {
            val enabled = if (chat) desk.conversation != null else desk.translator != null
            var url by remember { mutableStateOf("") }
            var model by remember { mutableStateOf("") }
            var token by remember { mutableStateOf("") }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Tag(if (chat) "Send shares the last 10 chat messages and your new reply. Choose a trusted chat completions endpoint."
                    else "Translate sends text to LibreTranslate. Choosing it in Live sends each final English line. Enter the root URL without /translate.")
                if (!enabled) {
                    OutlinedTextField(url, { url = it.take(512); token = "" }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(if (chat) "Full HTTPS URL ending in /chat/completions" else "HTTPS API root") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    Bar {
                        if (chat) OutlinedTextField(model, { model = it.take(128) }, Modifier.weight(1f),
                            singleLine = true, label = { Text("Model ID") })
                        OutlinedTextField(token, { token = it.take(1024) }, Modifier.weight(1f), singleLine = true,
                            label = { Text("Optional API key") }, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    }
                }
            }
            Bar {
                Tag("Session only · Your provider may charge for requests.", Apricot)
                Space()
                if (enabled) Action("Disconnect", Icons.Rounded.LinkOff) {
                    if (chat) desk.conversation = null else {
                        desk.translator = null
                        desk.live.useService = false
                    }
                    desk.status = "Disconnected."
                } else Action("Enable", Icons.Rounded.Link, selected = true,
                    enabled = url.isNotBlank() && (!chat || model.isNotBlank())) {
                    try {
                        if (chat) desk.conversation = factory.chat(url.trim(), model.trim(), token.trim())
                        else desk.translator = factory.labels(url.trim(), token.trim())
                        token = ""
                        desk.status = "Enabled for this session. No request sent yet."
                    } catch (_: Exception) {
                        desk.status = "Check the HTTPS URL, model and key. Remove any URL credentials, query or fragment."
                    }
                }
            }
        }
    }
}
