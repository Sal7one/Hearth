package com.sal7one.hearth.quest

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp
import com.sal7one.hearth.core.providers.CloudProvider

/** Reading voices have their own session. Changing providers discards any unfinished key entry. */
@Composable internal fun VoiceSettings(desk: QuestDesk) {
    val factory = onlineVoices ?: return
    val saved = desk.voice.network
    var provider by remember { mutableStateOf(saved?.provider ?: CloudProvider.ELEVENLABS) }
    val active = saved?.takeIf { it.provider == provider }
    var model by remember(provider) { mutableStateOf(active?.model ?: provider.ttsModels.first()) }
    var voice by remember(provider) { mutableStateOf(active?.voice ?: provider.defaultVoice) }
    var token by remember(provider) { mutableStateOf("") }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
        Bar {
            Text("Reading voice", color = White, fontSize = 27.sp)
            for (option in CloudProvider.entries.filter { it.ttsModels.isNotEmpty() }) {
                Action(option.label, selected = provider == option, tint = Apricot) { provider = option }
            }
            Space()
            Action("Back", Icons.Rounded.Close) { token = ""; desk.show(Overlay.Plugins) }
        }
        Tag("If enabled, Read aloud and Pip’s Auto voice send text to ${provider.label} for AI speech. Charges may apply.", Apricot)
        Bar {
            Tag("Model")
            for (option in provider.ttsModels) {
                val label = when (option) {
                    "eleven_flash_v2_5" -> "Flash 2.5"
                    "eleven_multilingual_v2" -> "Multilingual v2"
                    "eleven_v4" -> "Eleven v4"
                    "eleven_v3" -> "Eleven v3"
                    else -> option
                }
                Action(label, selected = model == option) {
                    model = option
                    val choices = provider.voiceOptions(option).values
                    if (provider != CloudProvider.ELEVENLABS && voice !in choices) {
                        voice = provider.defaultVoice.takeIf { it in choices } ?: choices.firstOrNull().orEmpty()
                    }
                }
            }
        }
        key(provider, model) {
            VoiceChoices(provider.voiceOptions(model), voice) { voice = it }
        }
        Bar {
            if (provider == CloudProvider.ELEVENLABS) {
                OutlinedTextField(voice, { voice = it.take(200) }, Modifier.weight(1f), singleLine = true,
                    label = { Text("Voice ID") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            }
            if (active == null) {
                OutlinedTextField(token, { token = it.take(1024) }, Modifier.weight(1f), singleLine = true,
                    label = { Text("${provider.label} TTS key") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            } else {
                val name = provider.voiceOptions(active.model).entries.find { it.value == active.voice }?.key
                Tag("Active  ·  ${name ?: "Custom voice"}", Mint)
                Space()
            }
            Tag(provider.root.removePrefix("https://").substringBefore('/'))
        }
        Bar {
            Tag(if (provider == CloudProvider.OPENAI) "Session only  ·  Models retire Jan 6, 2027."
                else "Session only  ·  Live subtitles stay silent.")
            Space()
            if (saved != null) Action("Use local voice", Icons.Rounded.LinkOff) {
                token = ""
                desk.voice.useNetwork(null)
                desk.show(Overlay.Plugins)
                desk.status = "${saved.provider.label} voice disconnected."
            }
            val ready = if (active == null) token.isNotBlank() else active.model != model || active.voice != voice.trim()
            Action(if (active == null) "Enable voice" else "Save voice", Icons.Rounded.Check, selected = true,
                enabled = voice.isNotBlank() && ready) {
                try {
                    val connection = active?.reselect?.invoke(model, voice.trim())
                        ?: factory.connect(provider, model, voice.trim(), token.trim())
                    desk.voice.useNetwork(connection)
                    token = ""
                    desk.show(Overlay.Plugins)
                    desk.status = "${provider.label} is ready for Read aloud and Pip."
                } catch (_: IllegalArgumentException) {
                    desk.status = "Check the ${provider.label} voice and TTS key."
                }
            }
        }
    }
}

// Four choices at a time keep the longest Gemini names tappable with a controller.
@Composable private fun VoiceChoices(options: Map<String, String>, selected: String, onPick: (String) -> Unit) {
    val pages = options.entries.chunked(4)
    if (pages.isEmpty()) return
    var page by remember { mutableIntStateOf(options.values.indexOf(selected).coerceAtLeast(0) / 4) }
    Bar {
        Tag(if (pages.size == 1) "Voice" else "Voice  ${page + 1}/${pages.size}")
        if (pages.size > 1) Action("Previous voices", Icons.Rounded.ChevronLeft, compact = true,
            enabled = page > 0) { page-- }
        for ((name, id) in pages[page]) Action(name, selected = selected == id) { onPick(id) }
        if (pages.size > 1) Action("Next voices", Icons.Rounded.ChevronRight, compact = true,
            enabled = page < pages.lastIndex) { page++ }
    }
}
