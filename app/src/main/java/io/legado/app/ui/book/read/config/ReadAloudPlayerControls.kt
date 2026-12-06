package io.legado.app.ui.book.read.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import java.util.Locale

/**
 * 播放器控制区。
 *
 * 自上而下四段，与 NG 一致：快捷操作行 → 进度条 → 控制坞 → 音色胶囊。
 * 旧实现的问题不只是"难看"，而是把**设置**放进了播放器：
 * 「预缓存」「AI 分配」「单/多人模式卡」这些低频入口占掉第一屏，
 * 真正高频的播放/上下章反而被挤到最下面。现在高频动作在控制坞，
 * 低频入口收进「更多」与音色胶囊，模式切换放到音色胶囊点开后的抽屉里。
 */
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
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.playerControlSectionSpacing),
    ) {
        ReadAloudPlayerQuickActions(
            playerState = playerState,
            timerLabel = timerLabel,
            speedLabel = speedLabel,
            onAction = onAction,
        )
        ReadAloudPlayerProgress(playerState = playerState, onAction = onAction)
        ReadAloudPlayerDock(playerState = playerState, onAction = onAction)
        ReadAloudPlayerVoicePill(playerState = playerState, onAction = onAction)
        if (playerState.cacheRunning) {
            Text(
                text = stringResource(
                    R.string.read_aloud_player_cache_progress,
                    playerState.cacheBookName,
                    playerState.cachedUnits,
                    playerState.cacheTotalUnits,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = ReadAloudPlayerColors.onSurfaceMuted,
            )
        }
    }
}

/** 单条快捷操作的数据，避免在 Row 里展开五份重复代码。 */
private data class PlayerQuickAction(
    val icon: ImageVector,
    val label: String,
    val description: String,
    val enabled: Boolean,
    val onClick: () -> Unit,
)

/**
 * 快捷操作行：定时 / 语速 / 预缓存 / 分角色 / 更多。
 *
 * 每格都是 `weight(1f)` 的整列可点区域：图标在 34dp 圆底里，标签在下面。
 * 旧实现用的是 Material3 `TextButton` 竖排图标+文字，按钮自带 12dp 内边距，
 * 一行四个就把屏幕边缘吃掉一圈，看起来像四个按钮而不是一条工具带。
 */
@Composable
private fun ReadAloudPlayerQuickActions(
    playerState: ReadAloudPlayerState,
    timerLabel: String,
    speedLabel: String,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val actions = listOf(
        PlayerQuickAction(
            Icons.Rounded.Timer, timerLabel, stringResource(R.string.set_timer),
            playerState.hasBook,
        ) { onAction(Command.TIMER) },
        PlayerQuickAction(
            Icons.Rounded.Speed, speedLabel, stringResource(R.string.read_aloud_speed),
            playerState.hasBook,
        ) { onAction(Command.SPEED) },
        PlayerQuickAction(
            Icons.Rounded.Download, stringResource(R.string.read_aloud_player_cache),
            stringResource(if (playerState.cacheRunning) R.string.tts_cache_running else R.string.read_aloud_player_cache),
            playerState.hasBook,
        ) { onAction(Command.CACHE) },
        PlayerQuickAction(
            Icons.Rounded.AutoAwesome, stringResource(R.string.read_aloud_player_ai_cast),
            stringResource(R.string.read_aloud_player_ai_cast), playerState.hasBook,
        ) { onAction(Command.CAST) },
        PlayerQuickAction(
            Icons.Rounded.MenuBook, stringResource(R.string.chapter_list),
            stringResource(R.string.chapter_list), playerState.hasBook,
        ) { onAction(Command.CATALOG) },
    )
    Row(
        modifier = Modifier.fillMaxWidth().height(AppDimens.playerQuickActionRowHeight),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        actions.forEach { item ->
            val interactionSource = remember(item.description) { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = item.enabled,
                        role = Role.Button,
                        onClick = item.onClick,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                PlayerGlassSurface(
                    modifier = Modifier.size(AppDimens.playerQuickActionButtonSize),
                    shape = RoundedCornerShape(percent = 50),
                    containerAlpha = AppDimens.PLAYER_GLASS_ALPHA_LIGHT,
                    elevation = AppDimens.playerQuickActionElevation,
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.description,
                            tint = ReadAloudPlayerColors.onSurfaceMuted,
                            modifier = Modifier.size(AppDimens.playerQuickActionIconSize),
                        )
                    }
                }
                Text(
                    text = item.label,
                    modifier = Modifier.padding(top = AppDimens.playerQuickActionLabelSpacing),
                    style = MaterialTheme.typography.labelSmall,
                    color = ReadAloudPlayerColors.onSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 控制坞：模式（带文字）+ 上一章 + 播放/暂停 + 下一章 + 目录（带文字）。
 *
 * 左右两格比例略宽（1.18 : 0.88 : 0.94 : 0.88 : 1.18），这是 NG 的实测比例：
 * 带文字的格子需要多占一点，纯图标格子窄一些，整体才不会左右失衡。
 */
@Composable
private fun ReadAloudPlayerDock(
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    PlayerGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .height(AppDimens.playerDockHeight),
        shape = RoundedCornerShape(AppDimens.playerDockCornerRadius),
        containerAlpha = AppDimens.PLAYER_GLASS_ALPHA,
        elevation = AppDimens.playerDockElevation,
    ) {
        Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            PlayerDockSideAction(
                icon = Icons.Rounded.Tune,
                label = stringResource(R.string.tts_cast_mode),
                enabled = playerState.hasBook,
                onClick = { onAction(Command.MODE) },
                modifier = Modifier.weight(1.18f),
            )
            PlayerDockIconAction(
                icon = Icons.Rounded.SkipPrevious,
                description = stringResource(R.string.previous_chapter),
                enabled = if (playerState.skipByChapter) playerState.hasPreviousChapter
                else playerState.hasBook,
                onClick = { onAction(Command.PREVIOUS) },
                modifier = Modifier.weight(0.88f),
            )
            PlayerDockPlay(
                playerState = playerState,
                onClick = { onAction(Command.PLAY_PAUSE) },
                modifier = Modifier.weight(0.94f),
            )
            PlayerDockIconAction(
                icon = Icons.Rounded.SkipNext,
                description = stringResource(R.string.next_chapter),
                enabled = if (playerState.skipByChapter) playerState.hasNextChapter
                else playerState.hasBook,
                onClick = { onAction(Command.NEXT) },
                modifier = Modifier.weight(0.88f),
            )
            PlayerDockSideAction(
                icon = Icons.Rounded.MenuBook,
                label = stringResource(R.string.chapter_list),
                enabled = playerState.hasBook,
                onClick = { onAction(Command.CATALOG) },
                modifier = Modifier.weight(1.18f),
            )
        }
    }
}

@Composable
private fun PlayerDockSideAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.offset(y = -AppDimens.playerDockSideIconOffset),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = ReadAloudPlayerColors.onSurfaceMuted,
                modifier = Modifier.size(AppDimens.playerDockSideIconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = ReadAloudPlayerColors.onSurfaceMuted,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlayerDockIconAction(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) ReadAloudPlayerColors.onSurface else ReadAloudPlayerColors.onSurfaceSubtle,
            modifier = Modifier.size(AppDimens.playerDockPlayIconSize),
        )
    }
}

