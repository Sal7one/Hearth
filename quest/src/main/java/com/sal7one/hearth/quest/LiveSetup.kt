package com.sal7one.hearth.quest

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun liveAssets(): Pair<Boolean, Boolean> {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val vosk = runCatching { "final.mdl" in context.assets.list("$SPEECH_ASSET/am").orEmpty() }.getOrDefault(false)
        vosk to LiveModel.bundled(context)
    }
}

internal enum class LivePreset(
    val title: String, val engine: String, val description: String,
    val provider: SpeechProvider? = null, val model: String? = provider?.defaultModel,
) {
    Headset("On headset", "Vosk Small · English",
        "No PC, account or key. Speech and translation run here. First use unpacks the models."),
    Stream("Live stream", "Scribe v3 Live",
        "ElevenLabs receives continuous audio, including nearby voices and silence. Charges may apply.",
        SpeechProvider.ElevenLabs),
    Clips("Short clips", "GPT Transcribe",
        "OpenAI receives short audio clips after speech or noise. Allow for a pause. Charges may apply.",
        SpeechProvider.OpenAI),
    Nemotron("OpenRouter", "Nemotron 3.5 ASR · 0.6B",
        "OpenRouter and its provider receive short audio clips. This route waits for pauses. Charges may apply.",
        SpeechProvider.OpenRouter, SpeechProvider.OpenRouter.cloud.sttModels.first { it.startsWith("nvidia/nemotron-") }),
    System("Meta speech", "Horizon OS recognizer",
        "Requires the headset’s on-device English recognizer. Brief gaps can occur between turns."),
}

/** Editing a preset is a draft. Only Apply changes the route. Start live remains a separate action. */
@Composable internal fun LiveSetup(desk: QuestDesk) {
    val (vosk, translation) = liveAssets()
    val choices = LivePreset.entries.filter { services != null || it.provider == null }
    var preset by remember {
        mutableStateOf(choices.find {
            it.provider == desk.live.provider && (it == LivePreset.System) == desk.live.useMeta &&
                it.model == it.provider?.let { provider -> desk.speech[provider]?.model }
        } ?: LivePreset.Headset)
    }
    var target by remember { mutableStateOf(desk.language) }
    var follow by remember { mutableStateOf(desk.live.follow) }
    var aim by remember { mutableStateOf(desk.headAim) }
    var bilingual by remember { mutableStateOf(desk.lines != Lines.Target) }
    var headset by remember { mutableStateOf(desk.live.headset) }
    var picking by remember { mutableStateOf(false) }
    val provider = preset.provider
    val existing = provider?.let { desk.speech[it] }?.takeIf { it.model == preset.model }
    var secret by remember(preset, desk.sessionEpoch) { mutableStateOf("") }
    var error by remember(preset) { mutableStateOf(false) }
    val local = preset == LivePreset.Headset
    val ready = if (headset == HeadsetSpeech.Vosk) vosk else headset in desk.speechLibrary?.installed.orEmpty()
    val missing = !translation || (local && !ready)
    if (picking) {
        SpeechPicker(desk, headset, vosk) { choice ->
            if (choice != null) headset = choice
            picking = false
        }
        return
    }
    val tint = if (provider == null) Mint else Apricot
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Bar {
            for (route in choices) Action(route.title, selected = route == preset,
                tint = if (route.provider == null) Mint else Apricot) {
                preset = route
            }
            Space()
            Action("Back", Icons.Rounded.Close, compact = true) { secret = ""; desk.show(null) }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().background(Soft.copy(alpha = .64f), RoundedCornerShape(24.dp))
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(if (provider == null) Icons.Rounded.GraphicEq else Icons.Rounded.Cloud, null, tint = tint)
                    Text(if (local) "${headset.title} · English" else preset.engine,
                        fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = White)
                }
                if (local) {
                    Action("Choose speech", Icons.Rounded.GraphicEq) { picking = true }
                    Tag(when (headset) {
                        HeadsetSpeech.Vosk -> preset.description
                        HeadsetSpeech.Nemotron -> "English drafts appear as you speak. Translation follows each finished phrase. Audio stays on the headset."
                        else -> "Runs on the headset. Pause between phrases for captions."
                    })
                } else Tag(preset.description)
                if (!translation) Tag("Install a Live build with the bundled models.", Apricot)
                else if (missing) Tag("Choose an installed speech model first.", Apricot)
                else if (provider == null) {
                    HorizontalDivider(color = Edge)
                    Tag("SMaLL-100 translates on this headset.", Mint)
                    Tag("Ask everyone first. Start live requests microphone access and, for face follow, camera access.")
                } else if (existing != null) {
                    Tag("${provider.name} key in memory · ${provider.host}", Mint)
                    Action("Forget key", Icons.Rounded.LinkOff) {
                        desk.speech.remove(provider)
                        if (desk.live.provider == provider) desk.live.provider = null
                    }
                } else {
                    OutlinedTextField(secret, { secret = it.take(1024); error = false }, Modifier.fillMaxWidth(),
                        singleLine = true, isError = error, label = { Text("${provider.name} API key") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
                    if (error) Tag("Check your ${provider.name} speech key.", Apricot)
                    else Tag(when (provider) {
                        SpeechProvider.OpenAI -> "Get a key at platform.openai.com/api-keys"
                        SpeechProvider.OpenRouter -> "Get a key at openrouter.ai/settings/keys"
                        SpeechProvider.ElevenLabs -> "ElevenLabs → Developers → API Keys"
                    }, tint)
                    Tag("${provider.host} · Cleared on headset removal")
                }
            }
            Column(Modifier.width(444.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Tag("English   →   ${languageNames.getValue(target)}   ·   SMaLL-100", Mint)
                Bar {
                    for ((code, name) in languageScripts) Action(name, selected = target == code) { target = code }
                }
                Bar {
                    Action("Face follow", Icons.Rounded.Face, selected = follow) { follow = true }
                    Action("Panel only", selected = !follow) { follow = false }
                }
                Bar {
                    Action("Bilingual", selected = bilingual) { bilingual = !bilingual }
                    Action("Head aim", Icons.Rounded.CenterFocusStrong, selected = aim) { aim = !aim }
                }
            }
        }
        Bar {
            Tag(if (follow) "Camera follows one visible face. It cannot tell who spoke." else "Camera off. Captions stay on the panel.", tint)
            Space()
            Action("Apply preset", Icons.Rounded.Check, selected = true, tint = tint,
                enabled = !desk.busy && !missing && (provider == null || existing != null || secret.isNotBlank())) {
                if (provider != null && existing == null) {
                    val connection = try {
                        requireNotNull(services).speech(provider, requireNotNull(preset.model), secret.trim())
                    } catch (_: IllegalArgumentException) {
                        error = true
                        return@Action
                    }
                    secret = ""
                    desk.speech[provider] = connection
                }
                desk.switchLanguage(target)
                desk.open(Page.Listen)
                desk.phraseMode = false
                desk.replay.stop()
                desk.setLiveFollow(follow)
                desk.lines = if (bilingual) Lines.Both else Lines.Target
                if (desk.headAim != aim) desk.toggleHeadAim()
                desk.live.provider = provider
                if (local) desk.chooseHeadsetSpeech(headset)
                desk.live.useMeta = preset == LivePreset.System
                desk.live.useService = false
                desk.status = if (provider == null) "Ready · Select Start live" else "Key checked on first use"
            }
        }
    }
}
