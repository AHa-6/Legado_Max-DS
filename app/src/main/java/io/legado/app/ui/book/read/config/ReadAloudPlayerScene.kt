package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppBookCover

@Composable
internal fun ReadAloudPlayerScene(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    when (playerState.page) {
        ReadAloudPlayerPage.COVER -> ReadAloudPlayerArtwork(modifier, playerState)
        ReadAloudPlayerPage.TEXT -> ReadAloudPlayerText(modifier, playerState, onAction)
    }
}

@Composable
private fun ReadAloudPlayerArtwork(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize().padding(vertical = AppDimens.panelTopPadding)) {
        val compact = maxHeight < AppDimens.bookInfoCoverWidth * 2f
        if (compact) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing),
            ) {
                AppBookCover(
                    modifier = Modifier.size(AppDimens.manageCoverWidth, AppDimens.manageCoverHeight),
                    name = playerState.bookName, author = playerState.bookAuthor,
                    coverPath = playerState.coverPath, galleryIdentity = playerState.bookUrl,
                    contentDescription = playerState.bookName.ifBlank { stringResource(R.string.img_cover) },
                    sourceOrigin = playerState.sourceOrigin,
                )
                ReadAloudPlayerBookLabels(Modifier.weight(1f), playerState, compact = true)
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
            ) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val coverWidth = (maxHeight * 0.70f).coerceAtMost(AppDimens.bookInfoCoverWidth * 1.4f)
                    // NG 的竖版书封按剩余空间等比缩放，短窗口不把竖封裁成横图。
                    AppBookCover(
                        modifier = Modifier.size(coverWidth, coverWidth / 0.70f),
                        name = playerState.bookName, author = playerState.bookAuthor,
                        coverPath = playerState.coverPath, galleryIdentity = playerState.bookUrl,
                        contentDescription = playerState.bookName.ifBlank { stringResource(R.string.img_cover) },
                        sourceOrigin = playerState.sourceOrigin,
                    )
                }
                ReadAloudPlayerBookLabels(playerState = playerState, compact = false)
            }
        }
    }
}

@Composable
private fun ReadAloudPlayerBookLabels(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    compact: Boolean,
) {
    Column(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
        horizontalAlignment = if (compact) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        Text(
            text = playerState.bookName.ifBlank { stringResource(R.string.read_aloud_player_no_book) },
            style = MaterialTheme.typography.titleLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = if (compact) TextAlign.Start else TextAlign.Center,
        )
        Text(
            text = playerState.chapterTitle.ifBlank { stringResource(R.string.read_aloud_player_preparing) },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = if (compact) TextAlign.Start else TextAlign.Center,
        )
        if (playerState.previewText.isNotBlank()) {
            Text(
                text = playerState.previewText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = if (compact) TextAlign.Start else TextAlign.Center,
            )
        }
    }
}