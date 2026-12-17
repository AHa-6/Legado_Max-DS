package io.legado.app.ui.ai.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.domain.model.AiChatMessage
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

/** 正文可选择复制，部分回答与成功回答用状态文案区分。 */
@Composable
internal fun AiChatMessageBubble(modifier: Modifier = Modifier, message: AiChatMessage) {
    val user = message.role == "user"
    val background = if (user) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainer
    val foreground = if (user) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface
    Row(modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Surface(modifier = Modifier.fillMaxWidth(if (user) 0.9f else 1f),
            color = background, shape = composePanelShape()) {
            Column(Modifier.padding(AppDimens.manageCardPadding),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing)) {
                if (message.content.isNotEmpty()) SelectionContainer {
                    Text(message.content, style = MaterialTheme.typography.bodyMedium, color = foreground)
                }
                if (message.generating) {
                    Text(stringResource(R.string.ai_chat_thinking),
                        style = MaterialTheme.typography.labelSmall, color = foreground)
                } else if (message.error || message.incomplete) {
                    Text(message.failureMessage?.takeIf(String::isNotBlank) ?: stringResource(
                        if (message.error) R.string.ai_request_network_error else R.string.ai_chat_interrupted),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (message.error) MaterialTheme.colorScheme.error else foreground)
                }
            }
        }
    }
}
