package io.legado.app.ui.book.toc

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.data.entities.BookChapter
import io.legado.app.ui.theme.AppDimens

/** 紧凑模式把字数留在行尾，当前章同时通过竖条、字重和选中语义标出。 */
@Composable
internal fun CompactChapterRow(
    modifier: Modifier = Modifier,
    chapter: BookChapter,
    title: String,
    isCurrent: Boolean,
    isCurrentVolume: Boolean,
    collapsed: Boolean,
    hasSubChapters: Boolean,
    cached: Boolean,
    showWordCount: Boolean,
    fullTitle: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val highlighted = isCurrent || isCurrentVolume
    val detail = if (highlighted) colors.primary else colors.onSurfaceVariant
    val volumeAction = if (hasSubChapters) {
        stringResource(if (collapsed) R.string.expand else R.string.homepage_collapse)
    } else null
    val locked = chapter.isVip && !chapter.isPay
    val start = when {
        hasSubChapters -> AppDimens.panelHorizontalPadding
        locked -> AppDimens.catalogLockStart
        else -> AppDimens.catalogChapterStart
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AppDimens.catalogCompactRowHeight)
            .drawBehind {
                // 列表项高度由实际排版决定，包括多行标题和放大字体。
                if (isCurrent) {
                    drawRect(colors.primary, size = Size(AppDimens.catalogCurrentMarkWidth.toPx(), size.height))
                }
            }
            .semantics(mergeDescendants = true) { selected = isCurrent }
            .clickable(enabled = !chapter.isVolume || hasSubChapters, onClickLabel = volumeAction, onClick = onClick)
            .padding(
                start = start,
                end = AppDimens.catalogChapterEnd,
                top = AppDimens.catalogCompactRowVerticalPadding,
                bottom = AppDimens.catalogCompactRowVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasSubChapters) {
            Image(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                colorFilter = ColorFilter.tint(detail),
                modifier = Modifier.size(AppDimens.catalogSmallIconSize).rotate(if (collapsed) -90f else 0f),
            )
        }
        if (locked) {
            Image(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                colorFilter = ColorFilter.tint(colors.error),
                modifier = Modifier.width(AppDimens.catalogChapterStart - AppDimens.catalogLockStart)
                    .size(AppDimens.shelfMetaIconSize),
            )
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = if (highlighted) colors.primary else colors.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (highlighted || chapter.isVolume) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = if (fullTitle) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(AppDimens.panelRowTrailingSpacing))
        if (showWordCount && !chapter.wordCount.isNullOrBlank() && !chapter.isVolume) {
            Text(
                text = chapter.wordCount.orEmpty(),
                color = detail,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
            )
        } else if (!cached) {
            Image(
                imageVector = Icons.Outlined.DownloadForOffline,
                contentDescription = null,
                colorFilter = ColorFilter.tint(detail),
                modifier = Modifier.size(AppDimens.catalogSmallIconSize),
            )
        }
    }
}
