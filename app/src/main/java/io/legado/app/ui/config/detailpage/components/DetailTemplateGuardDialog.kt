package io.legado.app.ui.config.detailpage.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.config.detailpage.DetailTemplateChoice
import io.legado.app.ui.config.detailpage.DetailTemplateDialog
import io.legado.app.ui.config.detailpage.DetailTemplateEditState

/** 确认状态来自编辑器 UiState；不以页面本地 remember 布尔值保存。 */
@Composable
internal fun DetailTemplateGuardDialog(
    state: DetailTemplateEditState,
    onChoice: (DetailTemplateChoice) -> Unit,
) {
    val dialog = state.dialog ?: return
    val recovery = dialog == DetailTemplateDialog.RECOVERY
    val exit = dialog == DetailTemplateDialog.EXIT
    val dismiss = if (recovery) DetailTemplateChoice.CANCEL_RECOVERY else DetailTemplateChoice.CONTINUE
    AlertDialog(
        onDismissRequest = { if (!state.busy) onChoice(dismiss) },
        title = { Text(stringResource(when (dialog) {
            DetailTemplateDialog.RECOVERY -> R.string.detail_draft_recovery_title
            DetailTemplateDialog.EXIT -> R.string.detail_draft_exit_title
            DetailTemplateDialog.CONFLICT -> R.string.detail_draft_conflict_title
        })) },
        text = { Text(stringResource(when {
            state.recoveryUnreadable && recovery -> R.string.detail_draft_unreadable
            state.recoveryChanged && recovery -> R.string.detail_draft_recovery_changed
            recovery -> R.string.detail_draft_recovery_message
            exit -> R.string.detail_draft_exit_message
            else -> R.string.detail_draft_conflict_message
        })) },
        confirmButton = {
            Column {
                if (!recovery || !state.recoveryUnreadable) {
                    TextButton(enabled = !state.busy, onClick = {
                        onChoice(when (dialog) {
                            DetailTemplateDialog.RECOVERY -> DetailTemplateChoice.RECOVER
                            DetailTemplateDialog.EXIT -> DetailTemplateChoice.KEEP_EXIT
                            DetailTemplateDialog.CONFLICT -> DetailTemplateChoice.COPY
                        })
                    }) { Text(stringResource(when (dialog) {
                        DetailTemplateDialog.RECOVERY -> R.string.detail_draft_recover
                        DetailTemplateDialog.EXIT -> R.string.detail_draft_keep_exit
                        DetailTemplateDialog.CONFLICT -> R.string.detail_draft_save_copy
                    })) }
                }
                if (recovery || exit) {
                    TextButton(enabled = !state.busy, onClick = {
                        onChoice(if (recovery) DetailTemplateChoice.DISCARD_RECOVERY else DetailTemplateChoice.DISCARD_EXIT)
                    }) { Text(stringResource(R.string.detail_draft_discard)) }
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !state.busy, onClick = { onChoice(dismiss) }) {
                Text(stringResource(if (recovery) R.string.cancel else R.string.detail_draft_continue))
            }
        },
    )
}
