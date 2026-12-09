package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.BookCacheFilterUiState
import io.legado.app.ui.book.cacheSelector.BookCacheListUiState
import io.legado.app.ui.book.cacheSelector.BookCacheOperation
import io.legado.app.ui.book.cacheSelector.BookCacheSelectorUiState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.VerticalScrollbar

/** 查询条件改变时回到结果首项；选择改变时保持位置，批选只操作当前结果。 */
@Composable
internal fun BookCacheList(
    modifier: Modifier = Modifier,
    uiState: BookCacheSelectorUiState,
    listState: BookCacheListUiState,
    filterState: BookCacheFilterUiState,
    onToggleSelect: (String) -> Unit,
    onToggleVisible: () -> Unit,
    onResetFilters: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onCancelExport: () -> Unit,
    onDismissMessage: () -> Unit
) {
    val scrollState = rememberLazyListState()
    val filterKey = "${filterState.query.length}:${filterState.query}:${filterState.groupId}:${filterState.tag?.length}:${filterState.tag}"
    var previousFilterKey by rememberSaveable { mutableStateOf(filterKey) }
    LaunchedEffect(filterKey) {
        if (filterKey != previousFilterKey) {
            previousFilterKey = filterKey
            scrollState.scrollToItem(0)
        }
    }
    val loadFailed = uiState is BookCacheSelectorUiState.Error && uiState.operation == BookCacheOperation.Load
    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = scrollState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = AppDimens.cacheSelectorHorizontalPadding,
                vertical = AppDimens.cacheSelectorSpacing
            )
        ) {
            if (uiState !is BookCacheSelectorUiState.Idle) {
                item(key = "cache_status", contentType = "status") {
                    BookCacheStatusPane(uiState = uiState, onRetry = onRetry,
                        onCancelExport = onCancelExport, onDismiss = onDismissMessage)
                }
            }
            if (uiState !is BookCacheSelectorUiState.Loading && !loadFailed) {
                item(key = "cache_results", contentType = "summary") {
                    BookCacheResultsBar(listState = listState, enabled = uiState.canEditSelection,
                        onToggleVisible = onToggleVisible)
                }
                if (listState.books.isEmpty()) {
                    item(key = "cache_empty", contentType = "empty") {
                        BookCacheEmptyState(hasBooks = listState.hasBooks,
                            onResetFilters = onResetFilters, onRefresh = onRefresh)
                    }
                } else {
                    items(listState.books, key = { "book:${it.bookUrl}" }, contentType = { "book" }) { bookItem ->
                        BookCacheItemCard(bookItem = bookItem, enabled = uiState.canEditSelection,
                            onToggleSelect = { onToggleSelect(bookItem.bookUrl) })
                        HorizontalDivider(
                            modifier = Modifier.padding(start = AppDimens.cacheSelectorCoverWidth +
                                AppDimens.cacheSelectorSpacing + AppDimens.cacheSelectorSpacing),
                            thickness = AppDimens.cacheSelectorBorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }
            }
        }
        VerticalScrollbar(state = scrollState, modifier = Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun BookCacheResultsBar(
    modifier: Modifier = Modifier,
    listState: BookCacheListUiState,
    enabled: Boolean,
    onToggleVisible: () -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.bcs_v2_current_results), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(R.string.bcs_results_count, listState.books.size, listState.visibleSelectedCount),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(
            onClick = onToggleVisible,
            modifier = Modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget),
            enabled = enabled && listState.books.isNotEmpty()
        ) {
            Text(stringResource(if (listState.allVisibleSelected) R.string.bcs_deselect_results else R.string.bcs_select_results))
        }
    }
}