package io.legado.app.domain.model

import androidx.compose.runtime.Immutable

/** UI 接收稳定引用与展示信息，不持有供应商密钥或持久层 Entity。 */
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
    val incomplete: Boolean = false,
    val generating: Boolean = false,
    val failureMessage: String? = null,
)

@Immutable
internal data class AiChatSession(
    val id: String,
    val title: String,
    val messages: List<AiChatMessage>,
    val createdAt: Long,
    val updatedAt: Long,
    val context: String? = null,
    val includeContext: Boolean = true,
)

internal data class AiChatConfiguration(
    val selected: AiChatModelSelection,
    val models: List<AiChatModelOption>,
)

internal data class AiChatReply(val session: AiChatSession, val error: String? = null)
internal data class AiChatUpdate(
    val session: AiChatSession,
    val finished: Boolean = true,
    val error: String? = null,
    val contextTrimmed: Boolean = false,
    val historyTrimmed: Boolean = false,
)

