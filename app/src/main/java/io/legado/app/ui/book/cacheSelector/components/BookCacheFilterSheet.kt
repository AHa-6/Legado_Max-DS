package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.book.cacheSelector.BookCacheFilterUiState
import io.legado.app.ui.book.cacheSelector.BookCacheGroup
import io.legado.app.ui.book.cacheSelector.BookCacheListUiState
import io.legado.app.ui.book.cacheSelector.GROUP_FILTER_NONE
import io.legado.app.ui.theme.AppDimens

/** 独立 LazyColumn 保证大量分组/标签仍可滚动；不嵌入共享面板的 verticalScroll。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookCacheFilterSheet(
    modifier: Modifier = Modifier,
    filterState: BookCacheFilterUiState,
    listState: BookCacheListUiState,
    groups: List<BookCacheGroup>,
    tags: List<String>,
    onGroupSelect: (Long?) -> Unit,
    onTagSelect: (String?) -> Unit,
    onResetFilters: () -> Unit,
    onDismiss: () -> Unit
) {
    val displayedTags = remember(tags, filterState.tag) {
        val selectedTag = filterState.tag
        if (selectedTag != null && tags.none { it.equals(selectedTag, ignoreCase = true) }) {
            listOf(selectedTag) + tags
        } else tags
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) }
    ) {
        // 灰阶必须在内容根，避免宿主 offset 将离屏图层裁断；顶部 inset 不随拖动反复消耗。
        Column(
            modifier = Modifier.fillMaxWidth().eInkGrayscale()
                .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                .padding(horizontal = AppDimens.cacheSelectorHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.bcs_v2_filter_title), modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget)) {
                    Text(stringResource(R.string.bcs_v2_close_filters))
                }
            }
            Text(stringResource(R.string.bcs_v2_filter_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = AppDimens.dialogEditMaxHeight).weight(1f, fill = false)
            ) {
                item(key = "group_heading") { BookCacheFilterHeading(label = stringResource(R.string.bcs_group_filter)) }
                item(key = "group_all") {
                    BookCacheFilterOption(label = stringResource(R.string.bcs_all_groups),
                        selected = filterState.groupId == null, onSelect = { onGroupSelect(null) })
                }
                items(groups, key = { "group:${it.id}" }, contentType = { "option" }) { group ->
                    BookCacheFilterOption(label = group.name, selected = filterState.groupId == group.id,
                        onSelect = { onGroupSelect(group.id) })
                }
                if (filterState.groupId != null && filterState.groupId != GROUP_FILTER_NONE &&
                    groups.none { it.id == filterState.groupId }) {
                    item(key = "group_missing") {
                        BookCacheFilterOption(label = stringResource(R.string.bcs_v2_missing_group),
                            selected = true, onSelect = { onGroupSelect(null) })
                    }
                }
                item(key = "group_none") {
                    BookCacheFilterOption(label = stringResource(R.string.no_group),
                        selected = filterState.groupId == GROUP_FILTER_NONE, onSelect = { onGroupSelect(GROUP_FILTER_NONE) })
                }
                item(key = "tag_heading") {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    BookCacheFilterHeading(label = stringResource(R.string.bcs_tag_filter))
                }
                item(key = "tag_all") {
                    BookCacheFilterOption(label = stringResource(R.string.bcs_all_tags),
                        selected = filterState.tag == null, onSelect = { onTagSelect(null) })
                }
                items(displayedTags, key = { "tag:$it" }, contentType = { "option" }) { tag ->
                    BookCacheFilterOption(label = tag, selected = filterState.tag?.equals(tag, ignoreCase = true) == true,
                        onSelect = { onTagSelect(tag) })
                }
                if (displayedTags.isEmpty()) {
                    item(key = "tag_empty") {
                        Text(stringResource(R.string.bcs_v2_no_tags), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = AppDimens.cacheSelectorSpacing))
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.bcs_results_count, listState.books.size, listState.visibleSelectedCount),
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onResetFilters, enabled = filterState.hasConditions,
                    modifier = Modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget)) {
                    Text(stringResource(R.string.bcs_v2_clear_conditions))
                }
            }
        }
    }
}

@Composable
private fun BookCacheFilterHeading(modifier: Modifier = Modifier, label: String) {
    Text(label, modifier = modifier.padding(vertical = AppDimens.cacheSelectorSpacing),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun BookCacheFilterOption(
    modifier: Modifier = Modifier,
    label: String,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = AppDimens.cacheSelectorTouchTarget)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.weight(1f).padding(vertical = AppDimens.cacheSelectorSpacing),
            style = MaterialTheme.typography.bodyMedium)
    }
}