package io.legado.app.ui.book.read.config

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

@Composable
internal fun ReadAloudPlayerEngineRow(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
        Surface(
            onClick = { onAction(Command.ENGINE) },
            enabled = playerState.hasBook,
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = composePanelShape(),
        ) {
            Row(
                modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)
                    .padding(AppDimens.manageCardPadding).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
            ) {
                Image(Icons.Rounded.GraphicEq, null, Modifier.size(AppDimens.bookInfoIconSize),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSecondaryContainer))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        playerState.engineLabel.ifBlank { stringResource(R.string.speak_engine) },
                        style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (playerState.multiVoice) stringResource(R.string.read_aloud_player_cast_count, playerState.speakerCount)
                        else playerState.voiceLabel.ifBlank { stringResource(R.string.read_aloud_player_engine_hint) },
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        TextButton(onClick = { onAction(Command.VOICE) }, enabled = playerState.hasBook,
            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.RecordVoiceOver, stringResource(
                    if (playerState.multiVoice) R.string.tts_cast_title else R.string.tts_cast_speaker_voice))
                Text(stringResource(R.string.tts_cast_speaker_voice), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}