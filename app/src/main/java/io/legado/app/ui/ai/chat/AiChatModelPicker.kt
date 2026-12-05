package io.legado.app.ui.ai.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

/** 只展示模型值对象，供应商认证信息留在宿主工厂适配器中。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiChatModelPicker(
    models: List<AiChatModelOption>,
    selected: AiChatModelSelection,
    onDismiss: () -> Unit,
    onPick: (AiChatModelSelection) -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ai_pick_model),
                    modifier = Modifier.padding(AppDimens.screenPadding), style = MaterialTheme.typography.titleMedium)
                Column(modifier = Modifier.heightIn(max = AppDimens.dialogEditMaxHeight).verticalScroll(rememberScrollState())) {
                    if (models.isEmpty()) {
                        Text(stringResource(R.string.ai_provider_empty), modifier = Modifier.padding(AppDimens.screenPadding))
                    }
                    models.forEach { model ->
                        Row(
                            modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                                .clickable { onPick(model.selection) }
                                .padding(horizontal = AppDimens.screenPadding, vertical = AppDimens.manageActionSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(model.name, style = MaterialTheme.typography.bodyMedium)
                                Text(model.detail, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            RadioButton(selected = model.selection == selected, onClick = null)
                        }
                    }
                }
                HorizontalDivider()
                Row(modifier = Modifier.align(Alignment.End)) {
                    TextButton(onClick = { onPick(AiChatModelSelection()) }) {
                        Text(stringResource(R.string.ai_binding_clear))
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
    }
}
