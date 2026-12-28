package com.sal7one.hearth.quest

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Installing a model and choosing what Live listens with are separate, explicit actions. */
@Composable internal fun SpeechPicker(
    desk: QuestDesk, current: HeadsetSpeech, vosk: Boolean, choose: (HeadsetSpeech?) -> Unit,
) {
    val library = desk.speechLibrary
    val working = library?.working
    var selected by remember { mutableStateOf(working ?: current) }
    var confirm by remember(selected) { mutableStateOf(false) }
    val pack = selected.profile?.let { selected.pack }
    val installed = if (pack == null) vosk else selected in library?.installed.orEmpty()
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Bar {
            for (choice in HeadsetSpeech.entries) {
                Action(choice.title, selected = choice == selected, enabled = working == null) {
                    selected = choice
                    library?.clearMessage()
                }
            }
            Space()
            Action("Close models", Icons.Rounded.Close, compact = true) { choose(null) }
        }
        Column(Modifier.weight(1f).fillMaxWidth().background(Soft.copy(alpha = .6f), RoundedCornerShape(24.dp))
            .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(pack?.label ?: "Vosk Small · English", fontSize = 25.sp, fontWeight = FontWeight.SemiBold, color = White)
            Tag(selected.hint, Mint)
            if (pack != null) {
                Tag("${(pack.bytes + 999_999) / 1_000_000} MB  ·  ${pack.license}  ·  ${pack.filename}")
                Tag(if (speechDownload == null) "Copy the file onto your headset, then import it. Hearth checks its SHA-256."
                    else "Import a file or download from Hugging Face. No API key. Hearth checks the SHA-256 before use.")
            } else Tag(if (vosk) "Ready offline. The model unpacks on first use."
                else "This build has no Vosk assets. Install a Live build or choose another model.")
            if (working != null) Tag("${working.title}  ·  ${library.percent}%  ·  Verifying model…", Mint)
            else if (confirm) Tag("Remove the installed model from this headset?", Apricot)
            else if (library != null && library.message.isNotBlank()) Tag(library.message, if (installed) Mint else Apricot)
        }
        Bar {
            when {
                working != null -> Action("Cancel transfer") { library.cancel() }
                pack == null -> Tag("No key or connection needed.")
                installed && library != null -> {
                    Action(if (confirm) "Confirm removal" else "Remove", tint = Apricot) {
                        if (confirm) {
                            library.change(selected, null)
                            confirm = false
                        } else confirm = true
                    }
                    if (confirm) Action("Keep") { confirm = false } else Tag("Installed on this headset", Mint)
                }
                else -> {
                    Action("Import GGUF", Icons.Rounded.FileOpen, enabled = library != null) {
                        desk.room.chooseSpeech(pack.id)
                    }
                    speechDownload?.let { download ->
                        Action("Download", Icons.Rounded.Download, enabled = library != null) {
                            library?.change(selected, download)
                        }
                    }
                }
            }
            Space()
            Action("Use model", Icons.Rounded.Check, selected = true,
                enabled = working == null && installed && !confirm) { choose(selected) }
        }
    }
}
