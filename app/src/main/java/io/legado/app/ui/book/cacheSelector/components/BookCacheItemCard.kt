package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.BookCacheItem
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.theme.pageCardContainerColor
import io.legado.app.ui.widget.components.AppBookCover

/** 整行只有一个复选动作；封面与尾部复选框均不制造重复读屏节点。 */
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
        shape = composePanelShape(),
        color = if (bookItem.isSelected) bookCacheSelectionColor() else pageCardContainerColor(),
        border = BorderStroke(
            AppDimens.cacheSelectorBorderWidth,
            if (bookItem.isSelected) accentColor else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AppDimens.cacheSelectorTouchTarget)
                .toggleable(
                    value = bookItem.isSelected,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onValueChange = { onToggleSelect() }
                )
                .semantics(mergeDescendants = true) { stateDescription = selectionDescription }
                .padding(AppDimens.cacheSelectorItemPadding),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppBookCover(
                modifier = Modifier.size(AppDimens.cacheSelectorCoverWidth, AppDimens.cacheSelectorCoverHeight),
                name = bookItem.book.name,
                author = bookItem.book.getRealAuthor(),
                coverPath = bookItem.book.getDisplayCover(),
                galleryIdentity = bookItem.book.bookUrl,
                sourceOrigin = bookItem.book.origin,
                contentDescription = null
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppDimens.cacheSelectorTextSpacing)
            ) {
                Text(
                    text = bookItem.book.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = bookItem.book.getRealAuthor().ifBlank { stringResource(R.string.bcs_unknown_author) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.bcs_cache_size, bookItem.formattedSize),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
