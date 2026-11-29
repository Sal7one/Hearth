package com.sal7one.hearth.desktop.ui.screens.integrations

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sal7one.hearth.desktop.ui.components.Banner
import com.sal7one.hearth.desktop.ui.components.BannerTone
import com.sal7one.hearth.desktop.ui.components.ButtonSize
import com.sal7one.hearth.desktop.ui.components.ButtonTone
import com.sal7one.hearth.desktop.ui.components.Chip
import com.sal7one.hearth.desktop.ui.components.ChipTone
import com.sal7one.hearth.desktop.ui.components.HearthButton
import com.sal7one.hearth.desktop.ui.components.HearthCard
import com.sal7one.hearth.desktop.ui.components.PageHeader
import com.sal7one.hearth.desktop.ui.shell.PageScaffold
import com.sal7one.hearth.desktop.ui.theme.HearthTheme
import com.sal7one.hearth.desktop.ui.theme.HearthType

/**
 * Integrations. The server is started explicitly; nothing binds a port until the
 * operator presses Start, and the URLs shown are the ones it actually returned.
 */
@Composable
internal fun IntegrationsScreen(
    state: IntegrationsState,
    actions: IntegrationsActions,
    modifier: Modifier = Modifier,
    regionOverlayUrl: String? = null,
    onCopyRegions: () -> Unit = {},
    onOpenReading: () -> Unit = {},
    browserFirst: Boolean = false,
) {
    var advanced by remember { mutableStateOf(false) }
    PageScaffold(modifier, bottom = 40) {
        PageHeader(
            eyebrow = IntegrationsCopy.EYEBROW,
            title = IntegrationsCopy.TITLE,
            lede = IntegrationsCopy.LEDE,
            actions = {
                Chip(IntegrationsCopy.LOOPBACK, tone = ChipTone.Ok)
                HearthButton(
                    text = when {
                        state.busy && state.running -> IntegrationsCopy.STOPPING
                        state.busy -> IntegrationsCopy.STARTING
                        state.running -> IntegrationsCopy.STOP
                        else -> IntegrationsCopy.START
                    },
                    onClick = { if (state.running) actions.onStop() else actions.onStart() },
                    tone = if (state.running) ButtonTone.Secondary else ButtonTone.Primary,
                    size = ButtonSize.Small,
                    enabled = !state.busy,
                )
            },
        )

        IntegrationsStatusCard(state)
        Spacer(Modifier.height(16.dp))
        if (browserFirst) {
            BrowserIntegrationCard(state, actions)
            Spacer(Modifier.height(16.dp))
        }
        OverlayIntegrationCard(state, actions, Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        HearthCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            Text("OBS screen text", style = HearthType.h3, color = HearthTheme.colors.text)
            Spacer(Modifier.height(6.dp))
            Text("Put translated text over a capture input. Use this link in a Browser source and match its size and placement to the captured image.",
                style = HearthType.small, color = HearthTheme.colors.muted)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthButton("Copy screen text link", onCopyRegions, enabled = regionOverlayUrl != null, size = ButtonSize.Small)
                HearthButton("Open OBS input", onOpenReading, tone = ButtonTone.Secondary, size = ButtonSize.Small)
            }
        }
        Spacer(Modifier.height(16.dp))
        IntegrationConnectionDetails(state, actions)
        Spacer(Modifier.height(16.dp))
        if (!browserFirst) {
            BrowserIntegrationCard(state, actions)
            Spacer(Modifier.height(16.dp))
        }
        Banner(
            if (state.running) IntegrationsCopy.STOP_NOTE else IntegrationsCopy.NOT_RUNNING_NOTE,
            tone = BannerTone.Neutral,
        )
        Spacer(Modifier.height(16.dp))
        HearthButton(if (advanced) "Hide developer API" else "Developer API & upload limits", { advanced = !advanced },
            tone = ButtonTone.Ghost, size = ButtonSize.Small)
        if (advanced) {
            Spacer(Modifier.height(12.dp))
            ApiIntegrationCard(state, actions, Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            IntegrationLimits(state)
        }
    }
}
