package io.legado.app.ui.ai.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppScaffold

/** 只收集状态并编排组件；配置、历史和生成任务均在 Gateway/ViewModel 中。 */
@Composable
internal fun AiChatScreen(
    modifier: Modifier = Modifier,
    viewModel: AiChatViewModel,
    onBackClick: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val messages = state.session?.messages.orEmpty()
    val listState = rememberLazyListState()
    LaunchedEffect(state.session?.id, messages.lastOrNull()?.id, messages.lastOrNull()?.content?.length) {
        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
        if (messages.isNotEmpty() && !listState.isScrollInProgress &&
            (last == null || last.index >= messages.lastIndex - 1)) {
            listState.scrollToItem(messages.lastIndex, last?.size ?: 0)
        }
    }
    BackHandler(state.showHistory || state.showModelPicker) {
        viewModel.showHistory(false)
        viewModel.showModelPicker(false)
    }
    AppScaffold(
        topBar = { AiChatToolbar(state = state, onBack = onBackClick,
            onHistory = { viewModel.showHistory(true) }, onNew = viewModel::newSession,
            onSettings = onOpenSettings) },
        bottomBar = { AiChatComposer(state = state, onDraftChange = viewModel::updateDraft,
            onSend = viewModel::send, onStop = viewModel::stop) },
    ) { padding ->
        Column(modifier.fillMaxSize().padding(padding)) {
            TextButton(onClick = { viewModel.showModelPicker(true) },
                enabled = !state.sending && !state.refreshingModels) {
                Text(state.selectedModel?.detail ?: stringResource(R.string.ai_pick_model),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!state.context.isNullOrBlank()) {
                Column(Modifier.padding(horizontal = AppDimens.panelRowHorizontalPadding)) {
                    Row(Modifier.fillMaxWidth().minimumInteractiveComponentSize().toggleable(
                        value = state.includeContext, enabled = !state.sending, role = Role.Checkbox,
                        onValueChange = viewModel::setIncludeContext), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(state.includeContext, onCheckedChange = null, enabled = !state.sending)
                        Text(stringResource(R.string.ai_chat_include_context),
                            style = MaterialTheme.typography.labelLarge)
                    }
                    Text(state.context.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val error = state.error
            if (error != null || (!state.hasModel && !state.refreshingModels)) {
                Text(when (error) {
                    is AiChatError.Failure -> error.message?.takeIf(String::isNotBlank)
                        ?: stringResource(R.string.ai_request_network_error)
                    else -> stringResource(R.string.ai_chat_no_model)
                }, modifier = Modifier.padding(AppDimens.manageCardPadding),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (state.session == null && !state.loading) TextButton(onClick = viewModel::retryLoadSession) {
                    Text(stringResource(R.string.retry))
                }
            }
            if (state.contextTrimmed || state.historyTrimmed) Text(stringResource(R.string.ai_chat_budget_trimmed),
                modifier = Modifier.padding(horizontal = AppDimens.panelRowHorizontalPadding),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.canRetry) TextButton(onClick = viewModel::retry) {
                Text(stringResource(R.string.ai_chat_retry_answer))
            }
            if (messages.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (state.loading) CircularProgressIndicator()
                else Text(stringResource(R.string.ai_chat_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(AppDimens.manageCardPadding),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
                items(messages, key = { it.id }) { AiChatMessageBubble(message = it) }
            }
        }
    }
    if (state.showModelPicker) AiChatModelPicker(models = state.models, selected = state.model,
        onDismiss = { viewModel.showModelPicker(false) }, onPick = viewModel::selectModel)
    if (state.showHistory) AiChatHistoryDialog(state = state,
        onDismiss = { viewModel.showHistory(false) }, onPick = viewModel::openSession,
        onRetry = { viewModel.showHistory(true) })
}
