package io.legado.app.ui.book.read.config

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

/** NG 的单/多人模式卡片；配置与 AI 分配在播放器独立入口中承接。 */
@Composable
internal fun ReadAloudModePicker(
    modifier: Modifier = Modifier,
    multiVoice: Boolean,
    enabled: Boolean = true,
    multiVoiceSupported: Boolean = true,
    onModeChange: (Boolean) -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
    ) {
        ReadAloudModeCard(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.tts_cast_single_mode),
            icon = Icons.Rounded.Person,
            checked = !multiVoice,
            enabled = enabled,
            onClick = { onModeChange(false) },
        )
        ReadAloudModeCard(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.tts_cast_multi_mode),
            icon = Icons.Rounded.Groups,
            checked = multiVoice,
            enabled = enabled && multiVoiceSupported,
            onClick = { onModeChange(true) },
        )
    }
}

@Composable
private fun ReadAloudModeCard(
    modifier: Modifier = Modifier,
    label: String,
    icon: ImageVector,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val contentColor = if (checked) colors.onPrimaryContainer else colors.onSurfaceVariant
    Surface(
        modifier = modifier,
        shape = composeActionShape(),
        color = if (checked) colors.primaryContainer else colors.surfaceContainer,
        contentColor = contentColor,
        border = BorderStroke(
            AppDimens.manageCardBorderWidth,
            if (checked) colors.primary else colors.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = AppDimens.bookInfoTouchTarget)
                .selectable(checked, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                .padding(AppDimens.manageCardPadding),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(AppDimens.panelRowIconSize),
                colorFilter = ColorFilter.tint(contentColor),
            )
            Column { Text(label, style = MaterialTheme.typography.labelLarge) }
        }
    }
}