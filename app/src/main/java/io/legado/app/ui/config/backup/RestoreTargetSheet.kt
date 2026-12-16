package io.legado.app.ui.config.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.os.bundleOf
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet

/** 恢复一次只读一个来源，独立于备份含「本地与网络」的三目标类型。 */
class RestoreTargetSheet : BaseComposeDialogFragment() {

    private var selectionSent = false

    enum class Target { Local, WebDav }

    @Composable
    override fun DialogContent() {
        AppModalBottomSheet(
            show = true,
            onDismissRequest = { dismiss() },
            title = stringResource(R.string.restore_destination_title),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
            ) {
                BackupDestinationCard(
                    modifier = Modifier.weight(1f),
                    label = R.string.restore_destination_local,
                    icon = R.drawable.ic_save,
                    onClick = { choose(Target.Local) },
                )
                BackupDestinationCard(
                    modifier = Modifier.weight(1f),
                    label = R.string.restore_destination_webdav,
                    icon = R.drawable.ic_network_check,
                    onClick = { choose(Target.WebDav) },
                )
            }
        }
    }

    private fun choose(target: Target) {
        val manager = parentFragmentManager
        if (selectionSent || manager.isStateSaved) return
        selectionSent = true
        val requestKey = arguments?.getString(ARG_REQUEST_KEY) ?: REQUEST_KEY
        dismiss()
        manager.setFragmentResult(requestKey, bundleOf(KEY_TARGET to target.name))
    }

    companion object {
        const val REQUEST_KEY = "restore_destination"
        const val KEY_TARGET = "target"
        private const val ARG_REQUEST_KEY = "request_key"

        // 回传契约放在 arguments，系统重建无需恢复宿主的回调实例。
        fun newInstance(): RestoreTargetSheet = RestoreTargetSheet().apply {
            arguments = bundleOf(ARG_REQUEST_KEY to REQUEST_KEY)
        }
    }
}