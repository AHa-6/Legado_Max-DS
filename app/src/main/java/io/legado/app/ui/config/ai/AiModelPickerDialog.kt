package io.legado.app.ui.config.ai

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.AiConfigModelRef
import io.legado.app.domain.model.AiConfigProvider
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens

@Immutable
private data class AiPickerOption(val ref: AiConfigModelRef, val name: String, val providerName: String, val modelId: String)

/** 共用原模型选择入口；列表使用稳定 ID，长列表按需组合并保留“不指定”。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiModelPickerDialog(
    providers: List<AiConfigProvider>,
    selected: AiConfigModelRef,
    onDismissRequest: () -> Unit,
    onPick: (AiConfigModelRef) -> Unit,
    enabled: Boolean = true,
) {
    val options = remember(providers) { providers.flatMap { provider -> provider.models.map { model ->
        AiPickerOption(AiConfigModelRef(provider.id, model.id), model.displayName, provider.displayName, model.modelId)
    } } }
    val maxDialogHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
    BasicAlertDialog(onDismissRequest = onDismissRequest, modifier = Modifier.eInkGrayscale()) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxDialogHeight)) {
                Text(stringResource(R.string.ai_pick_model), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(AppDimens.panelRowHorizontalPadding))
                LazyColumn(Modifier.weight(1f, fill = false).selectableGroup()) {
                    if (options.isEmpty()) item(key = "empty") {
                        AiFormHint(text = stringResource(R.string.ai_provider_empty),
                            modifier = Modifier.padding(AppDimens.panelRowHorizontalPadding))
                    }
                    items(options, key = { "${it.ref.providerId}:${it.ref.modelId}" }) { option ->
                        AiPickerRow(option = option, checked = option.ref == selected,
                            enabled = enabled, onClick = { onPick(option.ref) })
                    }
                }
                HorizontalDivider(thickness = AppDimens.panelRowDividerThickness,
                    color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(end = AppDimens.panelHorizontalPadding),
                    horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onPick(AiConfigModelRef.NONE) }, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ai_binding_clear)) }
                    TextButton(onClick = onDismissRequest, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
    }
}

@Composable
private fun AiPickerRow(option: AiPickerOption, checked: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected = checked, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .background(if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
        .semantics(mergeDescendants = true) { }
        .padding(horizontal = AppDimens.panelRowHorizontalPadding, vertical = AppDimens.panelRowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(option.name, style = MaterialTheme.typography.bodyMedium,
                color = if (checked) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface)
            Text(stringResource(R.string.ai_config_binding_value, option.providerName, option.modelId),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (checked) Image(painterResource(R.drawable.ic_check), contentDescription = null,
            modifier = Modifier.size(AppDimens.panelRowIconSize),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary))
    }
}
