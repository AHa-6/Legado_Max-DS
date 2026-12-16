package io.legado.app.ui.ai.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

/** 发送与停止共用一个 48dp 控件，输入草稿由 ViewModel 保存。 */
@Composable
internal fun AiChatComposer(
    modifier: Modifier = Modifier,
    state: AiChatUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()
            .padding(horizontal = AppDimens.panelHorizontalPadding, vertical = AppDimens.manageActionSpacing)) {
            Row(verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(value = state.draft, onValueChange = onDraftChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.ai_chat_prompt)) },
                    maxLines = 5, enabled = !state.sending,
                    shape = composePanelShape(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }))
                IconButton(onClick = if (state.sending) onStop else onSend,
                    enabled = if (state.sending) !state.stopping else state.canSend,
                    modifier = Modifier.size(AppDimens.manageActionMinWidth)) {
                    if (state.sending) Icon(Icons.Default.Stop, stringResource(R.string.stop))
                    else Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send))
                }
            }
        }
    }
}
