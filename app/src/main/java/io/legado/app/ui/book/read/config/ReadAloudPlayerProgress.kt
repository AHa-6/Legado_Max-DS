package io.legado.app.ui.book.read.config

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.service.ReadAloudProgress
import io.legado.app.ui.theme.AppDimens
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 播放进度条。
 *
 * 用 Canvas 自绘而不是 Material3 `Slider`：M3 Slider 的拇指是 20dp、轨道是 4dp 的 Material
 * 几何，放在沉浸式播放器里像一块系统控件；NG 用「11dp 拇指 + 6dp 轨道 + 拖拽时拇指外扩」，
 * 观感更接近唱片机。命中区仍是整条 48dp，符合 48dp 下限。
 *
 * 拖动期间不把坐标发给服务：`ReadAloudPlayerSeek` 冻结了书/引擎/单位，
 * 抬手才提交，切章或切引擎的过程中不会把旧坐标送进新会话。
 */
@Composable
internal fun ReadAloudPlayerProgress(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    var drag by remember(playerState.bookUrl, playerState.engineKey, playerState.multiVoice) {
        mutableStateOf<ReadAloudPlayerSeek?>(null)
    }
    val snapshot = drag?.snapshot ?: playerState.progress
    val maximum = when (snapshot?.kind) {
        ReadAloudProgress.Kind.PARAGRAPH -> snapshot.total - 1
        ReadAloudProgress.Kind.TIME -> snapshot.total
        null -> 0
    }.coerceAtLeast(0)
    val position = (drag?.position ?: snapshot?.position ?: 0).coerceIn(0, maximum)
    val characterTotal = snapshot?.characterTotal ?: 0
    val estimated = snapshot?.kind == ReadAloudProgress.Kind.PARAGRAPH && characterTotal > 0
    val charsPerSecond = 4.5f * playerState.speed.coerceAtLeast(0.1f)
    val leftLabel: String
    val rightLabel: String
    when {
        snapshot == null -> {
            leftLabel = stringResource(R.string.read_aloud_time_pending)
            rightLabel = stringResource(R.string.read_aloud_time_pending)
        }

        snapshot.kind == ReadAloudProgress.Kind.TIME -> {
            leftLabel = formatReadAloudPlayerTime(position / 1000)
            rightLabel = formatReadAloudPlayerTime(snapshot.total / 1000)
        }

        estimated -> {
            val characterPosition = if (drag == null) snapshot.characterPosition.toFloat() else {
                characterTotal * position.toFloat() / maximum.coerceAtLeast(1)
            }.coerceIn(0f, characterTotal.toFloat())
            leftLabel = "≈" + formatReadAloudPlayerTime((characterPosition / charsPerSecond).roundToInt())
            rightLabel = "≈" + formatReadAloudPlayerTime((characterTotal / charsPerSecond).roundToInt())
        }

        else -> {
            leftLabel = stringResource(R.string.read_aloud_paragraph_progress, position + 1)
            rightLabel = stringResource(R.string.read_aloud_paragraph_progress, snapshot.total)
        }
    }
    val description = stringResource(R.string.read_aloud_progress)
    val hint = when {
        playerState.preparing -> stringResource(R.string.read_aloud_player_preparing)
        estimated -> stringResource(R.string.read_aloud_player_estimated_time)
        snapshot?.kind == ReadAloudProgress.Kind.TIME -> stringResource(R.string.read_aloud_player_audio_time)
        else -> stringResource(R.string.read_aloud_player_paragraph_seek)
    }
    val seekable = playerState.canSeek && maximum > 0
    Column(modifier = modifier.fillMaxWidth()) {
        PlayerProgressTrack(
            value = position,
            max = maximum,
            enabled = seekable,
            description = description,
            onValueChange = { value ->
                val frozen = drag?.snapshot ?: playerState.progress
                if (frozen != null && playerState.canSeek) {
                    drag = ReadAloudPlayerSeek(
                        playerState.bookUrl, playerState.engineKey, frozen, value, playerState.multiVoice,
                    )
                }
            },
            onValueChangeFinished = {
                drag?.let { onAction(ReadAloudPlayerAction.Seek(it)) }
                drag = null
            },
        )
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = AppDimens.playerProgressThumbRadius)) {
            Text(
                text = leftLabel,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = ReadAloudPlayerColors.onSurface,
            )
            Text(
                text = rightLabel,
                style = MaterialTheme.typography.labelMedium,
                color = ReadAloudPlayerColors.onSurfaceMuted,
            )
        }
        Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = ReadAloudPlayerColors.onSurfaceSubtle,
            modifier = Modifier.padding(horizontal = AppDimens.playerProgressThumbRadius),
        )
    }
}

