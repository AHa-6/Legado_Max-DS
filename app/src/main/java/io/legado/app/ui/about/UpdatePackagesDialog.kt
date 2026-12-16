package io.legado.app.ui.about

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.help.update.AppUpdate
import io.legado.app.help.update.AppVariant
import io.legado.app.help.update.DieshuReleases
import io.legado.app.help.update.UpdateMirror
import io.legado.app.model.Download
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException

/** 返回值只表示已将请求交给服务，系统下载的实际入队结果由服务通知。 */
internal fun Context.startUpdateDownload(url: String, name: String, size: Long, digest: String?): Boolean {
    if (!DieshuReleases.isDownload(url, name) || size < 0L || !UpdateMirror.isValidDigest(digest)) {
        toastOnUi(R.string.update_apk_invalid)
        return false
    }
    return try {
        Download.start(
            this, UpdateMirror.downloadUrl(url), name, sourceUrl = url,
            isAppUpdate = true, expectedSize = size, expectedDigest = digest,
        )
        toastOnUi(R.string.download_start)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        toastOnUi(R.string.download_error)
        false
    }
}

/** 两个入口共用同一列表。点整行下载，返回或取消只关闭当前列表。 */
@Composable
internal fun UpdatePackagesDialog(
    variants: List<AppUpdate.UpdateInfo>,
    onDownloadRequested: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AppAdaptiveDialog(
        title = stringResource(R.string.all_versions),
        onDismiss = onDismiss,
        buttons = {
            TextButton(onClick = onDismiss, shape = composeActionShape()) {
                Text(stringResource(R.string.cancel))
            }
        },
    ) {
        BackHandler(onBack = onDismiss)
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = AppDimens.dialogOptionsMaxHeight),
        ) {
            itemsIndexed(variants, key = { _, apk -> apk.downloadUrl }) { index, apk ->
                if (index > 0) {
                    HorizontalDivider(thickness = AppDimens.panelRowDividerThickness)
                }
                UpdatePackageRow(apk = apk) {
                    if (context.startUpdateDownload(apk.downloadUrl, apk.fileName, apk.size, apk.digest)) {
                        onDownloadRequested()
                    }
                }
            }
        }
    }
}

/** 先读出版本和架构，文件名单独占满一行并可继续换行。 */
@Composable
private fun UpdatePackageRow(apk: AppUpdate.UpdateInfo, onClick: () -> Unit) {
    val edition = when (apk.appVariant) {
        AppVariant.BETA_RELEASE -> R.string.update_apk_primary
        AppVariant.BETA_LEGACY -> R.string.update_apk_legacy
        AppVariant.BETA_COEXIST -> R.string.update_apk_coexist
        AppVariant.OFFICIAL -> R.string.official_version
        AppVariant.UNKNOWN -> R.string.app_name
    }
    val build = if (apk.isDebug) R.string.update_apk_debug else R.string.update_apk_release
    val abi = when (val value = apk.abi) {
        null -> stringResource(R.string.update_apk_abi_unknown)
        "universal" -> stringResource(R.string.update_apk_universal)
        else -> value
    }
    val downloadLabel = stringResource(R.string.action_download)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppDimens.panelRowMinHeight)
            .semantics(mergeDescendants = true) {}
            .clickable(role = Role.Button, onClickLabel = downloadLabel, onClick = onClick)
            .padding(vertical = AppDimens.panelRowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTitleSpacing),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.panelRowTrailingSpacing),
        ) {
            Text(
                text = stringResource(
                    R.string.update_apk_label, stringResource(edition), abi, stringResource(build),
                ),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Image(
                imageVector = Icons.Filled.Download,
                contentDescription = null,
                modifier = Modifier.size(AppDimens.panelRowIconSize),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
            )
        }
        Text(
            text = apk.fileName,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            softWrap = true,
        )
    }
}
