package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppBookCover

/** 封面与三段上下文共享剩余空间；底部控制区由外层先测量，短屏不撑出视口。 */
@Composable
internal fun ReadAloudPlayerCoverPage(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    contentPadding: PaddingValues,
    dense: Boolean,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize().padding(contentPadding)) {
        val panelHeight = minOf(
            AppDimens.playerInfoCardMaxHeight,
            maxHeight * AppDimens.PLAYER_PREVIEW_HEIGHT_FRACTION,
        )
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                val coverWidth = minOf(
                    AppDimens.playerCoverMaxWidth, maxWidth,
                    maxHeight * AppDimens.PLAYER_COVER_ASPECT,
                )
                ReadAloudPlayerCover(
                    playerState = playerState,
                    modifier = Modifier.size(
                        width = coverWidth,
                        height = coverWidth / AppDimens.PLAYER_COVER_ASPECT,
                    ),
                )
            }
            Text(
                text = playerState.bookName.ifBlank { stringResource(R.string.read_aloud_player_no_book) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = AppDimens.bookInfoSpacing)
                    .semantics(mergeDescendants = true) {},
                style = MaterialTheme.typography.titleLarge,
                color = ReadAloudPlayerColors.onSurface,
                textAlign = TextAlign.Center,
                maxLines = if (dense) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (playerState.bookAuthor.isNotBlank() && !dense) {
                Text(
                    text = playerState.bookAuthor,
                    modifier = Modifier.padding(top = AppDimens.bookInfoSmallSpacing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ReadAloudPlayerColors.onSurfaceMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = playerState.chapterTitle.ifBlank { stringResource(R.string.read_aloud_player_preparing) },
                modifier = Modifier.fillMaxWidth().padding(top = AppDimens.bookInfoSectionSpacing),
                style = MaterialTheme.typography.titleSmall,
                color = ReadAloudPlayerColors.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ReadAloudPlayerInfoCard(
                playerState = playerState,
                modifier = Modifier
                    .padding(top = AppDimens.bookInfoSmallSpacing)
                    .heightIn(max = panelHeight),
            )
        }
    }
}

/**
 * 正文页：顶部小封面信息行 + 整章段落。
 *
 * 正文用「同一条文本流 + 当前段提亮」，不再给每段包一张卡片：
 * 旧版每段一个 `Surface`，正文被切成一条条色块，朗读时眼睛跟不上。
 */
@Composable
internal fun ReadAloudPlayerTextPage(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    contentPadding: PaddingValues,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Column(modifier = modifier.fillMaxSize().padding(contentPadding)) {
        ReadAloudPlayerTextHeader(playerState)
        ReadAloudPlayerText(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            playerState = playerState,
            onAction = onAction,
        )
    }
}

/**
 * 封面页的三段式阅读上下文：前段与后段弱化，正在朗读的一段作为视觉锚点。
 * 面板沿用半透明深色玻璃层；正文超过卡片高度时在面板内滚动，不裁掉内容。
 */
@Composable
private fun ReadAloudPlayerInfoCard(
    playerState: ReadAloudPlayerState,
    modifier: Modifier = Modifier,
) {
    val window = readAloudPlayerParagraphWindow(
        paragraphs = playerState.paragraphs,
        currentParagraph = playerState.currentParagraph,
        fallbackText = playerState.previewText,
    )
    val currentText = window.current ?: stringResource(R.string.read_aloud_player_preparing)
    val listState = rememberLazyListState()
    val currentItem = if (window.previous == null) 0 else 1
    LaunchedEffect(playerState.bookUrl, playerState.chapterIndex, playerState.currentParagraph, currentItem) {
        // 短屏先保证当前段可见；前段仍留在同一列表中，可向上查看。
        if (!listState.isScrollInProgress) listState.scrollToItem(currentItem)
    }
    PlayerGlassSurface(
        modifier = modifier.fillMaxWidth(),
        containerAlpha = AppDimens.PLAYER_GLASS_ALPHA_LIGHT,
        elevation = AppDimens.playerVoicePillElevation,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                horizontal = AppDimens.playerInfoCardPaddingHorizontal,
                vertical = AppDimens.playerInfoCardPaddingVertical,
            ),
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
        ) {
            window.previous?.let { text ->
                item(key = "previous") {
                    ReadAloudPlayerPreviewParagraph(
                        text = text,
                        emphasized = false,
                    )
                }
            }
            item(key = "current") {
                ReadAloudPlayerPreviewParagraph(
                    text = currentText,
                    emphasized = true,
                )
            }
            window.next?.let { text ->
                item(key = "next") {
                    ReadAloudPlayerPreviewParagraph(
                        text = text,
                        emphasized = false,
                    )
                }
            }
        }
    }
}

