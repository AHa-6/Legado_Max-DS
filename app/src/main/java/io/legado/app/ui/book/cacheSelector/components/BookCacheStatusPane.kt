package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.BookCacheExportStage
import io.legado.app.ui.book.cacheSelector.BookCacheOperation
import io.legado.app.ui.book.cacheSelector.BookCacheSelectorUiState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor

/** 状态以真实阶段呈现，不给文件复制和打包编造百分比。 */
@Composable
internal fun BookCacheStatusPane(
    modifier: Modifier = Modifier,
    uiState: BookCacheSelectorUiState,
    onRetry: () -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit
) {
    val message = when (uiState) {
        BookCacheSelectorUiState.Loading -> stringResource(R.string.bcs_loading)
        BookCacheSelectorUiState.Saving -> stringResource(R.string.bcs_saving_selection)
        is BookCacheSelectorUiState.Exporting -> when {
            uiState.isCancelling -> stringResource(R.string.bcs_export_cancelling)
            uiState.stage == BookCacheExportStage.Copying -> stringResource(
                R.string.bcs_export_copying, uiState.current, uiState.total, uiState.bookName
            )
            uiState.stage == BookCacheExportStage.Packing -> stringResource(R.string.bcs_export_packing)
            uiState.stage == BookCacheExportStage.Writing -> stringResource(R.string.bcs_export_writing)
            else -> stringResource(R.string.bcs_export_preparing)
        }
        is BookCacheSelectorUiState.Error -> stringResource(when (uiState.operation) {
            BookCacheOperation.Load -> R.string.bcs_load_failed
            BookCacheOperation.Save -> R.string.bcs_save_failed
            BookCacheOperation.Export -> R.string.bcs_export_failed
        })
        BookCacheSelectorUiState.ExportComplete -> stringResource(R.string.bcs_export_complete)
        BookCacheSelectorUiState.Idle -> return
    }
    BookCacheMessageCard(
        modifier = modifier,
        message = message,
        isError = uiState is BookCacheSelectorUiState.Error,
        showProgress = uiState is BookCacheSelectorUiState.Loading ||
            uiState is BookCacheSelectorUiState.Exporting || uiState is BookCacheSelectorUiState.Saving,
        actionLabel = when (uiState) {
            is BookCacheSelectorUiState.Error -> stringResource(
                if (uiState.operation == BookCacheOperation.Export) R.string.bcs_retry_export else R.string.bcs_retry
            )
            is BookCacheSelectorUiState.Exporting -> stringResource(R.string.bcs_cancel_export)
            BookCacheSelectorUiState.ExportComplete -> stringResource(R.string.bcs_continue_selection)
            else -> null
        },
        actionEnabled = uiState !is BookCacheSelectorUiState.Exporting || !uiState.isCancelling,
        onAction = when (uiState) {
            is BookCacheSelectorUiState.Error -> onRetry
            is BookCacheSelectorUiState.Exporting -> onCancelExport
            else -> onDismiss
        }
    )
}

@Composable
internal fun BookCacheEmptyState(
    modifier: Modifier = Modifier,
    hasBooks: Boolean,
    onResetFilters: () -> Unit,
    onRefresh: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = AppDimens.cacheSelectorEmptyPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)
    ) {
        Image(
            imageVector = Icons.Default.MenuBook,
            contentDescription = null,
            modifier = Modifier.size(AppDimens.cacheSelectorEmptyIconSize),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant)
        )
        Text(
            text = stringResource(if (hasBooks) R.string.bcs_no_results_title else R.string.bcs_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(if (hasBooks) R.string.bcs_no_results_body else R.string.bcs_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(
            onClick = if (hasBooks) onResetFilters else onRefresh,
            modifier = Modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget)
        ) {
            Text(stringResource(if (hasBooks) R.string.bcs_reset_filters else R.string.bcs_refresh))
        }
    }
}

@Composable
private fun BookCacheMessageCard(
    modifier: Modifier = Modifier,
    message: String,
    isError: Boolean,
    showProgress: Boolean,
    actionLabel: String?,
    actionEnabled: Boolean,
    onAction: () -> Unit
) {
    Surface(modifier = modifier.fillMaxWidth(), shape = composePanelShape(), color = pageCardContainerColor()) {
        Column(
            modifier = Modifier.padding(AppDimens.cacheSelectorItemPadding),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)
        ) {
            Text(
                text = message,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
            if (showProgress) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (actionLabel != null) {
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget),
                    enabled = actionEnabled
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}