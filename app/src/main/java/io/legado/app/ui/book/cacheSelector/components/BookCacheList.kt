package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.ui.book.cacheSelector.BookCacheItem
import io.legado.app.ui.book.cacheSelector.BookCacheOperation
import io.legado.app.ui.book.cacheSelector.BookCacheSelectorUiState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.VerticalScrollbar

/** 筛选和状态也在滚动内容中，横屏及大字体时不挤占全部书籍空间。 */
@Composable
internal fun BookCacheList(
    modifier: Modifier = Modifier,
    uiState: BookCacheSelectorUiState,
    visibleBookItems: List<BookCacheItem>,
    hasBooks: Boolean,
    searchKey: String,
    groups: List<BookGroup>,
    tags: List<String>,
    selectedGroupId: Long?,
    selectedTag: String?,
    onQueryChange: (String) -> Unit,
    onGroupSelect: (Long?) -> Unit,
    onTagSelect: (String?) -> Unit,
    onToggleSelect: (Book) -> Unit,
    onToggleVisible: () -> Unit,
    onResetFilters: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onCancelExport: () -> Unit,
    onDismissMessage: () -> Unit
) {
    val listState = rememberLazyListState()
    val filterKey = "${searchKey.length}:$searchKey:$selectedGroupId:${selectedTag?.length}:$selectedTag"
    var previousFilterKey by rememberSaveable { mutableStateOf(filterKey) }
    LaunchedEffect(filterKey) {
        if (filterKey != previousFilterKey) {
            previousFilterKey = filterKey
            listState.scrollToItem(0)
        }
    }
    val loadFailed = uiState is BookCacheSelectorUiState.Error && uiState.operation == BookCacheOperation.Load
    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = AppDimens.cacheSelectorHorizontalPadding,
                vertical = AppDimens.cacheSelectorSpacing
            ),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)
        ) {
            item(key = "cache_filters") {
                BookCacheFilters(
                    searchKey = searchKey,
                    groups = groups,
                    tags = tags,
                    selectedGroupId = selectedGroupId,
                    selectedTag = selectedTag,
                    onQueryChange = onQueryChange,
                    onGroupSelect = onGroupSelect,
                    onTagSelect = onTagSelect
                )
            }
            if (uiState !is BookCacheSelectorUiState.Idle) {
                item(key = "cache_status") {
                    BookCacheStatusPane(uiState = uiState, onRetry = onRetry,
                        onCancelExport = onCancelExport, onDismiss = onDismissMessage)
                }
            }
            if (uiState !is BookCacheSelectorUiState.Loading && !loadFailed) {
                item(key = "cache_results") {
                    BookCacheResultsBar(
                        visibleBookItems = visibleBookItems,
                        enabled = uiState.canEditSelection,
                        onToggleVisible = onToggleVisible
                    )
                }
                if (visibleBookItems.isEmpty()) {
                    item(key = "cache_empty") {
                        BookCacheEmptyState(hasBooks = hasBooks,
                            onResetFilters = onResetFilters, onRefresh = onRefresh)
                    }
                } else {
                    items(visibleBookItems, key = { it.book.bookUrl }) { bookItem ->
                        BookCacheItemCard(bookItem = bookItem, enabled = uiState.canEditSelection,
                            onToggleSelect = { onToggleSelect(bookItem.book) })
                    }
                }
            }
        }
        VerticalScrollbar(state = listState, modifier = Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun BookCacheResultsBar(
    visibleBookItems: List<BookCacheItem>,
    enabled: Boolean,
    onToggleVisible: () -> Unit
) {
    val allSelected = visibleBookItems.isNotEmpty() && visibleBookItems.all { it.isSelected }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.bcs_results_count, visibleBookItems.size,
                visibleBookItems.count { it.isSelected }),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(
            onClick = onToggleVisible,
            modifier = Modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget),
            enabled = enabled && visibleBookItems.isNotEmpty()
        ) {
            Text(stringResource(if (allSelected) R.string.bcs_deselect_results else R.string.bcs_select_results))
        }
    }
}