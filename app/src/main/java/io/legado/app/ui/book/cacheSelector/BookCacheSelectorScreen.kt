package io.legado.app.ui.book.cacheSelector

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.components.BookCacheList
import io.legado.app.ui.book.cacheSelector.components.BookCacheSelectionBar
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold

/** 页面仅收集状态与接线；选择只作用于当前筛选结果。 */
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
    val bookItems by viewModel.bookItems.collectAsStateWithLifecycle()
    val selectedCount by viewModel.selectedCount.collectAsStateWithLifecycle()
    val totalSelectedSize by viewModel.totalSelectedSize.collectAsStateWithLifecycle()
    val groupFilters by viewModel.groupFilters.collectAsStateWithLifecycle()
    val tagFilters by viewModel.tagFilters.collectAsStateWithLifecycle()
    val userGroupMask by viewModel.userGroupMask.collectAsStateWithLifecycle()
    val selectedGroupId by viewModel.selectedGroupId.collectAsStateWithLifecycle()
    val selectedTag by viewModel.selectedTag.collectAsStateWithLifecycle()
    var searchKey by rememberSaveable { mutableStateOf("") }
    val visibleBookItems = remember(bookItems, searchKey, selectedGroupId, userGroupMask, selectedTag) {
        filterBookCacheItems(bookItems, searchKey, selectedGroupId, userGroupMask, selectedTag)
    }
    val resetFilters = {
        searchKey = ""
        viewModel.selectGroup(null)
        viewModel.selectTag(null)
    }
    val canSave = uiState.canEditSelection
    // 导出取消需等实际 IO 收尾，期间留在本页，避免并发导出共用临时目录。
    BackHandler(enabled = uiState is BookCacheSelectorUiState.Exporting) {
        viewModel.cancelExport()
    }
    AppScaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            AppPageTopBar(
                title = stringResource(R.string.bcs_title),
                onBackClick = {
                    if (uiState is BookCacheSelectorUiState.Exporting) viewModel.cancelExport()
                    else onBackClick()
                },
                actions = {
                    IconButton(onClick = onHelpClick) {
                        Icon(Icons.Default.HelpOutline, stringResource(R.string.help))
                    }
                }
            )
        },
        bottomBar = {
            BookCacheSelectionBar(
                selectedCount = selectedCount,
                totalSize = totalSelectedSize,
                canSave = canSave,
                onSaveClick = onSaveClick,
                onExportClick = onExportClick
            )
        }
    ) { paddingValues ->
        BookCacheList(
            modifier = Modifier.padding(paddingValues),
            uiState = uiState,
            visibleBookItems = visibleBookItems,
            hasBooks = bookItems.isNotEmpty(),
            searchKey = searchKey,
            groups = groupFilters,
            tags = tagFilters,
            selectedGroupId = selectedGroupId,
            selectedTag = selectedTag,
            onQueryChange = { searchKey = it },
            onGroupSelect = viewModel::selectGroup,
            onTagSelect = viewModel::selectTag,
            onToggleSelect = viewModel::toggleSelect,
            onToggleVisible = {
                if (viewModel.isAllSelected(visibleBookItems)) {
                    viewModel.deselectBooks(visibleBookItems.map { it.book })
                } else {
                    viewModel.selectBooks(visibleBookItems.map { it.book })
                }
            },
            onResetFilters = resetFilters,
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
