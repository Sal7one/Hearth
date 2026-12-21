package com.sal7one.hearth.quest

import com.sal7one.hearth.core.providers.SCRIBE_REALTIME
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

@Composable internal fun SpeechSettings(desk: QuestDesk) {
    val factory = services ?: return
    val provider = desk.configureSpeech
    val saved = desk.speech[provider]
    var model by remember(provider) { mutableStateOf(saved?.model ?: provider.defaultModel) }
    var secret by remember(provider) { mutableStateOf("") }
    val router = provider == SpeechProvider.OpenRouter
    val scribe = provider == SpeechProvider.ElevenLabs
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
        Bar {
            Icon(Icons.Rounded.Cloud, null, tint = Apricot)
            Text("${provider.name} speech", color = White, fontSize = 27.sp)
            Tag(provider.host)
            Space()
            Action("Back", Icons.Rounded.Close) { secret = ""; desk.show(null) }
        }
        Tag((if (scribe) "Live streams all microphone audio to ElevenLabs, including nearby voices and silence. "
            else "Live sends short audio clips to ${provider.name}. Nearby voices and noise may be included. ") +
            "Ask everyone first. Charges and provider data policies apply.", Apricot)
        if (saved == null) {
            Bar {
                if (router) {
                    OutlinedTextField(model, { model = it.take(128) }, Modifier.weight(1f), singleLine = true,
                        label = { Text("OpenRouter speech model ID") })
                } else Text(model, color = Mint, fontSize = 20.sp)
                OutlinedTextField(secret, { secret = it.take(1024) }, Modifier.weight(1f), singleLine = true,
                    label = { Text("${provider.name} API key") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            }
            if (router) Bar {
                Action("Whisper Turbo", selected = model == provider.defaultModel) { model = provider.defaultModel }
                Action("Whisper 1", selected = model == "openai/whisper-1") { model = "openai/whisper-1" }
            }
            if (scribe) Bar {
                Action("Scribe v3 Live", selected = model == provider.defaultModel) { model = provider.defaultModel }
                Action("Scribe v2 Realtime", selected = model == SCRIBE_REALTIME) { model = SCRIBE_REALTIME }
            }
        } else {
            Tag("Model   ·   ${saved.model}", Mint)
        }
        Bar {
            Tag("Session key only. No request until you start Live.")
            Space()
            if (saved != null) Action("Disconnect", Icons.Rounded.LinkOff) {
                desk.speech.remove(provider)
                if (desk.live.provider == provider) desk.live.provider = null
                desk.show(null)
            }
            Action("Use ${provider.name}", Icons.Rounded.Check, selected = true,
                enabled = saved != null || (model.isNotBlank() && secret.isNotBlank())) {
                try {
                    val connection = saved ?: factory.speech(provider, model.trim(), secret.trim())
                    secret = ""
                    desk.speech[provider] = connection
                    desk.live.useMeta = false
                    desk.live.provider = provider
                    desk.show(null)
                } catch (_: IllegalArgumentException) {
                    desk.status = "Check the ${provider.name} speech model and API key."
                }
            }
        }
    }
}
