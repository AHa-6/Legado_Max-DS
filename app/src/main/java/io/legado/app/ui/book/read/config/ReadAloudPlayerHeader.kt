package io.legado.app.ui.book.read.config

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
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
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

/** 顶栏占据自己的布局空间；书页 / 原文既可点击也可横滑。 */
@Composable
internal fun ReadAloudPlayerTopBar(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    showPageIndicator: Boolean,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Row(modifier.fillMaxWidth().heightIn(min = AppDimens.playerTopBarTouchSize)
        .padding(horizontal = AppDimens.bookInfoSectionSpacing),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onAction(Command.MINIMIZE) }) {
            Icon(Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.read_aloud_player_minimize))
        }
        Text(stringResource(R.string.read_aloud), modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall, color = ReadAloudPlayerColors.onSurface)
        if (showPageIndicator) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ReadAloudPlayerPage.entries.forEach { page ->
                    val selected = playerState.page == page
                    val label = stringResource(if (page == ReadAloudPlayerPage.COVER)
                        R.string.tts_player_book_page else R.string.tts_player_text)
                    Box(Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)
                        .widthIn(min = AppDimens.bookInfoTouchTarget)
                        .selectable(selected = selected, role = Role.Tab,
                            onClick = { onAction(ReadAloudPlayerAction.SelectPage(page)) })
                        .padding(horizontal = AppDimens.bookInfoSectionSpacing), contentAlignment = Alignment.Center) {
                        Surface(shape = composeActionShape(),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else androidx.compose.ui.graphics.Color.Transparent) {
                            Text(label, Modifier.padding(horizontal = AppDimens.bookInfoSectionSpacing,
                                vertical = AppDimens.bookInfoSmallSpacing),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        IconButton(onClick = { onAction(Command.MORE) }) {
            Icon(Icons.Rounded.MoreHoriz, contentDescription = stringResource(R.string.more))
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
