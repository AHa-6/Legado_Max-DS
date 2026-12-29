package io.legado.app.ui.book.read.config

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.composeActionShape
import java.util.Locale

/** 阅读台控制区：进度、主播放键、章节移动和声音入口分层，低频工具收进上方小卡。 */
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
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppDimens.playerControlSectionSpacing)) {
        ReadAloudPlayerProgress(playerState = playerState, onAction = onAction)
        ReadAloudPlayerToolRow(
            playerState = playerState,
            items = listOf(
                PlayerTool(Icons.Rounded.Timer, timerLabel, stringResource(R.string.set_timer), Command.TIMER),
                PlayerTool(Icons.Rounded.Speed, speedLabel, stringResource(R.string.read_aloud_speed), Command.SPEED),
                PlayerTool(Icons.Rounded.Download, stringResource(R.string.read_aloud_player_cache),
                    stringResource(if (playerState.cacheRunning) R.string.tts_cache_running else R.string.read_aloud_player_cache), Command.CACHE),
                PlayerTool(Icons.Rounded.Person, stringResource(R.string.read_aloud_player_ai_cast),
                    stringResource(R.string.read_aloud_player_ai_cast), Command.CAST),
            ),
            onAction = onAction,
        )
        ReadAloudPlayerMainDesk(playerState = playerState, onAction = onAction)
        ReadAloudPlayerVoiceEntry(playerState = playerState, onAction = onAction)
        if (playerState.cacheRunning) {
            Text(stringResource(R.string.read_aloud_player_cache_progress,
                playerState.cacheBookName, playerState.cachedUnits, playerState.cacheTotalUnits),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private data class PlayerTool(
    val icon: ImageVector,
    val label: String,
    val description: String,
    val command: Command,
)

@Composable
private fun ReadAloudPlayerToolRow(
    playerState: ReadAloudPlayerState,
    items: List<PlayerTool>,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppDimens.playerToolSpacing)) {
        items.forEach { item ->
            Surface(
                modifier = Modifier.weight(1f).heightIn(min = AppDimens.bookInfoTouchTarget),
                shape = composeActionShape(),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(AppDimens.manageCardBorderWidth, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget).clickable(enabled = playerState.hasBook, role = Role.Button) {
                    onAction(item.command)
                }.padding(horizontal = AppDimens.playerToolPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center) {
                    Icon(item.icon, contentDescription = item.description,
                        modifier = Modifier.size(AppDimens.playerToolIconSize),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(item.label, Modifier.padding(start = AppDimens.bookInfoSmallSpacing),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (playerState.hasBook) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ReadAloudPlayerMainDesk(
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(AppDimens.manageCardBorderWidth, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = AppDimens.playerDeskHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly) {
            PlayerDeskButton(Icons.Rounded.Tune,
                stringResource(if (playerState.multiVoice) R.string.tts_cast_multi_mode else R.string.tts_cast_single_mode),
                playerState.hasBook) { onAction(Command.MODE) }
            PlayerDeskButton(Icons.Rounded.SkipPrevious, stringResource(if (playerState.skipByChapter) R.string.previous_chapter else R.string.tts_player_previous_paragraph),
                if (playerState.skipByChapter) playerState.hasPreviousChapter else playerState.hasBook) {
                onAction(Command.PREVIOUS)
            }
            Box(Modifier.size(AppDimens.playerPlayTouchSize).clickable(enabled = playerState.hasBook,
                role = Role.Button) { onAction(Command.PLAY_PAUSE) }, contentAlignment = Alignment.Center) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(AppDimens.playerPlayButtonSize)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(if (playerState.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(if (playerState.playing) R.string.pause else R.string.audio_play),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(AppDimens.playerPlayIconSize))
                    }
                }
            }
            PlayerDeskButton(Icons.Rounded.SkipNext, stringResource(if (playerState.skipByChapter) R.string.next_chapter else R.string.tts_player_next_paragraph),
                if (playerState.skipByChapter) playerState.hasNextChapter else playerState.hasBook) {
                onAction(Command.NEXT)
            }
            PlayerDeskButton(Icons.Rounded.MenuBook, stringResource(R.string.chapter_list), playerState.hasBook) {
                onAction(Command.CATALOG)
            }
        }
    }
}

@Composable
private fun PlayerDeskButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(AppDimens.bookInfoTouchTarget)) {
        Icon(icon, contentDescription = description,
            tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AppDimens.playerDeskIconSize))
    }
}

@Composable
private fun ReadAloudPlayerVoiceEntry(
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val label = when {
        playerState.multiVoice && playerState.speakerCount > 0 -> stringResource(
            R.string.read_aloud_player_cast_count, playerState.speakerCount)
        playerState.engineLabel.isNotBlank() && playerState.voiceLabel.isNotBlank() ->
            playerState.engineLabel + " · " + playerState.voiceLabel
        playerState.engineLabel.isNotBlank() -> playerState.engineLabel
        else -> stringResource(R.string.read_aloud_player_engine_hint)
    }
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)
            .clickable(enabled = playerState.hasBook, role = Role.Button) { onAction(Command.VOICE) },
        shape = composePanelShape(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(AppDimens.manageCardBorderWidth, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = AppDimens.playerVoiceEntryPadding, vertical = AppDimens.bookInfoSectionSpacing),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(if (playerState.multiVoice) Icons.Rounded.Person else Icons.Rounded.RecordVoiceOver,
                contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(AppDimens.playerDeskIconSize))
            Column(Modifier.weight(1f).padding(horizontal = AppDimens.bookInfoSpacing),
                verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                Text(stringResource(if (playerState.multiVoice) R.string.tts_cast_multi_mode else R.string.tts_single_voice_title),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(R.string.setting), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}
