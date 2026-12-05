package io.legado.app.ui.book.info

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.card.GlassCard

/** 四格沿用蝶书的书架、目录、分组与阅读记录，分组长按设置标签。 */
@Composable
fun BookInfoActions(
    modifier: Modifier = Modifier,
    inBookshelf: Boolean = false,
    onShelfClick: () -> Unit = {},
    onTocClick: () -> Unit = {},
    onGroupClick: () -> Unit = {},
    onTagLongClick: () -> Unit = {},
    onReadRecordClick: () -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(
            horizontal = AppDimens.screenPadding, vertical = AppDimens.bookInfoSectionSpacing),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSectionSpacing),
    ) {
        BookInfoActionCard(Modifier.weight(1f),
            stringResource(if (inBookshelf) R.string.already_in_bookshelf else R.string.add_to_bookshelf),
            if (inBookshelf) Icons.Outlined.Book else Icons.Default.BookmarkAdd,
            onClick = onShelfClick)
        BookInfoActionCard(Modifier.weight(1f), stringResource(R.string.view_toc),
            Icons.AutoMirrored.Outlined.FormatListBulleted, onClick = onTocClick)
        BookInfoActionCard(Modifier.weight(1f), stringResource(R.string.group),
            Icons.Default.Label, onClick = onGroupClick, onLongClick = onTagLongClick,
            onLongClickLabel = stringResource(R.string.book_tag))
        BookInfoActionCard(Modifier.weight(1f), stringResource(R.string.read_record),
            Icons.Default.Timeline, onClick = onReadRecordClick)
    }
}

@Composable
private fun BookInfoActionCard(
    modifier: Modifier = Modifier,
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    // 全局旧主题可能让 surface 与 surfaceContainer 完全相等，轻微调色和描边保证边界。
    val container = lerp(scheme.surfaceContainerLow, scheme.primary, 0.08f)
    GlassCard(
        modifier = modifier.heightIn(min = AppDimens.bookInfoActionMinHeight)
            .semantics(mergeDescendants = true) { role = Role.Button },
        containerColor = container,
        contentColor = scheme.onSurface,
        border = BorderStroke(AppDimens.manageCardBorderWidth, scheme.outlineVariant),
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = AppDimens.bookInfoSectionSpacing,
                vertical = AppDimens.bookInfoSpacing),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
        ) {
            Icon(icon, null, Modifier.size(AppDimens.bookInfoIconSize), tint = scheme.primary)
            Text(text = label, style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

/** FAB 与头部、正文使用宿主传下来的同一份封面色板。 */
@Composable
fun BookInfoBottomActionBar(
    modifier: Modifier = Modifier,
    onReadClick: () -> Unit = {},
) {
    ExtendedFloatingActionButton(
        modifier = modifier.padding(AppDimens.screenPadding),
        onClick = onReadClick,
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        icon = { Icon(Icons.Filled.Book, null, Modifier.size(AppDimens.bookInfoFabIconSize)) },
        text = { Text(stringResource(R.string.reading), style = MaterialTheme.typography.labelLarge) },
    )
}