/**
 * 自绘进度轨。
 *
 * 拖动用 [awaitEachGesture] 手写：Material3 Slider 的拖拽会跟系统手势竞争，
 * 而这里要的是「按下即可跳到该点」（NG 同行为），并且要能容忍外层有横向翻页手势。
 */
@Composable
private fun PlayerProgressTrack(
    value: Int,
    max: Int,
    enabled: Boolean,
    description: String,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val safeMax = max.coerceAtLeast(1)
    val fraction = value.coerceIn(0, safeMax).toFloat() / safeMax
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(AppDimens.playerProgressHeight)
            .pointerInput(enabled, max) {
                if (!enabled || max <= 0) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var lastEmitted = Int.MIN_VALUE
                    fun valueAt(x: Float): Int {
                        val radius = AppDimens.playerProgressThumbRadius.toPx()
                        val width = (size.width - radius * 2f).coerceAtLeast(1f)
                        return (((x - radius) / width).coerceIn(0f, 1f) * max)
                            .roundToInt()
                            .coerceIn(0, max)
                    }

                    fun emit(x: Float) {
                        val next = valueAt(x)
                        if (next == lastEmitted) return
                        lastEmitted = next
                        currentOnValueChange(next)
                    }
                    emit(down.position.x)
                    var pressed: Boolean
                    do {
                        val event = awaitPointerEvent()
                        event.changes.firstOrNull()?.let { change ->
                            if (change.pressed) emit(change.position.x)
                            change.consume()
                        }
                        pressed = event.changes.any { it.pressed }
                    } while (pressed)
                    currentOnFinished()
                }
            }
            .semantics { contentDescription = description },
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(AppDimens.playerProgressHeight)) {
            val thumbRadius = AppDimens.playerProgressThumbRadius.toPx()
            val innerRadius = AppDimens.playerProgressThumbInnerRadius.toPx()
            val trackHeight = AppDimens.playerProgressTrackHeight.toPx()
            val trackStart = thumbRadius
            val trackWidth = (size.width - thumbRadius * 2f).coerceAtLeast(0f)
            val top = (size.height - trackHeight) / 2f
            val corner = trackHeight / 2f
            // 轨道两端各让出拇指半径，拇指贴边时不会被裁掉一半
            drawRoundRect(
                color = ReadAloudPlayerColors.track,
                topLeft = Offset(trackStart, top),
                size = Size(trackWidth.coerceAtLeast(trackHeight), trackHeight),
                cornerRadius = CornerRadius(corner),
            )
            drawRoundRect(
                color = ReadAloudPlayerColors.accent,
                topLeft = Offset(trackStart, top),
                size = Size((trackWidth * fraction).coerceAtLeast(trackHeight), trackHeight),
                cornerRadius = CornerRadius(corner),
            )
            val thumbX = trackStart + trackWidth * fraction
            val centerY = size.height / 2f
            drawCircle(
                color = ReadAloudPlayerColors.accent.copy(alpha = 0.24f),
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
            drawCircle(
                color = ReadAloudPlayerColors.onSurface,
                radius = innerRadius,
                center = Offset(thumbX, centerY),
            )
            drawCircle(
                color = ReadAloudPlayerColors.onSurface.copy(alpha = 0.45f),
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }
}

/** 共用显示格式，不把估算秒数发给按段落接收坐标的服务。 */
internal fun formatReadAloudPlayerTime(seconds: Int): String {
    val safeSeconds = seconds.coerceAtLeast(0)
    val hours = safeSeconds / 3600
    val minutes = safeSeconds % 3600 / 60
    val remaining = safeSeconds % 60
    return if (hours > 0) String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, remaining)
    else String.format(Locale.getDefault(), "%02d:%02d", minutes, remaining)
}