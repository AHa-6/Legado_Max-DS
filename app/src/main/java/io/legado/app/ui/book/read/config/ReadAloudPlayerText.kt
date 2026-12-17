package io.legado.app.ui.book.read.config

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import io.legado.app.ui.theme.composePanelShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens

/**
 * 整章正文。
 *
 * 与旧实现的三点差别：
 * 1. 不再用「卡片」包每一段。旧版每段一个 `Surface`，正文被切成一条条色块，
 *    朗读时眼睛跟不上；NG 的做法是**同一条文本流**，只有当前段加粗提亮、其余压暗。
 * 2. 当前段用 `titleMedium` 的粗体，非当前段用 `bodyMedium` 的常规字重，
 *    靠字号与字重区分，而不是靠背景色反转（反转让整页忽明忽暗）。
 * 3. 自动滚动用 `scrollToItem` 加一次防抖判断：正在被用户拖动时不抢滚动位置，
 *    否则用户想看下一段时会被"回到当前段"反复拽回去。
 *
 * 段落 id 是服务侧的段落下标，不是列表下标：多人模式下服务会把一个段落切成多个
 * 角色子单元，列表下标与朗读坐标不再一致，所以高亮必须按 id 匹配。
 */
@Composable
internal fun ReadAloudPlayerText(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val listState = rememberLazyListState()
    val currentIndex = readAloudPlayerParagraphListIndex(playerState.paragraphs, playerState.currentParagraph)
    LaunchedEffect(playerState.bookUrl, playerState.chapterIndex, currentIndex) {
        if (currentIndex >= 0 && !listState.isScrollInProgress) {
            listState.scrollToItem(currentIndex)
        }
    }
    if (playerState.textLoading) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            PlayerLoadingBars()
        }
        return
    }
    if (playerState.paragraphs.isEmpty()) {
        PlayerTextPlaceholder(modifier = modifier, playerState = playerState, onAction = onAction)
        return
    }
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .clip(composePanelShape())
            .background(LocalReadAloudImmersiveColors.current.sheet.copy(alpha = AppDimens.PLAYER_TEXT_SURFACE_ALPHA)),
        contentPadding = PaddingValues(
            horizontal = AppDimens.playerParagraphPaddingHorizontal,
            vertical = AppDimens.playerParagraphPaddingVertical,
        ),
        verticalArrangement = Arrangement.spacedBy(AppDimens.playerParagraphSpacing),
    ) {
        itemsIndexed(
            items = playerState.paragraphs,
            key = { index, item -> "${item.id}:$index" },
        ) { _, paragraph ->
            val active = paragraph.id == playerState.currentParagraph
            Text(
                text = paragraph.text,
                modifier = Modifier.fillMaxWidth(),
                style = if (active) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) ReadAloudPlayerColors.onSurface else ReadAloudPlayerColors.onSurfaceSubtle,
            )
        }
    }
}

/**
 * 正文不可用时的兜底。
 *
 * 这里刻意保留「当前正在念的那一段」：章节正文取不到（源失效、排版失败）时，
 * 服务已经合成好的那一段仍然可以显示，用户至少知道现在在听什么。
 */
@Composable
private fun PlayerTextPlaceholder(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(AppDimens.playerParagraphPaddingHorizontal),
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSpacing),
    ) {
        if (playerState.previewText.isNotBlank()) {
            Text(
                text = stringResource(R.string.read_aloud_player_current_text),
                style = MaterialTheme.typography.labelMedium,
                color = ReadAloudPlayerColors.onSurfaceMuted,
            )
            Text(
                text = playerState.previewText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ReadAloudPlayerColors.onSurface,
            )
        }
        Text(
            text = stringResource(
                if (playerState.textFailed) R.string.read_aloud_player_text_failed
                else R.string.read_aloud_player_text_pending,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = ReadAloudPlayerColors.onSurfaceMuted,
        )
        TextButton(
            onClick = { onAction(Command.RETRY_TEXT) },
            enabled = playerState.hasBook,
            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
        ) {
            Text(
                text = stringResource(R.string.read_aloud_player_reload_text),
                color = ReadAloudPlayerColors.onSurface,
            )
        }
    }
}