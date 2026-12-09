package io.legado.app.ui.book.cacheSelector

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.components.BookCacheFilters
import io.legado.app.ui.book.cacheSelector.components.BookCacheFilterSheet
import io.legado.app.ui.book.cacheSelector.components.BookCacheList
import io.legado.app.ui.book.cacheSelector.components.BookCacheSelectionBar
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold

/** 搜索与筛选常驻，选择只改变书籍草稿；当前结果和全局摘要来自同一状态流。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookCacheSelectorScreen(
    viewModel: BookCacheSelectorViewModel = viewModel(),
    onBackClick: () -> Unit,
    onSaveClick: () -> Unit,
    onExportClick: () -> Unit,
    onHelpClick: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState by viewModel.listState.collectAsStateWithLifecycle()
    val filterState by viewModel.filters.collectAsStateWithLifecycle()
    val groups by viewModel.groupFilters.collectAsStateWithLifecycle()
    val tags by viewModel.tagFilters.collectAsStateWithLifecycle()
    val handleBack = {
        when {
            filterState.sheetOpen -> viewModel.dismissFilters()
            uiState is BookCacheSelectorUiState.Exporting -> viewModel.cancelExport()
            else -> onBackClick()
        }
    }
    // 导出取消等待实际 IO 收尾，面板显示时返回只关闭面板。
    BackHandler(enabled = filterState.sheetOpen || uiState is BookCacheSelectorUiState.Exporting,
        onBack = handleBack)
    AppScaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            AppPageTopBar(
                title = stringResource(R.string.bcs_title),
                onBackClick = handleBack,
                actions = {
                    IconButton(onClick = viewModel::loadBooks, enabled = uiState.canEditSelection) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.bcs_refresh))
                    }
                    IconButton(onClick = onHelpClick) {
                        Icon(Icons.Default.HelpOutline, stringResource(R.string.help))
                    }
                }
            )
        },
        bottomBar = {
            BookCacheSelectionBar(
                listState = listState,
                canSave = uiState.canEditSelection,
                onSaveClick = onSaveClick,
                onExportClick = onExportClick
            )
        }
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            BookCacheFilters(
                modifier = Modifier.padding(horizontal = AppDimens.cacheSelectorHorizontalPadding,
                    vertical = AppDimens.cacheSelectorSpacing),
                filterState = filterState,
                groups = groups,
                onQueryChange = viewModel::setSearchQuery,
                onGroupSelect = viewModel::selectGroup,
                onTagSelect = viewModel::selectTag,
                onShowFilters = viewModel::showFilters,
                onResetFilters = viewModel::resetFilters
            )
            BookCacheList(
                modifier = Modifier.weight(1f),
                uiState = uiState,
                listState = listState,
                filterState = filterState,
                onToggleSelect = viewModel::toggleSelect,
                onToggleVisible = { viewModel.toggleVisibleSelection(listState.books) },
                onResetFilters = viewModel::resetFilters,
                onRefresh = viewModel::loadBooks,
                onRetry = {
                    when ((uiState as? BookCacheSelectorUiState.Error)?.operation) {
                        BookCacheOperation.Save -> onSaveClick()
                        BookCacheOperation.Export -> onExportClick()
                        else -> viewModel.loadBooks()
                    }
                },
                onCancelExport = viewModel::cancelExport,
                onDismissMessage = viewModel::dismissMessage
            )
        }
    }
    if (filterState.sheetOpen) {
        BookCacheFilterSheet(
            filterState = filterState,
            listState = listState,
            groups = groups,
            tags = tags,
            onGroupSelect = viewModel::selectGroup,
            onTagSelect = viewModel::selectTag,
            onResetFilters = viewModel::resetFilters,
            onDismiss = viewModel::dismissFilters
        )
    }
}