package io.legado.app.ui.config.detailpage.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.ui.config.detailpage.DetailBuiltinRestoreState

/** 每项独立恢复，不提供会重置用户模板的总重置按钮。 */
@Composable
internal fun DetailBuiltinRestoreDialog(
    state: DetailBuiltinRestoreState,
    onRestore: (DetailPageTemplate) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text(stringResource(R.string.detail_builtin_restore)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.detail_builtin_restore_hint))
                if (state.templates.isEmpty()) Text(stringResource(
                    if (state.busy) R.string.loading else R.string.detail_builtin_restore_empty))
                state.templates.forEach { template ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(template.name, Modifier.weight(1f))
                        TextButton(enabled = !state.busy, onClick = { onRestore(template) }) {
                            Text(stringResource(R.string.restore))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !state.busy, onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}