/** 摘要沿用 NG 的文本清理与 160 字上限；当前段突出，邻段只作轻量预览。 */
@Composable
private fun ReadAloudPlayerPreviewParagraph(
    text: String,
    emphasized: Boolean,
) {
    Text(
        text = readAloudPlayerPreviewText(text),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        style = if (emphasized) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall,
        color = if (emphasized) ReadAloudPlayerColors.onSurface else ReadAloudPlayerColors.onSurfaceMuted,
        fontWeight = if (emphasized) androidx.compose.ui.text.font.FontWeight.SemiBold
            else androidx.compose.ui.text.font.FontWeight.Normal,
        textAlign = TextAlign.Center,
        maxLines = if (emphasized) Int.MAX_VALUE else 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * 单张封面。
 *
 * AppBookCover 直接消费背景与取色共用的统一加载结果；默认封面叠字和动画仍由
 * 统一组件维护。播放器只定义外层阴影与封面圆角。
 */
@Composable
private fun ReadAloudPlayerCover(
    playerState: ReadAloudPlayerState,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .shadow(
                elevation = AppDimens.bookInfoSourceIconSize,
                shape = RoundedCornerShape(AppDimens.playerCoverCornerRadius),
                ambientColor = Color.Black.copy(alpha = 0.32f),
                spotColor = Color.Black.copy(alpha = 0.36f),
            ),
    ) {
        AppBookCover(
            modifier = Modifier.fillMaxSize(),
            artwork = LocalReadAloudCoverArtwork.current,
            name = playerState.bookName,
            author = playerState.bookAuthor,
            contentDescription = playerState.bookName.ifBlank { stringResource(R.string.img_cover) },
            cornerRadius = AppDimens.playerCoverCornerRadius,
        )
    }
}

/** 正文页顶部信息行：小封面 + 书名 + 章节名（高度固定，不随正文滚动）。 */
@Composable
private fun ReadAloudPlayerTextHeader(playerState: ReadAloudPlayerState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppDimens.playerTextHeaderHeight)
            .padding(bottom = AppDimens.bookInfoSectionSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSpacing),
    ) {
        AppBookCover(
            modifier = Modifier.size(
                width = AppDimens.playerTextHeaderHeight * AppDimens.PLAYER_COVER_ASPECT,
                height = AppDimens.playerTextHeaderHeight,
            ),
            artwork = LocalReadAloudCoverArtwork.current,
            name = playerState.bookName,
            author = playerState.bookAuthor,
            contentDescription = null,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playerState.bookName.ifBlank {
                    stringResource(R.string.read_aloud_player_no_book)
                },
                style = MaterialTheme.typography.titleSmall,
                color = ReadAloudPlayerColors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = playerState.chapterTitle.ifBlank {
                    stringResource(R.string.read_aloud_player_preparing)
                },
                modifier = Modifier.padding(top = AppDimens.bookInfoSmallSpacing),
                style = MaterialTheme.typography.labelMedium,
                color = ReadAloudPlayerColors.onSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
