package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.BookCacheFilterUiState
import io.legado.app.ui.book.cacheSelector.BookCacheGroup
import io.legado.app.ui.book.cacheSelector.GROUP_FILTER_NONE
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.theme.pageInputContainerColor

/** 顶部只保留搜索与筛选入口；分组/标签选项移入弹层，生效条件可单独移除。 */
@Composable
internal fun BookCacheFilters(
    modifier: Modifier = Modifier,
    filterState: BookCacheFilterUiState,
    groups: List<BookCacheGroup>,
    onQueryChange: (String) -> Unit,
    onGroupSelect: (Long?) -> Unit,
    onTagSelect: (String?) -> Unit,
    onShowFilters: () -> Unit,
    onResetFilters: () -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorTextSpacing)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BookCacheSearchField(
                modifier = Modifier.weight(1f),
                query = filterState.query,
                onQueryChange = onQueryChange,
                onSearch = { keyboard?.hide(); focusManager.clearFocus() }
            )
            OutlinedButton(
                onClick = {
                    keyboard?.hide()
                    focusManager.clearFocus()
                    onShowFilters()
                },
                modifier = Modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget),
                shape = composeActionShape(),
                contentPadding = PaddingValues(horizontal = AppDimens.cacheSelectorItemPadding)
            ) {
                Image(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(AppDimens.panelRowIconSize),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface)
                )
                Text(
                    text = if (filterState.filterCount == 0) stringResource(R.string.bcs_v2_filter)
                    else stringResource(R.string.bcs_v2_filter_count, filterState.filterCount),
                    modifier = Modifier.padding(start = AppDimens.cacheSelectorTextSpacing),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
        if (filterState.hasConditions) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LazyRow(modifier = Modifier.weight(1f)) {
                    if (filterState.query.isNotBlank()) {
                        item(key = "query") {
                            BookCacheActiveFilter(
                                label = stringResource(R.string.bcs_v2_search_value, filterState.query.trim()),
                                onRemove = { onQueryChange("") }
                            )
                        }
                    }
                    if (filterState.groupId != null) {
                        item(key = "group") {
                            val label = if (filterState.groupId == GROUP_FILTER_NONE) stringResource(R.string.no_group)
                            else groups.firstOrNull { it.id == filterState.groupId }?.name
                                ?: stringResource(R.string.bcs_v2_missing_group)
                            BookCacheActiveFilter(
                                label = stringResource(R.string.bcs_group_value, label),
                                onRemove = { onGroupSelect(null) }
                            )
                        }
                    }
                    if (filterState.tag != null) {
                        item(key = "tag") {
                            BookCacheActiveFilter(
                                label = stringResource(R.string.bcs_tag_value, filterState.tag),
                                onRemove = { onTagSelect(null) }
                            )
                        }
                    }
                }
                TextButton(
                    onClick = onResetFilters,
                    modifier = Modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget)
                ) { Text(stringResource(R.string.bcs_v2_clear_conditions)) }
            }
        }
    }
}

@Composable
private fun BookCacheSearchField(
    modifier: Modifier = Modifier,
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit
) {
    val hint = stringResource(R.string.bcs_search_hint)
    val accent = pageAccentColor()
    Surface(modifier = modifier, shape = composeActionShape(), color = pageInputContainerColor()) {
        Row(
            modifier = Modifier.padding(start = AppDimens.cacheSelectorItemPadding),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                modifier = Modifier.size(AppDimens.panelRowIconSize),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant)
            )
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f)
                    .heightIn(min = AppDimens.cacheSelectorTouchTarget)
                    .semantics { contentDescription = hint },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                decorationBox = { input ->
                    Box(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = AppDimens.cacheSelectorTouchTarget),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (query.isEmpty()) Text(
                            text = hint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        input()
                    }
                }
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(AppDimens.cacheSelectorTouchTarget)) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.bcs_clear_search))
                }
            }
        }
    }
}

@Composable
private fun BookCacheActiveFilter(
    modifier: Modifier = Modifier,
    label: String,
    onRemove: () -> Unit
) {
    val description = stringResource(R.string.bcs_v2_remove_condition, label)
    TextButton(
        onClick = onRemove,
        modifier = modifier.heightIn(min = AppDimens.cacheSelectorTouchTarget)
            .widthIn(max = AppDimens.dialogOptionsMaxHeight)
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentPadding = PaddingValues(horizontal = AppDimens.cacheSelectorSpacing)
    ) {
        Text(label, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Image(
            imageVector = Icons.Default.Close,
            contentDescription = null,
            modifier = Modifier.padding(start = AppDimens.cacheSelectorTextSpacing).size(AppDimens.panelRowIconSize),
            colorFilter = ColorFilter.tint(pageAccentColor())
        )
    }
}
