package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.data.entities.BookGroup
import io.legado.app.ui.book.cacheSelector.GROUP_FILTER_NONE
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.AppSearchBar

/** 搜索始终可见，清空单独占 48dp；筛选行标注领域，避免分组与标签同名时混淆。 */
@Composable
internal fun BookCacheFilters(
    modifier: Modifier = Modifier,
    searchKey: String,
    groups: List<BookGroup>,
    tags: List<String>,
    selectedGroupId: Long?,
    selectedTag: String?,
    onQueryChange: (String) -> Unit,
    onGroupSelect: (Long?) -> Unit,
    onTagSelect: (String?) -> Unit
) {
    val searchHint = stringResource(R.string.bcs_search_hint)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorTextSpacing)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 共享组件内部为 36dp；前置 min 约束让内部 height 遵循 48dp 下限。
            AppSearchBar(
                query = searchKey,
                onQueryChange = onQueryChange,
                hint = searchHint,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = AppDimens.cacheSelectorTouchTarget)
                    .semantics(mergeDescendants = true) { contentDescription = searchHint },
                showClearButton = false,
                contentPadding = PaddingValues(AppDimens.cacheSelectorZeroPadding)
            )
            IconButton(
                onClick = { onQueryChange("") },
                modifier = Modifier.size(AppDimens.cacheSelectorTouchTarget),
                enabled = searchKey.isNotEmpty()
            ) {
                Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.bcs_clear_search))
            }
        }
        BookCacheGroupFilters(
            groups = groups,
            selectedGroupId = selectedGroupId,
            onSelect = onGroupSelect
        )
        BookCacheTagFilters(tags = tags, selectedTag = selectedTag, onSelect = onTagSelect)
    }
}

@Composable
private fun BookCacheGroupFilters(
    groups: List<BookGroup>,
    selectedGroupId: Long?,
    onSelect: (Long?) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.bcs_group_filter),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)) {
            item(key = "all_groups") {
                BookCacheFilterChip(
                    label = stringResource(R.string.bcs_all_groups),
                    description = stringResource(R.string.bcs_group_value, stringResource(R.string.bcs_all_groups)),
                    selected = selectedGroupId == null,
                    onClick = { onSelect(null) }
                )
            }
            items(groups, key = { it.groupId }) { group ->
                BookCacheFilterChip(
                    label = group.groupName,
                    description = stringResource(R.string.bcs_group_value, group.groupName),
                    selected = selectedGroupId == group.groupId,
                    onClick = { onSelect(group.groupId) }
                )
            }
            item(key = "ungrouped") {
                BookCacheFilterChip(
                    label = stringResource(R.string.no_group),
                    description = stringResource(R.string.bcs_group_value, stringResource(R.string.no_group)),
                    selected = selectedGroupId == GROUP_FILTER_NONE,
                    onClick = { onSelect(GROUP_FILTER_NONE) }
                )
            }
        }
    }
}

@Composable
private fun BookCacheTagFilters(
    tags: List<String>,
    selectedTag: String?,
    onSelect: (String?) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.bcs_tag_filter),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing)) {
            item(key = "all_tags") {
                BookCacheFilterChip(
                    label = stringResource(R.string.bcs_all_tags),
                    description = stringResource(R.string.bcs_tag_value, stringResource(R.string.bcs_all_tags)),
                    selected = selectedTag == null,
                    onClick = { onSelect(null) }
                )
            }
            items(tags, key = { it }) { tag ->
                BookCacheFilterChip(
                    label = tag,
                    description = stringResource(R.string.bcs_tag_value, tag),
                    selected = selectedTag == tag,
                    onClick = { onSelect(tag) }
                )
            }
        }
    }
}

@Composable
private fun BookCacheFilterChip(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = AppDimens.cacheSelectorTouchTarget)
            .widthIn(min = AppDimens.cacheSelectorTouchTarget)
            .semantics { contentDescription = description },
        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
        shape = composeActionShape(),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = bookCacheSelectionColor(),
            selectedLabelColor = MaterialTheme.colorScheme.onSurface
        )
    )
}