package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppBookCover
import kotlin.math.min

/**
 * 封面页：一张大封面 + 书名 + 章节/摘要卡。
 *
 * 这是旧实现最缺的一块：旧版第一屏是「模式选择卡 + 小封面 + 章节预览 + 控制条」的竖列，
 * 看起来像设置表单。播放器第一屏应该让人一眼看到在听什么书，封面必须是主视觉。
 *
 * 高度全用 `weight` 分配而不是固定 dp：短屏时封面先缩到
 * [AppDimens.playerCoverMinWidth]，摘要卡再被压扁，控制区永远不会被挤出屏幕。
 */
@Composable
internal fun ReadAloudPlayerCoverPage(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    contentPadding: PaddingValues,
    dense: Boolean,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(contentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            // 竖版书封按「可用高度」定尺寸，宽度不超过 152dp（NG 的封面宽度）
            val heightBound = maxHeight * 0.78f
            val widthFromHeight = heightBound * AppDimens.PLAYER_COVER_ASPECT
            val coverWidth = widthFromHeight
                .coerceIn(
                    AppDimens.playerCoverMinWidth,
                    minOf(AppDimens.playerCoverMaxWidth, maxWidth.coerceAtLeast(AppDimens.playerCoverMinWidth)),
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
            maxLines = 2,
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
        ReadAloudPlayerInfoCard(
            playerState = playerState,
            compact = dense,
            modifier = Modifier.padding(top = AppDimens.bookInfoSectionSpacing),
        )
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
 * 章节 / 摘要卡。
 *
 * 卡片高度上下都有限：上限 200dp（摘要再长也内部省略），下限 96dp
 * （一行标题 + 一行正文，短章时不塌成一条线）。compact 模式只留标题与一行正文，
 * 给 < 640dp 高的短屏用。
 */
@Composable
private fun ReadAloudPlayerInfoCard(
    playerState: ReadAloudPlayerState,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val subtitle = when {
        playerState.preparing -> stringResource(R.string.read_aloud_player_preparing)
        playerState.previewText.isNotBlank() -> playerState.previewText
        playerState.chapterTitle.isNotBlank() -> playerState.chapterTitle
        else -> stringResource(R.string.read_aloud_player_preparing)
    }
    PlayerGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(
                min = if (compact) AppDimens.playerInfoCardMinHeight else AppDimens.playerInfoCardMinHeight,
                max = AppDimens.playerInfoCardMaxHeight,
            ),
        containerAlpha = AppDimens.PLAYER_GLASS_ALPHA_LIGHT,
        elevation = AppDimens.playerVoicePillElevation,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = AppDimens.playerInfoCardPaddingHorizontal,
                    vertical = AppDimens.playerInfoCardPaddingVertical,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
        ) {
            Text(
                text = playerState.chapterTitle.ifBlank {
                    stringResource(R.string.read_aloud_player_preparing)
                },
                style = MaterialTheme.typography.titleSmall,
                color = ReadAloudPlayerColors.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyMedium,
                color = ReadAloudPlayerColors.onSurfaceMuted,
                textAlign = TextAlign.Center,
                maxLines = if (compact) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            if (!compact && playerState.chapterCount > 0) {
                Text(
                    text = stringResource(
                        R.string.tts_cache_chapter_progress,
                        playerState.chapterIndex + 1,
                        playerState.chapterCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = ReadAloudPlayerColors.onSurfaceSubtle,
                )
            }
        }
    }
}

/**
 * 单张封面。
 *
 * 有真实封面时走 [AppBookCover]，沿用书源的取图优先级与图集回退；没有封面时
 * AppBookCover 会画默认书封（书名竖排叠在底图上），不会留下空白方块。
 * 圆角与外阴影由这里给，所以传 `cornerRadius = 0.dp` 避免组件内再裁一次把阴影切掉。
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
            )
            .clip(RoundedCornerShape(AppDimens.playerCoverCornerRadius)),
    ) {
        AppBookCover(
            modifier = Modifier.fillMaxSize(),
            name = playerState.bookName,
            author = playerState.bookAuthor,
            coverPath = playerState.coverPath,
            galleryIdentity = playerState.bookUrl,
            contentDescription = playerState.bookName.ifBlank { stringResource(R.string.img_cover) },
            sourceOrigin = playerState.sourceOrigin,
            cornerRadius = AppDimens.bookCoverCornerRadius,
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
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(AppDimens.PLAYER_COVER_ASPECT),
            name = playerState.bookName,
            author = playerState.bookAuthor,
            coverPath = playerState.coverPath,
            galleryIdentity = playerState.bookUrl,
            contentDescription = null,
            sourceOrigin = playerState.sourceOrigin,
            cornerRadius = AppDimens.bookCoverCornerRadius,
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