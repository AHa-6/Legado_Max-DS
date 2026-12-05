package io.legado.app.ui.ai.chat

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow

/** UI 只接收稳定引用与展示信息，不持有供应商密钥或持久层 Entity。 */
@Immutable
internal data class AiChatModelSelection(val providerId: String = "", val modelId: String = "")

@Immutable
internal data class AiChatModelOption(
    val selection: AiChatModelSelection,
    val name: String,
    val detail: String,
    val configured: Boolean,
)

@Immutable
internal data class AiChatMessage(
    val id: String,
    val role: String,
    val content: String,
    val time: Long,
    val error: Boolean = false,
)

internal data class AiChatSession(
    val id: String,
    val title: String,
    val messages: List<AiChatMessage>,
    val createdAt: Long,
    val updatedAt: Long,
)

internal data class AiChatConfiguration(
    val selected: AiChatModelSelection,
    val models: List<AiChatModelOption>,
)

internal data class AiChatReply(val session: AiChatSession, val error: String? = null)

internal sealed interface AiChatError {
    data object NoModel : AiChatError
    data class Failure(val message: String?) : AiChatError
}

internal data class AiChatUiState(
    val session: AiChatSession? = null,
    val draft: String = "",
    val context: String? = null,
    val loading: Boolean = true,
    val refreshingModels: Boolean = true,
    val sending: Boolean = false,
    val model: AiChatModelSelection = AiChatModelSelection(),
    val models: List<AiChatModelOption> = emptyList(),
    val showModelPicker: Boolean = false,
    val error: AiChatError? = null,
) {
    val selectedModel: AiChatModelOption? get() = models.firstOrNull { it.selection == model }
    val hasModel: Boolean get() = selectedModel?.configured == true
    val canSend: Boolean get() = !loading && !refreshingModels && !sending &&
        session != null && draft.isNotBlank() && hasModel
}

/** 既有 SharedPreferences/ChatEngine 的可替换边界，适配器由 Activity 工厂提供。 */
internal interface AiChatGateway {
    fun session(sessionId: String?, separateContext: Boolean): Flow<AiChatSession>
    fun configuration(): Flow<AiChatConfiguration>
    suspend fun newSession(): AiChatSession
    suspend fun bindModel(selection: AiChatModelSelection)
    suspend fun send(
        session: AiChatSession,
        text: String,
        selection: AiChatModelSelection,
        context: String?,
    ): AiChatReply
}
