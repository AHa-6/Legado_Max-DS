package io.legado.app.ui.ai.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.AiChatModelOption
import io.legado.app.domain.model.AiChatModelSelection
import io.legado.app.ui.theme.AppDimens

/** 同一模型入口按需组合长列表；整行提供单选语义及稳定模型身份。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiChatModelPicker(
    models: List<AiChatModelOption>,
    selected: AiChatModelSelection,
    onDismiss: () -> Unit,
    onPick: (AiChatModelSelection) -> Unit,
) {
    val maxDialogHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxDialogHeight)) {
                Text(stringResource(R.string.ai_pick_model),
                    modifier = Modifier.padding(AppDimens.screenPadding), style = MaterialTheme.typography.titleMedium)
                LazyColumn(Modifier.weight(1f, fill = false).selectableGroup()) {
                    if (models.isEmpty()) item(key = "empty") {
                        Text(stringResource(R.string.ai_provider_empty), modifier = Modifier.padding(AppDimens.screenPadding))
                    }
                    items(models, key = { it.selection.providerId + ":" + it.selection.modelId }) { model ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(model.selection == selected, role = Role.RadioButton,
                                onClick = { onPick(model.selection) })
                            .semantics(mergeDescendants = true) { }
                            .padding(horizontal = AppDimens.screenPadding, vertical = AppDimens.manageActionSpacing),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(model.name, style = MaterialTheme.typography.bodyMedium)
                                Text(model.detail, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            RadioButton(selected = model.selection == selected, onClick = null)
                        }
                    }
                }
                HorizontalDivider()
                Row(Modifier.align(Alignment.End)) {
                    TextButton(onClick = { onPick(AiChatModelSelection()) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.ai_binding_clear))
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        }
    }
}
