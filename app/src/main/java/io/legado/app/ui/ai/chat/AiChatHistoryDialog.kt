package io.legado.app.ui.ai.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

/** 已存会话按稳定 ID 打开；加载失败在原弹窗重试。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiChatHistoryDialog(
    modifier: Modifier = Modifier,
    state: AiChatUiState,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onRetry: () -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(modifier, shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(AppDimens.manageCardPadding)) {
                Text(stringResource(R.string.history), style = MaterialTheme.typography.titleMedium)
                when {
                    state.historyLoading -> CircularProgressIndicator(Modifier.padding(AppDimens.screenPadding))
                    state.historyError -> {
                        Text(stringResource(R.string.ai_chat_history_error))
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                    }
                    state.history.isEmpty() -> Text(stringResource(R.string.ai_chat_history_empty),
                        modifier = Modifier.padding(vertical = AppDimens.screenPadding))
                    else -> LazyColumn(Modifier.heightIn(max = AppDimens.dialogEditMaxHeight)) {
                        items(state.history, key = { it.id }) { session ->
                            Column(Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                                .semantics(mergeDescendants = true) {}.clickable { onPick(session.id) }
                                .padding(vertical = AppDimens.panelRowVerticalPadding,
                                    horizontal = AppDimens.manageActionSpacing)) {
                                Text(session.title.ifBlank {
                                    session.messages.firstOrNull { it.role == "user" }?.content?.take(40)
                                        ?: stringResource(R.string.ai_chat_new)
                                }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium)
                                session.messages.lastOrNull()?.content?.takeIf(String::isNotEmpty)?.let {
                                    Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
}
