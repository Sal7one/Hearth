package com.sal7one.hearth.desktop.ui.screens.reading

import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sal7one.hearth.core.vision.OcrRect
import com.sal7one.hearth.core.vision.RelativeReadingArea
import com.sal7one.hearth.desktop.DesktopReadingState
import com.sal7one.hearth.desktop.data.DesktopObsCrops
import com.sal7one.hearth.desktop.ui.components.*
import com.sal7one.hearth.desktop.ui.theme.HearthTheme
import com.sal7one.hearth.desktop.ui.theme.HearthType
import com.sal7one.hearth.integration.ObsScreenshotClient
import java.awt.image.BufferedImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class ObsInput(val port: Int, val name: String)
private data class ObsPreview(val input: ObsInput, val image: BufferedImage)
private enum class ObsReadAction { Preview, Watch, Snapshot }
private val bottomThird = checkNotNull(RelativeReadingArea.fromFractions(0f, 2f / 3f, 1f, 1f))

@Composable
internal fun ObsReadingCard(
    enabled: Boolean,
    activeSource: String?,
    crops: DesktopObsCrops,
    onCrop: (port: Int, input: String, area: RelativeReadingArea?) -> Unit,
    onStart: (ObsScreenshotClient, String, RelativeReadingArea?) -> Unit,
    onSnapshot: (BufferedImage, String, RelativeReadingArea?) -> Unit,
) {
    var port by remember { mutableStateOf("4455") }
    var password by remember { mutableStateOf("") }
    var sources by remember { mutableStateOf(emptyList<String>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var issue by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ObsPreview?>(null) }
    val scope = rememberCoroutineScope()
    val start by rememberUpdatedState(onStart)
    val snapshot by rememberUpdatedState(onSnapshot)
    val busy = pending != null
    val input = selected?.let { name -> port.toIntOrNull()?.takeIf { it in 1..65535 }?.let { ObsInput(it, name) } }
    val area = input?.let { crops.area(it.port, it.name) }
    val frame = preview?.takeIf { it.input == input }?.image
    val pixels = frame?.let { area?.pixels(it.width, it.height) }

    fun chooseArea(value: RelativeReadingArea?) {
        val source = input ?: return
        try {
            onCrop(source.port, source.name, value)
            issue = null
        } catch (error: IllegalArgumentException) {
            issue = error.message
        }
    }

    fun capture(action: ObsReadAction) {
        val source = input ?: return
        val secret = password
        pending = if (action == ObsReadAction.Preview) "Fetching an OBS preview…" else "Opening the OBS input…"
        issue = null
        scope.launch {
            var client: ObsScreenshotClient? = null
            try {
                client = ObsScreenshotClient.connect(source.port, secret)
                when (action) {
                    ObsReadAction.Preview -> preview = ObsPreview(source, client.screenshot(source.name))
                    ObsReadAction.Watch -> {
                        start(client, source.name, area)
                        client = null
                    }
                    ObsReadAction.Snapshot -> snapshot(client.screenshot(source.name), source.name, area)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                issue = error.message ?: "Could not read the OBS input"
            } finally {
                client?.close()
                pending = null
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
                    preview = null
                    issue = null
                }, label = { Text("Local port") }, singleLine = true, enabled = !busy, modifier = Modifier.width(110.dp))
                OutlinedTextField(password, { password = it.take(1024) }, label = { Text("OBS password") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy)
                HearthButton("Find OBS inputs", {
                    val localPort = port.toIntOrNull() ?: 0
                    val secret = password
                    pending = "Looking for OBS inputs…"
                    issue = null
                    scope.launch {
                        try {
                            ObsScreenshotClient.connect(localPort, secret).use { client ->
                                sources = client.inputs()
                                selected = selected?.takeIf { it in sources } ?: sources.firstOrNull()
                                if (sources.isEmpty()) issue = "Add a capture input in OBS, then find inputs again."
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            sources = emptyList()
                            selected = null
                            preview = null
                            issue = error.message ?: "Could not list OBS inputs"
                        } finally {
                            pending = null
                        }
                    }
                }, size = ButtonSize.Large, enabled = !busy)
            }
            if (sources.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        HearthButton(selected ?: "Choose input", { picker = true }, size = ButtonSize.Large,
                            tone = ButtonTone.Secondary, enabled = !busy)
                        DropdownMenu(picker, { picker = false }) {
                            sources.forEach { input ->
                                DropdownMenuItem(text = { Text(input) }, onClick = {
                                    if (input != selected) {
                                        selected = input
                                        preview = null
                                        issue = null
                                    }
                                    picker = false
                                })
                            }
                        }
                    }
                    HearthButton(if (frame == null) "Preview input" else "Refresh preview", {
                        capture(ObsReadAction.Preview)
                    }, tone = ButtonTone.Secondary, size = ButtonSize.Large, enabled = !busy && input != null)
                }
                if (frame != null) {
                    Spacer(Modifier.height(10.dp))
                    ObsCropPreview(frame, pixels, selecting = !busy) { chooseArea(it) }
                    Spacer(Modifier.height(8.dp))
                    Text("Drag around the text you want to read. Hearth saves the crop for this input.",
                        style = HearthType.small, color = HearthTheme.colors.muted)
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HearthButton("Whole frame", { chooseArea(null) }, enabled = !busy && area != null,
                        size = ButtonSize.Large, tone = ButtonTone.Secondary)
                    HearthButton("Bottom third", { chooseArea(bottomThird) }, enabled = !busy && area != bottomThird,
                        size = ButtonSize.Large, tone = ButtonTone.Secondary)
                    if (area != null && area != bottomThird && frame == null) {
                        Text("Using saved crop", style = HearthType.small, color = HearthTheme.colors.muted)
                    }
                }
                val cropFits = frame == null || area == null || pixels != null
                if (!cropFits) Banner("Draw a larger crop for this input.", tone = BannerTone.Warn)
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val canCapture = enabled && !busy && input != null && cropFits
                    HearthButton("Watch OBS input", { capture(ObsReadAction.Watch) },
                        enabled = canCapture, size = ButtonSize.Large, tone = ButtonTone.Primary)
                    HearthButton("Read one frame", { capture(ObsReadAction.Snapshot) },
                        tone = ButtonTone.Secondary, enabled = canCapture, size = ButtonSize.Large)
                }
            }
            pending?.let { Text(it, style = HearthType.small, color = HearthTheme.colors.muted) }
            issue?.let { Banner(it, tone = BannerTone.Err) }
        }
    }
}

@Composable
internal fun ObsCropPreview(
    frame: BufferedImage,
    pixels: OcrRect?,
    selecting: Boolean,
    onCrop: (RelativeReadingArea) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val previewHeight = (maxWidth * (frame.height.toFloat() / frame.width)).coerceIn(180.dp, 400.dp)
        PageImage(
            DesktopReadingState(image = frame, crop = pixels),
            original = true, selecting = selecting,
            onCrop = { rect -> RelativeReadingArea.fromPixels(rect, frame.width, frame.height)?.let(onCrop) },
            modifier = Modifier.fillMaxWidth().height(previewHeight).semantics {
                contentDescription = "OBS source preview. Drag to select a reading area."
            },
        )
    }
}
