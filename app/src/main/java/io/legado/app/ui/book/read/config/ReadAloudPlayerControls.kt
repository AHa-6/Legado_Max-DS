package io.legado.app.ui.book.read.config

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import java.util.Locale

@Composable
internal fun ReadAloudPlayerControls(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val timerLabel = when {
        playerState.timerChapters > 0 -> stringResource(R.string.timer_chapter, playerState.timerChapters)
        playerState.timerMinutes > 0 -> stringResource(R.string.timer_m, playerState.timerMinutes)
        else -> stringResource(R.string.set_timer)
    }
    val speedLabel = if (playerState.followsSystemSpeed) stringResource(R.string.flow_sys)
        else String.format(Locale.getDefault(), "%.1f×", playerState.speed)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
        ReadAloudPlayerProgress(playerState = playerState, onAction = onAction)
        ReadAloudPlayerTransport(playerState = playerState, onAction = onAction)
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { onAction(Command.CATALOG) },
                modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
                enabled = playerState.hasBook,
            ) {
                Image(Icons.AutoMirrored.Rounded.List, null, Modifier.size(AppDimens.panelRowIconSize),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary))
                Text(
                    text = if (playerState.chapterCount > 0) stringResource(
                        R.string.tts_cache_chapter_progress, playerState.chapterIndex + 1, playerState.chapterCount,
                    ) else stringResource(R.string.chapter_list),
                    modifier = Modifier.padding(start = AppDimens.manageActionSpacing),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ReadAloudPlayerQuickAction(Modifier.weight(1f), Icons.Rounded.Timer, timerLabel,
                    stringResource(R.string.set_timer), playerState.hasBook) { onAction(Command.TIMER) }
                ReadAloudPlayerQuickAction(Modifier.weight(1f), Icons.Rounded.Speed, speedLabel,
                    stringResource(R.string.read_aloud_speed), playerState.hasBook) { onAction(Command.SPEED) }
                ReadAloudPlayerQuickAction(Modifier.weight(1f), Icons.Rounded.Download,
                    stringResource(R.string.read_aloud_player_cache),
                    stringResource(if (playerState.cacheRunning) R.string.tts_cache_running else R.string.read_aloud_player_cache),
                    playerState.hasBook) { onAction(Command.CACHE) }
                ReadAloudPlayerQuickAction(Modifier.weight(1f), Icons.Rounded.AutoAwesome,
                    stringResource(R.string.read_aloud_player_ai_cast),
                    stringResource(R.string.read_aloud_player_ai_cast), playerState.hasBook) { onAction(Command.CAST) }
            }
        }
        if (playerState.cacheRunning) {
            Text(
                text = stringResource(R.string.read_aloud_player_cache_progress,
                    playerState.cacheBookName, playerState.cachedUnits, playerState.cacheTotalUnits),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        ReadAloudPlayerEngineRow(playerState = playerState, onAction = onAction)
    }
}

@Composable
private fun ReadAloudPlayerTransport(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val minimumWidth = AppDimens.bookInfoTouchTarget * 4 + AppDimens.bookInfoActionMinHeight
        if (maxWidth < minimumWidth) {
            // 窄分屏保持 48dp 点击区域，章节按钮另起一行。
            Column(verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReadAloudPlayerSkip(previous = true, playerState = playerState, onAction = onAction)
                    ReadAloudPlayerPlay(playerState = playerState, onAction = onAction)
                    ReadAloudPlayerSkip(previous = false, playerState = playerState, onAction = onAction)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ReadAloudPlayerChapter(previous = true, playerState = playerState, onAction = onAction)
                    ReadAloudPlayerChapter(previous = false, playerState = playerState, onAction = onAction)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReadAloudPlayerChapter(previous = true, playerState = playerState, onAction = onAction)
                ReadAloudPlayerSkip(previous = true, playerState = playerState, onAction = onAction)
                ReadAloudPlayerPlay(playerState = playerState, onAction = onAction)
                ReadAloudPlayerSkip(previous = false, playerState = playerState, onAction = onAction)
                ReadAloudPlayerChapter(previous = false, playerState = playerState, onAction = onAction)
            }
        }
    }
}

@Composable
private fun ReadAloudPlayerChapter(
    previous: Boolean,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    IconButton(
        onClick = { onAction(if (previous) Command.PREVIOUS_CHAPTER else Command.NEXT_CHAPTER) },
        enabled = if (previous) playerState.hasPreviousChapter else playerState.hasNextChapter,
        modifier = Modifier.size(AppDimens.bookInfoTouchTarget),
    ) {
        Icon(
            if (previous) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
            stringResource(if (previous) R.string.previous_chapter else R.string.next_chapter),
        )
    }
}

@Composable
private fun ReadAloudPlayerSkip(
    previous: Boolean,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val description = if (playerState.skipByChapter) {
        if (previous) R.string.previous_chapter else R.string.next_chapter
    } else {
        if (previous) R.string.read_aloud_prev_paragraph else R.string.read_aloud_next_paragraph
    }
    IconButton(
        onClick = { onAction(if (previous) Command.PREVIOUS else Command.NEXT) },
        enabled = playerState.hasBook && (!playerState.skipByChapter ||
            if (previous) playerState.hasPreviousChapter else playerState.hasNextChapter),
        modifier = Modifier.size(AppDimens.bookInfoTouchTarget),
    ) {
        Icon(if (previous) Icons.Rounded.SkipPrevious else Icons.Rounded.SkipNext, stringResource(description))
    }
}

@Composable
private fun ReadAloudPlayerPlay(
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    FilledIconButton(
        onClick = { onAction(Command.PLAY_PAUSE) }, enabled = playerState.hasBook,
        shape = CircleShape, modifier = Modifier.size(AppDimens.bookInfoActionMinHeight),
    ) {
        Icon(
            if (playerState.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (playerState.playing) R.string.pause else R.string.audio_play),
            modifier = Modifier.size(AppDimens.bookInfoIconSize * 1.5f),
        )
    }
}

@Composable
private fun ReadAloudPlayerQuickAction(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
            Icon(icon, description, modifier = Modifier.size(AppDimens.panelRowIconSize))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}