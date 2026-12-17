package io.legado.app.ui.config.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.os.bundleOf
import io.legado.app.R
import io.legado.app.help.storage.BackupTarget
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet

/** 手动备份的目标选择；用 FragmentResult 回传，避免重建后丢失闭包回调。 */
class BackupTargetSheet : BaseComposeDialogFragment() {

    private var selectionSent = false

    @Composable
    override fun DialogContent() {
        AppModalBottomSheet(
            show = true,
            onDismissRequest = { dismiss() },
            title = stringResource(R.string.backup_target_title),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
                ) {
                    BackupDestinationCard(
                        modifier = Modifier.weight(1f),
                        label = R.string.backup_target_local,
                        icon = R.drawable.ic_save,
                        onClick = { choose(BackupTarget.Local) },
                    )
                    BackupDestinationCard(
                        modifier = Modifier.weight(1f),
                        label = R.string.backup_target_webdav,
                        icon = R.drawable.ic_network_check,
                        onClick = { choose(BackupTarget.WebDav) },
                    )
                }
                BackupDestinationCard(
                    modifier = Modifier.fillMaxWidth(),
                    label = R.string.backup_target_both,
                    icon = R.drawable.ic_backup,
                    onClick = { choose(BackupTarget.Both) },
                )
            }
        }
    }

    private fun choose(target: BackupTarget) {
        val manager = parentFragmentManager
        if (selectionSent || manager.isStateSaved) return
        selectionSent = true
        val requestKey = arguments?.getString(ARG_REQUEST_KEY) ?: REQUEST_KEY
        dismiss()
        manager.setFragmentResult(requestKey, bundleOf(KEY_TARGET to target.name))
    }

    companion object {
        const val REQUEST_KEY = "backup_destination"
        const val KEY_TARGET = "target"
        private const val ARG_REQUEST_KEY = "request_key"

        // 回传契约放在 arguments，系统重建无需恢复宿主的回调实例。
        fun newInstance(): BackupTargetSheet = BackupTargetSheet().apply {
            arguments = bundleOf(ARG_REQUEST_KEY to REQUEST_KEY)
        }
    }
}
