package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
    val description = stringResource(R.string.read_aloud_progress)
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
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(leftLabel, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            Text(rightLabel, style = MaterialTheme.typography.labelMedium)
        }
        Slider(
            value = position.toFloat(),
            onValueChange = { value ->
                val frozen = drag?.snapshot ?: playerState.progress
                if (frozen != null && playerState.canSeek) {
                    drag = ReadAloudPlayerSeek(
                        playerState.bookUrl, playerState.engineKey, frozen, value.roundToInt(), playerState.multiVoice,
                    )
                }
            },
            onValueChangeFinished = {
                drag?.let { onAction(ReadAloudPlayerAction.Seek(it)) }
                drag = null
            },
            valueRange = 0f..maximum.coerceAtLeast(1).toFloat(),
            enabled = playerState.canSeek && maximum > 0,
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)
                .semantics { contentDescription = description },
        )
        Text(
            text = when {
                playerState.preparing -> stringResource(R.string.read_aloud_player_preparing)
                estimated -> stringResource(R.string.read_aloud_player_estimated_time)
                snapshot?.kind == ReadAloudProgress.Kind.TIME -> stringResource(R.string.read_aloud_player_audio_time)
                else -> stringResource(R.string.read_aloud_player_paragraph_seek)
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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