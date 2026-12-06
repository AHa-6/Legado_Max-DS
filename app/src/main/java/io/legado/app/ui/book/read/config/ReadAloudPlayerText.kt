package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

/** 本章正文与当前发声段分开：多人切分更细时，不把屏幕段落号当成引擎传送坐标。 */
@Composable
internal fun ReadAloudPlayerText(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(playerState.bookUrl, playerState.chapterIndex, playerState.currentParagraph) {
        if (playerState.currentParagraph >= 0 && !listState.isScrollInProgress) {
            // 首项是章节与当前发声段；额外一项是正文加载说明。
            listState.scrollToItem((playerState.currentParagraph + 1).coerceAtMost(playerState.paragraphs.size))
        }
    }
    Surface(modifier = modifier, shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainer) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing),
        ) {
            item(key = "current") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(AppDimens.manageCardPadding)
                        .semantics(mergeDescendants = true) {},
                    verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
                ) {
                    Text(playerState.chapterTitle, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.read_aloud_player_current_text),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        playerState.previewText.ifBlank { stringResource(R.string.read_aloud_player_preparing) },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            if (playerState.textLoading) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(AppDimens.manageCardPadding), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (playerState.paragraphs.isEmpty()) {
                item(key = "unavailable") {
                    Column(modifier = Modifier.fillMaxWidth().padding(AppDimens.manageCardPadding)) {
                        Text(
                            stringResource(
                                if (playerState.textFailed) R.string.read_aloud_player_text_failed
                                else R.string.read_aloud_player_text_pending,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = { onAction(Command.RETRY_TEXT) },
                            enabled = playerState.hasBook,
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                        ) { Text(stringResource(R.string.read_aloud_player_reload_text)) }
                    }
                }
            }
            items(playerState.paragraphs, key = { it.id }) { paragraph ->
                val active = paragraph.id == playerState.currentParagraph
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = AppDimens.manageActionSpacing)
                        .semantics(mergeDescendants = true) {},
                    shape = composePanelShape(),
                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Text(
                        text = paragraph.text,
                        modifier = Modifier.padding(AppDimens.manageCardPadding),
                        style = if (active) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}