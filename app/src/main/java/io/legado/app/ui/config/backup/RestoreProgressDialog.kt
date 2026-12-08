package io.legado.app.ui.config.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.help.storage.RestoreProgress
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens

/** Spinner 与真实阶段进度并列；未知总量时只呈现不定线性进度和说明。 */
@Composable
internal fun RestoreProgressDialog(
    progress: String,
    detail: RestoreProgress? = null,
    isCancelling: Boolean = false,
    onCancel: () -> Unit,
) {
    val percent = detail?.percent
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Card(
            modifier = Modifier.eInkGrayscale().fillMaxWidth().wrapContentHeight(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = AppDimens.dialogEditMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(AppDimens.screenPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(AppDimens.cardSpacing))
                Text(
                    text = detail?.stage?.takeIf { it.isNotBlank() }
                        ?: progress.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.fvd_restoring),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(AppDimens.cardSpacing))
                if (detail != null && percent != null) {
                    val completed = detail.completed.coerceIn(0, detail.total)
                    LinearProgressIndicator(
                        progress = { completed.toFloat() / detail.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(AppDimens.manageRowSpacing))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            stringResource(R.string.restore_progress_fraction, percent),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            stringResource(R.string.restore_progress_count, completed, detail.total),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(AppDimens.manageRowSpacing))
                    Text(
                        stringResource(R.string.restore_progress_indeterminate),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.height(AppDimens.cardSpacing))
                TextButton(
                    onClick = onCancel,
                    enabled = !isCancelling,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Text(
                        stringResource(
                            if (isCancelling) R.string.restore_progress_cancelling else R.string.cancel,
                        ),
                    )
                }
            }
        }
    }
}