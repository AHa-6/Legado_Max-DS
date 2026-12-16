package io.legado.app.ui.ai.chat

import io.legado.app.data.repository.AiChatRepository
import io.legado.app.domain.gateway.AiChatGateway

/** 沿用 Activity Factory 装配；存储与 Entity 转换在 Repository 内完成。 */
internal fun createAiChatGateway(): AiChatGateway = AiChatRepository()
