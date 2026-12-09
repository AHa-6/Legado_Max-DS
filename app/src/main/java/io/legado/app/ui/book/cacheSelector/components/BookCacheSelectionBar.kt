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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.BookCacheListUiState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.utils.ConvertUtils

/** 摘要永远是全局已选，隐藏选择单独说明；保存空选择仍可用。 */
@Composable
internal fun BookCacheSelectionBar(
    modifier: Modifier = Modifier,
    listState: BookCacheListUiState,
    canSave: Boolean,
    onSaveClick: () -> Unit,
    onExportClick: () -> Unit
) {
    val accentColor = pageAccentColor()
    Surface(modifier = modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
        Column {
            HorizontalDivider(thickness = AppDimens.cacheSelectorBorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(
                    horizontal = AppDimens.cacheSelectorHorizontalPadding,
                    vertical = AppDimens.cacheSelectorBarPadding
                ),
                verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)) {
                    Text(stringResource(R.string.bcs_v2_all_selected, listState.selectedCount),
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text(ConvertUtils.formatFileSize(listState.totalSelectedSize),
                        style = MaterialTheme.typography.labelLarge, color = accentColor)
                }
                if (listState.hiddenSelectedCount > 0) {
                    Text(stringResource(R.string.bcs_v2_hidden_selected, listState.hiddenSelectedCount),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)) {
                    OutlinedButton(
                        onClick = onExportClick,
                        modifier = Modifier.weight(1f).heightIn(min = AppDimens.cacheSelectorTouchTarget),
                        enabled = canSave && listState.selectedCount > 0,
                        shape = composeActionShape(),
                        border = BorderStroke(AppDimens.cacheSelectorBorderWidth, MaterialTheme.colorScheme.outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = accentColor)
                    ) { Text(stringResource(R.string.bcs_export_selected)) }
                    Button(
                        onClick = onSaveClick,
                        modifier = Modifier.weight(1f).heightIn(min = AppDimens.cacheSelectorTouchTarget),
                        enabled = canSave,
                        shape = composeActionShape(),
                        colors = ButtonDefaults.buttonColors(containerColor = accentColor)
                    ) { Text(stringResource(R.string.bcs_save_selection)) }
                }
            }
        }
    }
}