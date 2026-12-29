package io.legado.app.ui.book.read.config

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.widget.components.AppBookCover

/** 上部是书籍扉页，下部保留相邻段落；整页可滚动，短屏与大字体不裁内容。 */
@Composable
internal fun ReadAloudPlayerCoverPage(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    contentPadding: PaddingValues,
    dense: Boolean,
) {
    val window = readAloudPlayerParagraphWindow(playerState.paragraphs, playerState.currentParagraph, playerState.previewText)
    LazyColumn(modifier.fillMaxSize(), contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(AppDimens.playerPageSpacing)) {
        item(key = "book") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.playerPageSpacing)) {
                AppBookCover(
                    modifier = Modifier.width(if (dense) AppDimens.playerCoverMinWidth else AppDimens.playerCoverMaxWidth)
                        .aspectRatio(AppDimens.PLAYER_COVER_ASPECT),
                    artwork = LocalReadAloudCoverArtwork.current,
                    name = playerState.bookName, author = playerState.bookAuthor,
                    contentDescription = playerState.bookName.ifBlank { stringResource(R.string.img_cover) },
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSpacing)) {
                    Text(stringResource(R.string.tts_player_book_page), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Text(playerState.bookName.ifBlank { stringResource(R.string.read_aloud_player_no_book) },
                        style = MaterialTheme.typography.titleLarge, color = ReadAloudPlayerColors.onSurface)
                    if (playerState.bookAuthor.isNotBlank()) Text(playerState.bookAuthor,
                        style = MaterialTheme.typography.bodyMedium, color = ReadAloudPlayerColors.onSurfaceMuted)
                    Text(playerState.chapterTitle.ifBlank { stringResource(R.string.read_aloud_player_preparing) },
                        style = MaterialTheme.typography.bodySmall, color = ReadAloudPlayerColors.onSurfaceMuted)
                }
            }
        }
        item(key = "reading") {
            Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(AppDimens.manageCardBorderWidth, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.fillMaxWidth().padding(AppDimens.playerInfoCardPaddingHorizontal),
                    verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSpacing)) {
                    Text(stringResource(R.string.read_aloud_player_current_text),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    window.previous?.let { Text(readAloudPlayerPreviewText(it),
                        style = MaterialTheme.typography.bodySmall, color = ReadAloudPlayerColors.onSurfaceMuted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    Text(readAloudPlayerPreviewText(window.current
                        ?: stringResource(R.string.read_aloud_player_preparing)),
                        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                        color = ReadAloudPlayerColors.onSurface)
                    window.next?.let { Text(readAloudPlayerPreviewText(it),
                        style = MaterialTheme.typography.bodySmall, color = ReadAloudPlayerColors.onSurfaceMuted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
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
            Text(
                text = playerState.textChapterTitle.ifBlank {
                    stringResource(R.string.read_aloud_player_chapter_number, textChapterIndex + 1)
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = ReadAloudPlayerColors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = { onAction(ReadAloudPlayerAction.BrowseTextChapter(textChapterIndex + 1)) },
                enabled = canBrowseNext,
                modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
            ) { Text(stringResource(R.string.read_aloud_player_next_text_chapter)) }
        }
        Text(playerState.bookName, style = MaterialTheme.typography.labelMedium,
            color = ReadAloudPlayerColors.onSurfaceMuted)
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
