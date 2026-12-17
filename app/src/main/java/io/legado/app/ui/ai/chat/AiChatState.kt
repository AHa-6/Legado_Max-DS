package io.legado.app.ui.ai.chat

import io.legado.app.domain.model.AiChatModelOption
import io.legado.app.domain.model.AiChatModelSelection
import io.legado.app.domain.model.AiChatSession

internal sealed interface AiChatError {
    data object NoModel : AiChatError
    data class Failure(val message: String?) : AiChatError
}

internal data class AiChatUiState(
    val session: AiChatSession? = null,
    val draft: String = "",
    val context: String? = null,
    val includeContext: Boolean = true,
    val loading: Boolean = true,
    val refreshingModels: Boolean = true,
    val sending: Boolean = false,
    val stopping: Boolean = false,
    val requestStopped: Boolean = false,
    val contextTrimmed: Boolean = false,
    val historyTrimmed: Boolean = false,
    val model: AiChatModelSelection = AiChatModelSelection(),
    val models: List<AiChatModelOption> = emptyList(),
    val showModelPicker: Boolean = false,
    val showHistory: Boolean = false,
    val historyLoading: Boolean = false,
    val history: List<AiChatSession> = emptyList(),
    val historyError: Boolean = false,
    val error: AiChatError? = null,
) {
    val selectedModel: AiChatModelOption? get() = models.firstOrNull { it.selection == model }
    val hasModel: Boolean get() = selectedModel?.configured == true
    val canSend: Boolean get() = !loading && !refreshingModels && !sending &&
        session != null && draft.isNotBlank() && hasModel
    val lastQuestion: String? get() = session?.messages?.lastOrNull { it.role == "user" }?.content
    val canRetry: Boolean get() = !loading && !refreshingModels && !sending && hasModel && !lastQuestion.isNullOrBlank() &&
        session?.messages?.lastOrNull()?.let { it.role == "assistant" && (it.error || it.incomplete) } == true
}

