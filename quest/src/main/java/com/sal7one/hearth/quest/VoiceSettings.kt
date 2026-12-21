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

/** Voice output is independent of Scribe, including when the account uses separate scoped keys. */
@Composable internal fun VoiceSettings(desk: QuestDesk) {
    val factory = onlineVoices ?: return
    val saved = desk.voice.network
    var model by remember { mutableStateOf(factory.defaultModel) }
    var voice by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
        Bar {
            Text("ElevenLabs voice", color = White, fontSize = 27.sp)
            Tag("api.elevenlabs.io")
            Space()
            Action("Back", Icons.Rounded.Close) { token = ""; desk.show(Overlay.Plugins) }
        }
        Tag("Read aloud and Pip’s Auto voice send the spoken text to ElevenLabs. Charges may apply. Live subtitles stay silent.", Apricot)
        if (saved == null) {
            Bar {
                for (option in factory.models) {
                    val label = when (option) {
                        "eleven_flash_v2_5" -> "Flash 2.5"
                        "eleven_multilingual_v2" -> "Multilingual v2"
                        "eleven_v4" -> "Eleven v4"
                        "eleven_v3" -> "Eleven v3"
                        else -> option.removePrefix("eleven_").replace('_', ' ')
                    }
                    Action(label, selected = model == option) { model = option }
                }
            }
            Bar {
                Tag("Infinity")
                for ((name, id) in factory.choices) Action(name, selected = voice == id) { voice = id }
            }
            Bar {
                OutlinedTextField(voice, { voice = it.take(128) }, Modifier.weight(1f), singleLine = true,
                    label = { Text("Voice ID") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                OutlinedTextField(token, { token = it.take(1024) }, Modifier.weight(1f), singleLine = true,
                    label = { Text("ElevenLabs TTS key") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            }
        } else {
            val name = factory.choices.entries.find { it.value == saved.voice }?.key ?: saved.voice
            Tag("Active   ·   $name   ·   ${saved.model}", Mint)
        }
        Bar {
            Tag("Session only. Choose a voice available to your account.")
            Space()
            if (saved != null) Action("Use local voice", Icons.Rounded.LinkOff) {
                desk.voice.useNetwork(null)
                desk.show(Overlay.Plugins)
                desk.status = "ElevenLabs voice disconnected."
            } else Action("Enable voice", Icons.Rounded.Check, selected = true,
                enabled = voice.isNotBlank() && token.isNotBlank()) {
                try {
                    desk.voice.useNetwork(factory.connect(model, voice.trim(), token.trim()))
                    token = ""
                    desk.show(Overlay.Plugins)
                    desk.status = "ElevenLabs voice ready. No text sent yet."
                } catch (_: IllegalArgumentException) {
                    desk.status = "Check the ElevenLabs voice ID and TTS key."
                }
            }
        }
    }
}
