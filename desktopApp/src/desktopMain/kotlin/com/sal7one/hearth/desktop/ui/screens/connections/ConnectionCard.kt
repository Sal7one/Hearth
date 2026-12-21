package com.sal7one.hearth.desktop.ui.screens.connections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sal7one.hearth.desktop.ui.components.ButtonSize
import com.sal7one.hearth.desktop.ui.components.ButtonTone
import com.sal7one.hearth.desktop.ui.components.Chip
import com.sal7one.hearth.desktop.ui.components.ChipTone
import com.sal7one.hearth.desktop.ui.components.HearthButton
import com.sal7one.hearth.desktop.ui.components.HearthCard
import com.sal7one.hearth.desktop.ui.components.HearthTextField
import com.sal7one.hearth.desktop.ui.screens.settings.FormRow
import com.sal7one.hearth.desktop.ui.screens.settings.SettingsSelect
import com.sal7one.hearth.desktop.ui.screens.settings.SelectOption
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.desktop.runtime.DesktopCloudRoutes
import com.sal7one.hearth.desktop.ui.theme.HearthTheme
import com.sal7one.hearth.desktop.ui.theme.HearthType

/**
 * One cloud engine. Until it is the saved route for its stage it stays read-only:
 * editing an endpoint that nothing uses would just look like it took effect.
 */
@Composable
internal fun ConnectionCard(
    row: ConnectionRow,
    actions: ConnectionsActions,
    modifier: Modifier = Modifier,
) {
    val colors = HearthTheme.colors
    var endpoint by remember(row.engineId, row.selected, row.endpoint) { mutableStateOf(row.endpoint) }
    val fixed = DesktopCloudRoutes[row.engineId]?.takeIf { it.fixed }
    var model by remember(row.engineId, row.selected, row.model) {
        mutableStateOf(row.model.ifBlank { fixed?.engine?.defaultModel.orEmpty() })
    }
    var credentialId by remember(row.engineId, row.selected, row.credentialId) {
        mutableStateOf(if (fixed != null && !fixed.acceptsCredential(row.credentialId)) fixed.credentialId else row.credentialId)
    }
    var key by remember(row.engineId, row.selected, credentialId) { mutableStateOf("") }
    val credentialIssue = DesktopCloudRoutes.credentialIssue(row.engineId, endpoint.trim(), credentialId.trim())

    HearthCard(modifier, padding = 0.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.name, style = HearthType.h3.copy(fontSize = 15.sp), color = colors.text)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(row.stageLabel, tone = ChipTone.Neutral)
                    Chip(
                        if (row.selected) ConnectionsCopy.IN_USE else ConnectionsCopy.NOT_IN_USE,
                        tone = if (row.selected) ChipTone.Accent else ChipTone.Neutral,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    row.unavailableReason ?: fixed?.engine?.defaultEndpoint ?: row.endpoint,
                    style = HearthType.monoSmall,
                    color = if (row.available) colors.muted else colors.err,
                    maxLines = if (row.available) 1 else 4,
                )
            }
            if (!row.selected) {
                Spacer(Modifier.width(10.dp))
                HearthButton(
                    ConnectionsCopy.USE,
                    onClick = { actions.onActivate(row.engineId) },
                    tone = ButtonTone.Secondary,
                    size = ButtonSize.Small,
                    enabled = row.available,
                )
            }
        }

        if (row.selected) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                val official = DesktopCloudRoutes[row.engineId]?.engine?.defaultEndpoint
                if (row.engineId == "openai-tts" && (endpoint.isBlank() || endpoint == official)) {
                    Text("OpenAI retires these speech models on January 6, 2027. Choose another voice provider after that date.",
                        color = colors.muted, style = HearthType.small)
                }
                if (fixed == null) FormRow(label = ConnectionsCopy.ENDPOINT, hint = ConnectionsCopy.ENDPOINT_HINT) {
                    HearthTextField(endpoint, { endpoint = it }, "https://api.example.com/v1")
                } else {
                    val provider = fixed.provider.label
                    Text(when (row.stage) {
                        PipelineStage.STT -> "Sends short audio clips to $provider. Ask everyone before sharing their speech."
                        PipelineStage.TRANSLATION -> "Sends text to $provider for translation. Enter a chat model ID."
                        PipelineStage.TTS -> "Read aloud sends text to $provider. Choose a voice in Voices."
                    }, color = colors.muted, style = HearthType.small)
                }
                FormRow(label = ConnectionsCopy.MODEL, hint = ConnectionsCopy.MODEL_HINT) {
                    if (fixed == null || fixed.customModel) HearthTextField(model, { model = it }, "model-name")
                    else SettingsSelect(model, fixed.models.map { SelectOption(it, it) }, { model = it })
                }
                FormRow(label = ConnectionsCopy.CREDENTIAL, hint = if (fixed == null) ConnectionsCopy.CREDENTIAL_HINT
                    else "Use a dedicated key for this stage or your ${fixed.provider.label} environment variable.") {
                    if (fixed == null) HearthTextField(credentialId, { credentialId = it }, "openai-main or env:OPENAI_API_KEY")
                    else SettingsSelect(credentialId, listOf(SelectOption(fixed.credentialId, "Secure store"),
                        SelectOption(fixed.envKey, fixed.envKey)), { credentialId = it })
                    if (credentialIssue != null) Text(credentialIssue, color = colors.err, style = HearthType.small)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HearthButton(
                            ConnectionsCopy.SAVE,
                            onClick = { actions.onSave(row.engineId, fixed?.engine?.defaultEndpoint ?: endpoint.trim(), model.trim(), credentialId.trim()) },
                            enabled = credentialIssue == null,
                            tone = ButtonTone.Primary,
                            size = ButtonSize.Small,
                        )
                        if (row.hasCredential && credentialId == row.credentialId) {
                            Chip(ConnectionsCopy.KEY_SAVED, tone = ChipTone.Ok)
                        }
                    }
                }
                if (credentialIssue == null && !credentialId.trim().startsWith("env:")) FormRow(label = ConnectionsCopy.KEY, hint = ConnectionsCopy.KEY_HINT, showDivider = false) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HearthTextField(
                            value = key,
                            onValueChange = { key = it },
                            placeholder = if (fixed == null) "sk-…" else "${fixed.provider.label} API key",
                            modifier = Modifier.weight(1f),
                            secret = true,
                        )
                        Spacer(Modifier.width(8.dp))
                        HearthButton(
                            ConnectionsCopy.SAVE_KEY,
                            onClick = {
                                val id = credentialId.trim().ifBlank { "${row.stage.name.lowercase()}-${row.engineId}" }
                                actions.onSaveKey(id, key)
                                key = ""
                            },
                            tone = ButtonTone.Secondary,
                            size = ButtonSize.Small,
                            enabled = key.isNotBlank(),
                        )
                        Spacer(Modifier.width(8.dp))
                        HearthButton(
                            ConnectionsCopy.FORGET_KEY,
                            onClick = { actions.onForgetKey(credentialId.trim()) },
                            tone = ButtonTone.Danger,
                            size = ButtonSize.Small,
                            enabled = row.hasCredential && credentialId == row.credentialId,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}
