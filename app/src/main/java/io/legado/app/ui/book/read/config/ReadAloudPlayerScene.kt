package io.legado.app.ui.book.read.config

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppBookCover

/** 封面居中独占一行，书籍信息与三段字幕置于下方；短屏和大字体时仍可滚动。 */
@Composable
internal fun ReadAloudPlayerCoverPage(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    contentPadding: PaddingValues,
    dense: Boolean,
) {
    val window = readAloudPlayerParagraphWindow(
        playerState.paragraphs, playerState.currentParagraph, playerState.previewText,
    )
    val gap = if (dense) AppDimens.bookInfoSmallSpacing else AppDimens.bookInfoSpacing
    val typography = MaterialTheme.typography
    val titleStyle = if (dense) typography.titleSmall else typography.titleMedium
    val secondary = ReadAloudPlayerColors.onSurfaceMuted
    val density = LocalDensity.current
    val sideHeight = with(density) { typography.bodySmall.lineHeight.toDp() }
    val currentLine = with(density) { typography.bodyMedium.lineHeight.toDp() }
    val infoHeight = with(density) { titleStyle.lineHeight.toDp() } + sideHeight
    BoxWithConstraints(modifier.fillMaxSize().padding(contentPadding)) {
        // 书名、章名各一行，前后文各一行。封面能保留一半高度时才给当前段第二行。
        val contextHeight = sideHeight * 2 + gap
        val availableHeight = maxHeight - infoHeight - gap * 2 - contextHeight
        val currentHeight = if (availableHeight >= maxHeight / 2 + currentLine * 2) currentLine * 2 else currentLine
        val coverHeight = (availableHeight - currentHeight).coerceAtLeast(maxHeight / 2)
        val coverWidth = minOf(maxWidth * 2 / 3, coverHeight * AppDimens.PLAYER_COVER_ASPECT)
        val authorMaxWidth = maxWidth / 3
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
            verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppBookCover(
                modifier = Modifier.width(coverWidth).aspectRatio(AppDimens.PLAYER_COVER_ASPECT),
                artwork = LocalReadAloudCoverArtwork.current,
                name = playerState.bookName, author = playerState.bookAuthor,
                contentDescription = playerState.bookName.ifBlank { stringResource(R.string.img_cover) },
            )
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = playerState.bookName.ifBlank { stringResource(R.string.read_aloud_player_no_book) },
                        modifier = Modifier.weight(1f, fill = false),
                        style = titleStyle, color = ReadAloudPlayerColors.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (playerState.bookAuthor.isNotBlank()) {
                        Text(
                            text = playerState.bookAuthor, modifier = Modifier.widthIn(max = authorMaxWidth),
                            style = typography.bodySmall, color = secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.read_aloud_player_current_text),
                        style = typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = playerState.chapterTitle.ifBlank { stringResource(R.string.read_aloud_player_preparing) },
                        modifier = Modifier.weight(1f, fill = false),
                        style = typography.bodySmall, color = secondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // 保留相同的字幕区高度，长短段切换时封面不跟着跳动。
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(min = contextHeight + currentHeight),
                verticalArrangement = Arrangement.spacedBy(gap / 2, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ParagraphNeighbor(Modifier.heightIn(min = sideHeight), window.previous)
                key(playerState.chapterIndex, playerState.currentParagraph, window.current) {
                    Text(
                        text = readAloudPlayerPreviewText(window.current
                            ?: stringResource(R.string.read_aloud_player_preparing)),
                        modifier = Modifier.fillMaxWidth().heightIn(max = currentHeight)
                            .verticalScroll(rememberScrollState()),
                        style = typography.bodyMedium,
                        color = ReadAloudPlayerColors.onSurface,
                        textAlign = TextAlign.Center,
                    )
                }
                ParagraphNeighbor(Modifier.heightIn(min = sideHeight), window.next)
            }
        }
    }
}

@Composable
private fun ParagraphNeighbor(modifier: Modifier = Modifier, text: String?) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (text != null) Text(
            text = readAloudPlayerPreviewText(text), style = MaterialTheme.typography.bodySmall,
            color = ReadAloudPlayerColors.onSurfaceMuted, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ReadAloudPlayerTextPage(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    contentPadding: PaddingValues,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val textChapterIndex = playerState.textView.chapterIndex
    val canBrowsePrevious = textChapterIndex > 0
    val canBrowseNext = textChapterIndex >= 0 && textChapterIndex < playerState.chapterCount - 1
    Column(modifier.fillMaxSize().padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSectionSpacing)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { onAction(ReadAloudPlayerAction.BrowseTextChapter(textChapterIndex - 1)) },
                enabled = canBrowsePrevious,
                modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
            ) { Text(stringResource(R.string.read_aloud_player_previous_text_chapter)) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = playerState.textChapterTitle.ifBlank {
                        stringResource(R.string.read_aloud_player_chapter_number, textChapterIndex + 1)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = ReadAloudPlayerColors.onSurface,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(playerState.bookName, style = MaterialTheme.typography.labelMedium,
                    color = ReadAloudPlayerColors.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(
                onClick = { onAction(ReadAloudPlayerAction.BrowseTextChapter(textChapterIndex + 1)) },
                enabled = canBrowseNext,
                modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
            ) { Text(stringResource(R.string.read_aloud_player_next_text_chapter)) }
        }
        ReadAloudPlayerText(modifier = Modifier.weight(1f).fillMaxWidth(), playerState = playerState, onAction = onAction)
        if (playerState.hasActiveSession && playerState.chapterIndex >= 0 &&
            (!playerState.textView.followsPlayback || playerState.textView.chapterIndex != playerState.chapterIndex)
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
                verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.read_aloud_player_playing_chapter, playerState.chapterIndex + 1),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = ReadAloudPlayerColors.onSurfaceMuted,
                )
                TextButton(
                    onClick = { onAction(ReadAloudPlayerAction.ReturnToPlaybackText) },
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                ) { Text(stringResource(R.string.read_aloud_player_return_to_playback)) }
            }
        }
    }
}
