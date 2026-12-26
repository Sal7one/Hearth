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
import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineKind
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.core.TextTranslator
import com.sal7one.hearth.core.live.LiveTranslationFailure
import com.sal7one.hearth.core.providers.CloudProvider
import com.sal7one.hearth.core.providers.SCRIBE_LIVE

/** A label adapter can also translate live captions without a second client or credential. */
fun interface LabelTranslator : TextTranslator {
    val descriptor: EngineDescriptor
        get() = EngineDescriptor("libretranslate", "LibreTranslate", PipelineStage.TRANSLATION, EngineKind.CLOUD)
    val providerLabel: String get() = descriptor.name
    suspend fun translate(english: String, language: String): String

    override suspend fun translate(text: String, selection: EngineSelection, sourceLanguage: String, targetLanguage: String): String {
        require(sourceLanguage == "en")
        if (descriptor.kind == EngineKind.CLOUD && text.length > 3000) throw LiveTranslationFailure("Try a shorter sentence.")
        return try {
            translate(text, targetLanguage)
        } catch (error: ServiceFailure) {
            throw LiveTranslationFailure(error.message ?: "Translation service unavailable.")
        }
    }
}

internal class TranslationOption(
    val id: String, val label: String, val title: String, val endpoint: String,
    val hasRegion: Boolean = false, val optionalKey: Boolean = false,
)

internal class ServiceFailure(message: String) : Exception(message)

internal enum class SpeechProvider(val cloud: CloudProvider, val defaultModel: String = cloud.sttModels.first()) {
    OpenAI(CloudProvider.OPENAI),
    OpenRouter(CloudProvider.OPENROUTER),
    ElevenLabs(CloudProvider.ELEVENLABS, SCRIBE_LIVE);

    val host get() = cloud.root.removePrefix("https://").substringBefore('/')
}

/** Session-only credentials stay in the connected client, never in Compose saved state. */
internal class SpeechConnection(val model: String, val input: (android.content.Context) -> LiveInput)

internal interface ServiceFactory {
    val translations: List<TranslationOption>
    fun chat(endpoint: String, model: String, key: String): TutorConversation
    fun labels(endpoint: String, key: String, option: TranslationOption = translations.first(), region: String = ""): LabelTranslator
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
                if (onlineVoices != null) Action("Reading voice", Icons.Rounded.RecordVoiceOver,
                    selected = desk.voice.network != null, tint = Apricot) { desk.show(Overlay.Voice) }
                if (services != null) Action("Configure", Icons.Rounded.Tune) { desk.show(Overlay.Services) }
                else Tag("Available in Hearth Quest +", Apricot)
            }
            Tag(if (services == null) "This build works offline. Pip’s lessons, daily games and the Anki importer are included."
                else "Choose a voice for pronunciation and Pip. Set up speech recognition separately in Listen.")
            Bar {
                Space()
                Action("Done", Icons.Rounded.Check, selected = true) { desk.show(null) }
            }
        }
    }
}

@Composable internal fun Services(desk: QuestDesk) {
    val factory = services ?: return
    val options = factory.translations
    var selected by remember {
        mutableStateOf(if (desk.page == Page.Listen)
            options.find { it.title == desk.translator?.providerLabel } ?: options.first() else null)
    }
    val option = selected
    val chat = option == null
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Bar {
            Action("Free chat", selected = chat) { selected = null }
            Tag("Translation")
            for (choice in options) Action(choice.title, selected = option == choice) { selected = choice }
            Space()
            Action("Done", Icons.Rounded.Check) { desk.show(null) }
        }
        key(option, desk.sessionEpoch) {
            val enabled = if (option == null) desk.conversation != null else desk.translator?.providerLabel == option.title
            var tutor by remember { mutableStateOf<CloudProvider?>(null) }
            var url by remember { mutableStateOf(option?.endpoint.orEmpty()) }
            var model by remember { mutableStateOf("") }
            var region by remember { mutableStateOf("") }
            var token by remember { mutableStateOf("") }
            val optionalKey = if (option == null) tutor == null else option.optionalKey && url.trimEnd('/') != option.endpoint
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Tag(if (option == null) "Pip shares your reply and up to 10 recent messages when you press Send."
                    else "Translate sends text to ${option.label}. Using it in Live sends each final English line. Only trust a known API root with your key.")
                if (!enabled) {
                    if (chat) Bar {
                        for (provider in listOf(null, CloudProvider.OPENAI, CloudProvider.OPENROUTER)) {
                            Action(provider?.label ?: "Your PC / custom", selected = provider == tutor) {
                                if (tutor != provider) {
                                    token = ""
                                    tutor = provider
                                    url = provider?.let { "${it.root}/chat/completions" }.orEmpty()
                                    model = provider?.translationModel.orEmpty()
                                    desk.status = ""
                                }
                            }
                        }
                        if (tutor != null) Tag(url.substringAfter("https://").substringBefore('/'), Apricot)
                    }
                    if (tutor == null) OutlinedTextField(url, { url = it.take(512); token = "" }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(if (chat) "Full HTTPS URL ending in /chat/completions" else "HTTPS API root") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    Bar {
                        if (chat) OutlinedTextField(model, { model = it.take(128) }, Modifier.weight(1f),
                            singleLine = true, label = { Text("Model ID") })
                        if (option?.hasRegion == true) OutlinedTextField(region, { region = it.take(64) }, Modifier.weight(1f),
                            singleLine = true, label = { Text("Azure region (optional)") })
                        OutlinedTextField(token, { token = it.take(1024) }, Modifier.weight(1f), singleLine = true,
                            label = { Text(if (optionalKey) "Optional API key" else "${tutor?.label ?: option?.title} API key") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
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
                    enabled = url.isNotBlank() && (!chat || model.isNotBlank()) && (optionalKey || token.isNotBlank())) {
                    try {
                        if (option == null) desk.conversation = factory.chat(url.trim(), model.trim(), token.trim())
                        else {
                            desk.translator = factory.labels(url.trim(), token.trim(), option, region.trim())
                            desk.live.useService = false
                        }
                        token = ""
                        desk.status = "Enabled for this session. No request sent yet."
                    } catch (_: Exception) {
                        desk.status = "Check the HTTPS URL, key and ${if (chat) "model" else "provider settings"}. Remove URL credentials, query or fragment."
                    }
                }
            }
        }
    }
}
