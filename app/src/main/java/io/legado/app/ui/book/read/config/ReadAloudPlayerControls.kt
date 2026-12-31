package io.legado.app.ui.book.read.config

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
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
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import java.util.Locale

/** 播放操作紧跟进度，避免小屏上工具标签换行把主播放键挤到滚动区下方。 */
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
        ReadAloudPlayerMainDesk(playerState = playerState, onAction = onAction)
        ReadAloudPlayerToolRow(
            playerState = playerState,
            items = listOf(
                PlayerTool(Icons.Rounded.Timer, timerLabel, stringResource(R.string.set_timer), Command.TIMER),
                PlayerTool(Icons.Rounded.Speed, speedLabel, stringResource(R.string.read_aloud_speed), Command.SPEED),
                PlayerTool(Icons.Rounded.Download, stringResource(R.string.read_aloud_player_cache),
                    stringResource(if (playerState.cacheRunning) R.string.tts_cache_running else R.string.read_aloud_player_cache), Command.CACHE),
                PlayerTool(
                    Icons.Rounded.Person, stringResource(R.string.read_aloud_player_ai_cast),
                    stringResource(R.string.read_aloud_player_ai_cast), Command.CAST,
                ),
            ),
            onAction = onAction,
        )
        // 多人配音已由工具栏的 AI 分配进入，单人选声才需要独立入口。
        if (!playerState.multiVoice) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ReadAloudPlayerVoiceEntry(playerState = playerState, onAction = onAction)
        }
        if (playerState.cacheRunning) {
            Text(stringResource(R.string.read_aloud_player_cache_progress,
                playerState.cacheBookName, playerState.cachedUnits, playerState.cacheTotalUnits),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Immutable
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .sizeIn(minWidth = AppDimens.bookInfoTouchTarget, minHeight = AppDimens.bookInfoTouchTarget)
                    .semantics(mergeDescendants = true) {}
                    .clickable(enabled = playerState.hasBook, role = Role.Button) { onAction(item.command) }
                    .padding(vertical = AppDimens.playerToolPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(AppDimens.playerToolSpacing),
            ) {
                Icon(
                    item.icon,
                    contentDescription = item.description,
                    modifier = Modifier.size(AppDimens.playerToolIconSize),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (playerState.hasBook) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ReadAloudPlayerMainDesk(
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        PlayerDeskButton(Icons.Rounded.Tune,
            stringResource(if (playerState.multiVoice) R.string.tts_cast_multi_mode else R.string.tts_cast_single_mode),
            playerState.hasBook) { onAction(Command.MODE) }
        PlayerDeskButton(Icons.Rounded.SkipPrevious, stringResource(if (playerState.skipByChapter) R.string.previous_chapter else R.string.tts_player_previous_paragraph),
            if (playerState.skipByChapter) playerState.hasPreviousChapter else playerState.hasBook) {
            onAction(Command.PREVIOUS)
        }
        // 窄窗先给两侧四个按钮留足触区，再用剩余宽度约束播放圆钮。
        Box(
            modifier = Modifier
                .weight(1f, fill = false)
                .widthIn(min = AppDimens.bookInfoTouchTarget, max = AppDimens.playerPlayTouchSize)
                .aspectRatio(1f)
                .clickable(enabled = playerState.hasBook, role = Role.Button) { onAction(Command.PLAY_PAUSE) },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.size(AppDimens.playerPlayButtonSize),
                shape = CircleShape,
                color = if (playerState.hasBook) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        if (playerState.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(if (playerState.playing) R.string.pause else R.string.audio_play),
                        tint = if (playerState.hasBook) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(AppDimens.playerPlayIconSize),
                    )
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
        playerState.engineLabel.isNotBlank() && playerState.voiceLabel.isNotBlank() ->
            playerState.engineLabel + " · " + playerState.voiceLabel
        playerState.engineLabel.isNotBlank() -> playerState.engineLabel
        else -> stringResource(R.string.read_aloud_player_engine_hint)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppDimens.bookInfoTouchTarget)
            .semantics(mergeDescendants = true) {}
            .clickable(
                enabled = playerState.hasBook,
                onClickLabel = stringResource(R.string.setting),
                role = Role.Button,
            ) { onAction(Command.VOICE) }
            .padding(horizontal = AppDimens.playerVoiceEntryPadding, vertical = AppDimens.bookInfoSmallSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            imageVector = Icons.Rounded.RecordVoiceOver,
            contentDescription = null,
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.size(AppDimens.playerDeskIconSize),
        )
        Column(Modifier.weight(1f).padding(horizontal = AppDimens.bookInfoSpacing),
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
            Text(stringResource(R.string.tts_single_voice_title),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(AppDimens.playerDeskIconSize),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
