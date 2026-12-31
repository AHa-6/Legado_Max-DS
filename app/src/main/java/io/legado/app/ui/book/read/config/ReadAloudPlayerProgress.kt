package io.legado.app.ui.book.read.config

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.service.ReadAloudProgress
import io.legado.app.ui.theme.AppDimens
import java.util.Locale
import kotlin.math.roundToInt

/** 进度仅在抬手时提交冻结的书籍、引擎与章节坐标，估算时长只作展示。 */
@Composable
internal fun ReadAloudPlayerProgress(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    var drag by remember(playerState.bookUrl, playerState.engineKey, playerState.multiVoice, playerState.chapterIndex) {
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

/** Slider 的触控与辅助功能共用同一坐标转换，保持 48dp 触区。 */
@Composable
private fun PlayerProgressTrack(
    value: Int,
    max: Int,
    enabled: Boolean,
    description: String,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    androidx.compose.material3.Slider(
        value = value.toFloat(),
        onValueChange = { onValueChange(it.roundToInt()) },
        valueRange = 0f..max.coerceAtLeast(1).toFloat(),
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        modifier = Modifier.fillMaxWidth().height(AppDimens.playerProgressHeight)
            .semantics { contentDescription = description },
    )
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