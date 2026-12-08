package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.theme.pageCardContainerColor
import io.legado.app.utils.ConvertUtils

/** 全局选择摘要常驻底栏；零选择也能保存，清空备份选择并不等于删除缓存。 */
@Composable
internal fun BookCacheSelectionBar(
    modifier: Modifier = Modifier,
    selectedCount: Int,
    totalSize: Long,
    canSave: Boolean,
    onSaveClick: () -> Unit,
    onExportClick: () -> Unit
) {
    val accentColor = pageAccentColor()
    Surface(modifier = modifier, color = pageCardContainerColor()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(
                    horizontal = AppDimens.cacheSelectorHorizontalPadding,
                    vertical = AppDimens.cacheSelectorBarPadding
                ),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.bcs_selected_count, selectedCount),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.bcs_total_size, ConvertUtils.formatFileSize(totalSize)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)
            ) {
                Button(
                    onClick = onSaveClick,
                    modifier = Modifier.weight(1f).heightIn(min = AppDimens.cacheSelectorTouchTarget),
                    enabled = canSave,
                    shape = composeActionShape(),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor)
                ) {
                    Text(stringResource(R.string.bcs_save_selection))
                }
                OutlinedButton(
                    onClick = onExportClick,
                    modifier = Modifier.weight(1f).heightIn(min = AppDimens.cacheSelectorTouchTarget),
                    enabled = canSave && selectedCount > 0,
                    shape = composeActionShape(),
                    border = BorderStroke(AppDimens.cacheSelectorBorderWidth, MaterialTheme.colorScheme.outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = accentColor)
                ) {
                    Text(stringResource(R.string.bcs_export_selected))
                }
            }
        }
    }
}
