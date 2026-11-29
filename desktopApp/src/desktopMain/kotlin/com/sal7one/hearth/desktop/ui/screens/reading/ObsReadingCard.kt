package com.sal7one.hearth.desktop.ui.screens.reading

import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sal7one.hearth.desktop.ui.components.*
import com.sal7one.hearth.desktop.ui.theme.HearthTheme
import com.sal7one.hearth.desktop.ui.theme.HearthType
import com.sal7one.hearth.integration.ObsScreenshotClient
import java.awt.image.BufferedImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ObsReadingCard(
    enabled: Boolean,
    activeSource: String?,
    onStart: (ObsScreenshotClient, String, Boolean) -> Unit,
    onSnapshot: (BufferedImage, String, Boolean) -> Unit,
) {
    var port by remember { mutableStateOf("4455") }
    var password by remember { mutableStateOf("") }
    var sources by remember { mutableStateOf(emptyList<String>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    var lowerThird by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val start by rememberUpdatedState(onStart)
    val snapshot by rememberUpdatedState(onSnapshot)

    fun capture(continuous: Boolean) {
        val input = selected ?: return
        val crop = lowerThird
        busy = true
        issue = null
        scope.launch {
            var client: ObsScreenshotClient? = null
            try {
                client = ObsScreenshotClient.connect(port.toIntOrNull() ?: 0, password)
                if (continuous) {
                    start(client, input, crop)
                    client = null
                } else {
                    snapshot(client.screenshot(input), input, crop)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                issue = error.message ?: "Could not read the OBS input"
            } finally {
                client?.close()
                busy = false
            }
        }
    }

    HearthCard(Modifier.fillMaxWidth(), padding = 16.dp) {
        Text("Connect to OBS", style = HearthType.h3, color = HearthTheme.colors.text)
        if (activeSource != null) {
            Text("Reading $activeSource", style = HearthType.small, color = HearthTheme.colors.muted)
        } else {
            Spacer(Modifier.height(8.dp))
            Text("In OBS, enable the server in Tools → WebSocket Server Settings.",
                style = HearthType.small, color = HearthTheme.colors.muted)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(port, {
                    port = it.filter(Char::isDigit).take(5)
                    sources = emptyList()
                    selected = null
                }, label = { Text("Local port") }, singleLine = true, enabled = !busy, modifier = Modifier.width(110.dp))
                OutlinedTextField(password, { password = it.take(1024) }, label = { Text("OBS password") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy)
                HearthButton(if (busy) "Connecting…" else "Find OBS inputs", {
                    busy = true
                    issue = null
                    scope.launch {
                        try {
                            ObsScreenshotClient.connect(port.toIntOrNull() ?: 0, password).use { client ->
                                sources = client.inputs()
                                selected = selected?.takeIf { it in sources } ?: sources.firstOrNull()
                                if (sources.isEmpty()) issue = "Add a capture input in OBS, then find inputs again."
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            sources = emptyList()
                            selected = null
                            issue = error.message ?: "Could not list OBS inputs"
                        } finally {
                            busy = false
                        }
                    }
                }, size = ButtonSize.Medium, enabled = !busy)
                if (sources.isNotEmpty()) {
                    Box {
                        HearthButton(selected ?: "Choose input", { picker = true }, size = ButtonSize.Small,
                            tone = ButtonTone.Secondary, enabled = !busy)
                        DropdownMenu(picker, { picker = false }) {
                            sources.forEach { input ->
                                DropdownMenuItem(text = { Text(input) }, onClick = { selected = input; picker = false })
                            }
                        }
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(lowerThird, { lowerThird = it }, enabled = !busy)
                        Text("Read bottom third", style = HearthType.small, color = HearthTheme.colors.text)
                    }
                    val canCapture = enabled && !busy && selected != null
                    HearthButton("Watch OBS input", { capture(continuous = true) }, enabled = canCapture, size = ButtonSize.Small)
                    HearthButton("Read one frame", { capture(continuous = false) },
                        tone = ButtonTone.Secondary, enabled = canCapture, size = ButtonSize.Small)
                }
            }
            issue?.let { Banner(it, tone = BannerTone.Err) }
        }
    }
}
