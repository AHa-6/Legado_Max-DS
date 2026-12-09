package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.BookCacheItem
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.widget.components.AppBookCover

/** 封面、书籍信息和复选状态合成一行；只提供一个切换动作。 */
@Composable
internal fun BookCacheItemCard(
    modifier: Modifier = Modifier,
    bookItem: BookCacheItem,
    enabled: Boolean,
    onToggleSelect: () -> Unit
) {
    val accentColor = pageAccentColor()
    val selectionDescription = stringResource(
        if (bookItem.isSelected) R.string.bcs_selected else R.string.bcs_not_selected
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = composeActionShape(),
        color = if (bookItem.isSelected) bookCacheSelectionColor() else Color.Transparent
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = AppDimens.cacheSelectorTouchTarget)
                .toggleable(value = bookItem.isSelected, enabled = enabled, role = Role.Checkbox,
                    onValueChange = { onToggleSelect() })
                .semantics(mergeDescendants = true) { stateDescription = selectionDescription }
                .padding(horizontal = AppDimens.cacheSelectorSpacing, vertical = AppDimens.cacheSelectorItemPadding),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppBookCover(
                modifier = Modifier.size(AppDimens.cacheSelectorCoverWidth, AppDimens.cacheSelectorCoverHeight),
                name = bookItem.name,
                author = bookItem.author,
                coverPath = bookItem.coverPath,
                galleryIdentity = bookItem.bookUrl,
                sourceOrigin = bookItem.sourceOrigin,
                contentDescription = null
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorTextSpacing)
            ) {
                Text(bookItem.name, style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(bookItem.author.ifBlank { stringResource(R.string.bcs_unknown_author) },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.bcs_cache_size, bookItem.formattedSize),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (bookItem.isSelected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Checkbox(
                checked = bookItem.isSelected,
                onCheckedChange = null,
                modifier = Modifier.size(AppDimens.cacheSelectorTouchTarget),
                enabled = enabled,
                colors = CheckboxDefaults.colors(checkedColor = accentColor)
            )
        }
    }
}