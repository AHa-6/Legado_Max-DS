package io.legado.app.ui.book.read.config

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens

/** 顶栏占据自己的布局空间；书页 / 原文既可点击也可横滑。 */
@Composable
internal fun ReadAloudPlayerTopBar(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    showPageIndicator: Boolean,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val contentColor = ReadAloudPlayerColors.onSurface
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = AppDimens.playerTopBarTouchSize)
            .padding(horizontal = AppDimens.bookInfoSectionSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { onAction(Command.MINIMIZE) },
            modifier = Modifier.size(AppDimens.playerTopBarTouchSize),
        ) {
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.read_aloud_player_minimize),
                modifier = Modifier.size(AppDimens.playerTopBarIconSize),
                tint = contentColor,
            )
        }
        Text(
            text = stringResource(R.string.read_aloud),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (showPageIndicator) {
            Row(Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                ReadAloudPlayerPage.entries.forEach { page ->
                    val selected = playerState.page == page
                    val label = stringResource(if (page == ReadAloudPlayerPage.COVER)
                        R.string.tts_player_book_page else R.string.tts_player_text)
                    Box(
                        modifier = Modifier
                            .sizeIn(minWidth = AppDimens.playerTopBarTouchSize, minHeight = AppDimens.playerTopBarTouchSize)
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = { onAction(ReadAloudPlayerAction.SelectPage(page)) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            modifier = Modifier.padding(AppDimens.bookInfoSectionSpacing),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (selected) {
                            HorizontalDivider(
                                modifier = Modifier.align(Alignment.BottomCenter)
                                    .padding(bottom = AppDimens.bookInfoSmallSpacing)
                                    .width(AppDimens.playerPageIndicatorWidthSelected),
                                thickness = AppDimens.compactTopBarProgressStroke,
                                color = ReadAloudPlayerColors.accent,
                            )
                        }
                    }
                }
            }
        }
        IconButton(
            onClick = { onAction(Command.MORE) },
            modifier = Modifier.size(AppDimens.playerTopBarTouchSize),
        ) {
            Icon(
                Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(R.string.more),
                modifier = Modifier.size(AppDimens.playerTopBarIconSize),
                tint = contentColor,
            )
        }
    }
}

internal fun Modifier.readAloudPageSwipe(
    page: ReadAloudPlayerPage,
    thresholdPx: Float,
    onAction: (ReadAloudPlayerAction) -> Unit,
): Modifier = pointerInput(page, thresholdPx) {
    var horizontal = 0f
    detectHorizontalDragGestures(
        onDragStart = { horizontal = 0f },
        onDragCancel = { horizontal = 0f },
        onDragEnd = {
            when {
                horizontal < -thresholdPx && page == ReadAloudPlayerPage.COVER ->
                    onAction(ReadAloudPlayerAction.SelectPage(ReadAloudPlayerPage.TEXT))
                horizontal > thresholdPx && page == ReadAloudPlayerPage.TEXT ->
                    onAction(ReadAloudPlayerAction.SelectPage(ReadAloudPlayerPage.COVER))
            }
            horizontal = 0f
        },
    ) { _, amount -> horizontal += amount }
}

/** 下拉收起只挂在顶栏，保留正文列表的纵向滚动。 */
internal fun Modifier.readAloudHeaderCollapse(thresholdPx: Float, onCollapse: () -> Unit): Modifier =
    pointerInput(thresholdPx) {
        var distance = 0f
        detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onVerticalDrag = { _, amount -> distance += amount },
            onDragEnd = { if (distance > thresholdPx) onCollapse() },
        )
    }
