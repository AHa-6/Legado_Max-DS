package io.legado.app.ui.config.backup

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.core.os.bundleOf
import io.legado.app.R
import io.legado.app.help.storage.BackupTarget
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.theme.pageCardElevatedContainerColor
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet

/** 手动备份的目标选择；用 FragmentResult 回传，避免重建后丢失闭包回调。 */
class BackupTargetSheet : BaseComposeDialogFragment() {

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
                        label = R.string.backup_target_local,
                        icon = R.drawable.ic_save,
                        modifier = Modifier.weight(1f),
                        onClick = { choose(BackupTarget.Local) },
                    )
                    BackupDestinationCard(
                        label = R.string.backup_target_webdav,
                        icon = R.drawable.ic_network_check,
                        modifier = Modifier.weight(1f),
                        onClick = { choose(BackupTarget.WebDav) },
                    )
                }
                BackupDestinationCard(
                    label = R.string.backup_target_both,
                    icon = R.drawable.ic_backup,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { choose(BackupTarget.Both) },
                )
            }
        }
    }

    private fun choose(target: BackupTarget) {
        val manager = parentFragmentManager
        dismiss()
        manager.setFragmentResult(REQUEST_KEY, bundleOf(KEY_TARGET to target.name))
    }

    companion object {
        const val REQUEST_KEY = "backup_destination"
        const val KEY_TARGET = "target"
    }
}

@Composable
private fun BackupDestinationCard(
    @StringRes label: Int,
    @DrawableRes icon: Int,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = AppDimens.backupTargetCardMinHeight)
            .semantics(mergeDescendants = true) {},
        shape = composePanelShape(),
        colors = CardDefaults.cardColors(containerColor = pageCardElevatedContainerColor()),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(AppDimens.screenPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTrailingSpacing),
        ) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                colorFilter = ColorFilter.tint(pageAccentColor()),
                modifier = Modifier.size(AppDimens.backupTargetIconSize),
            )
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
        }
    }
}
