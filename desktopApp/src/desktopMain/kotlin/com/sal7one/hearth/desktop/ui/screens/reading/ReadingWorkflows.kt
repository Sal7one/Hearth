package com.sal7one.hearth.desktop.ui.screens.reading

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.sal7one.hearth.desktop.ui.icons.HearthIcons
import com.sal7one.hearth.desktop.ui.theme.HearthTheme
import com.sal7one.hearth.desktop.ui.theme.HearthType

internal enum class ReadingWorkflow(
    val id: String,
    val title: String,
    val detail: String,
    val selectsScreenArea: Boolean = false,
) {
    Live("live", "Live subtitles", "Follow text in video and games.", selectsScreenArea = true),
    Page("page", "Translate a page", "Read a steady area across apps.", selectsScreenArea = true),
    Image("image", "Images & manga", "Open a picture or comic page."),
    Obs("obs", "OBS input", "Read frames from a capture source.");

    val icon: ImageVector get() = when (this) {
        Live -> HearthIcons.Overlay
        Page -> HearthIcons.Display
        Image -> HearthIcons.Folder
        Obs -> HearthIcons.Play
    }

    companion object {
        fun restore(ui: Map<String, String>): ReadingWorkflow = entries.firstOrNull { it.id == ui["reading-workflow"] }
            ?: if (ui["reading-live-screen"] == "false") Page else Live
    }
}

@Composable
internal fun ReadingWorkflowCards(
    selected: ReadingWorkflow,
    screenAvailable: Boolean,
    enabled: Boolean,
    onSelect: (ReadingWorkflow) -> Unit,
    onWebsiteSetup: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 980.dp -> if (screenAvailable) 5 else 3
            maxWidth >= 620.dp -> 3
            maxWidth >= 285.dp -> 2
            else -> 1
        }
        val gap = 12.dp
        val cardWidth = (maxWidth - gap * (columns - 1)) / columns
        FlowRow(
            Modifier.fillMaxWidth(),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            ReadingWorkflow.entries.filter { screenAvailable || !it.selectsScreenArea }.forEach { workflow ->
                ReadingWorkflowCard(workflow.title, workflow.detail, workflow.icon, Modifier.width(cardWidth),
                    selected = workflow == selected, enabled = enabled || workflow == selected, onClick = { onSelect(workflow) })
            }
            ReadingWorkflowCard("Website text", "Translate selectable text in your browser.", HearthIcons.ArrowUpRight,
                Modifier.width(cardWidth), selected = null, enabled = enabled, onClick = onWebsiteSetup)
        }
    }
}

@Composable
private fun ReadingWorkflowCard(
    title: String,
    detail: String,
    icon: ImageVector,
    modifier: Modifier,
    selected: Boolean?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = HearthTheme.colors
    val shape = HearthTheme.shapes.card
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val isSelected = selected == true
    val border = when {
        focused -> colors.accent
        isSelected -> colors.accentLine
        hovered && enabled -> colors.borderStrong
        else -> colors.border
    }
    Column(
        modifier.heightIn(min = 126.dp).clip(shape)
            .background(if (isSelected) colors.accentSoft else colors.surface)
            .border(if (focused) 2.dp else 1.dp, border, shape)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .then(if (selected != null) Modifier.selectable(selected, interaction, indication = null,
                enabled = enabled, role = Role.Tab, onClick = onClick)
            else Modifier.clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(21.dp), tint = if (isSelected) colors.accent else colors.textDim)
            if (isSelected) Icon(HearthIcons.Check, null, Modifier.size(15.dp), tint = colors.accent)
        }
        Spacer(Modifier.height(9.dp))
        Text(title, style = HearthType.label, color = if (enabled) colors.text else colors.textDim)
        Spacer(Modifier.height(4.dp))
        Text(detail, style = HearthType.small, color = colors.muted)
    }
}