/**
 * 控制坞中央播放键。
 *
 * 准备阶段显示音柱而不是播放图标：此时点一下也不会立刻出声，
 * 给个"正在准备"的动效比让用户对着静止的播放键反复点更清楚。
 */
@Composable
private fun PlayerDockPlay(
    playerState: ReadAloudPlayerState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clickable(enabled = playerState.hasBook, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (playerState.preparing) {
            PlayerLoadingBars()
        } else {
            Icon(
                imageVector = if (playerState.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = stringResource(
                    if (playerState.playing) R.string.pause else R.string.audio_play
                ),
                tint = ReadAloudPlayerColors.onSurface,
                modifier = Modifier.size(AppDimens.playerDockPlayIconSize),
            )
        }
    }
}

/**
 * 底部音色胶囊：显示当前引擎/音色，点开是引擎与音色选择。
 *
 * 多人模式时文案换成「N 个角色 · 配置音色」，让用户看出当前不是单音色在念。
 */
@Composable
private fun ReadAloudPlayerVoicePill(
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val label = when {
        playerState.multiVoice && playerState.speakerCount > 0 -> stringResource(
            R.string.read_aloud_player_cast_count, playerState.speakerCount
        )

        playerState.engineLabel.isNotBlank() && playerState.voiceLabel.isNotBlank() ->
            playerState.engineLabel + " · " + playerState.voiceLabel

        playerState.engineLabel.isNotBlank() -> playerState.engineLabel
        else -> stringResource(R.string.read_aloud_player_engine_hint)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppDimens.playerTopBarTouchSize)
            .clickable(enabled = playerState.hasBook, role = Role.Button) {
                onAction(Command.VOICE)
            },
        contentAlignment = Alignment.Center,
    ) {
        PlayerGlassSurface(
            modifier = Modifier.height(AppDimens.playerVoicePillHeight),
            shape = RoundedCornerShape(AppDimens.playerDockCornerRadius),
            containerAlpha = AppDimens.PLAYER_GLASS_ALPHA_LIGHT,
            elevation = AppDimens.playerVoicePillElevation,
        ) {
            Row(
                modifier = Modifier
                    .widthIn(
                        min = AppDimens.playerVoicePillMinWidth,
                        max = AppDimens.playerVoicePillMaxWidth,
                    )
                    .height(AppDimens.playerVoicePillHeight)
                    .padding(horizontal = AppDimens.manageActionSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = if (playerState.multiVoice) Icons.Rounded.Person
                    else Icons.Rounded.RecordVoiceOver,
                    contentDescription = null,
                    tint = ReadAloudPlayerColors.onSurfaceMuted,
                    modifier = Modifier.size(AppDimens.playerQuickActionLabelSpacing * 3),
                )
                Text(
                    text = label,
                    modifier = Modifier
                        .padding(start = AppDimens.playerQuickActionLabelSpacing)
                        .widthIn(max = AppDimens.playerVoicePillMaxWidth - AppDimens.manageActionSpacing * 4),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = ReadAloudPlayerColors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}