package io.legado.app.ui.book.read.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

@Composable
internal fun ReadAloudConfigSectionTitle(modifier: Modifier = Modifier, title: String) {
    Text(title, modifier.padding(top = AppDimens.panelTitleTopPadding, bottom = AppDimens.panelTitleBottomPadding),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

/** 行负责切换语义，Switch 只绘制状态，避免读屏出现两份开关。 */
@Composable
internal fun ReadAloudConfigToggle(
    modifier: Modifier = Modifier,
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(modifier.fillMaxWidth().heightIn(min = AppDimens.panelRowMinHeight)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = AppDimens.panelRowHorizontalPadding, vertical = AppDimens.panelRowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.panelRowTrailingSpacing)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTitleSpacing)) {
                Text(title, style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = checked, enabled = enabled, onCheckedChange = null)
        }
    }
}

@Composable
internal fun ReadAloudConfigEntry(
    modifier: Modifier = Modifier,
    title: String,
    summary: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(modifier = modifier.fillMaxWidth(), shape = composePanelShape(),
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.heightIn(min = AppDimens.panelRowMinHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = AppDimens.panelRowHorizontalPadding, vertical = AppDimens.panelRowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTitleSpacing)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
