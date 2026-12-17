package io.legado.app.domain.gateway

import io.legado.app.domain.model.AiChatConfiguration
import io.legado.app.domain.model.AiChatModelSelection
import io.legado.app.domain.model.AiChatReply
import io.legado.app.domain.model.AiChatSession
import io.legado.app.domain.model.AiChatUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/** 存量会话的适配边界。默认非流式路径保留旧 Gateway 的兼容性，真实适配器实现增量流。 */
internal interface AiChatGateway {
    fun session(sessionId: String?, separateContext: Boolean): Flow<AiChatSession>
    fun configuration(): Flow<AiChatConfiguration>
    fun history(): Flow<List<AiChatSession>> = flowOf(emptyList())
    suspend fun newSession(): AiChatSession
    suspend fun bindModel(selection: AiChatModelSelection)
    /** 仅回读已指定会话，不能为停止操作创建或回退到其他历史。 */
    suspend fun interruptedSession(sessionId: String): AiChatSession? = null
    suspend fun saveContext(session: AiChatSession) = Unit
    suspend fun send(session: AiChatSession, text: String, selection: AiChatModelSelection,
        context: String?): AiChatReply
    fun stream(session: AiChatSession, text: String, selection: AiChatModelSelection,
        context: String?, includeContext: Boolean, retryLast: Boolean): Flow<AiChatUpdate> = flow {
        val reply = send(session, text, selection, context.takeIf { includeContext })
        emit(AiChatUpdate(reply.session, error = reply.error))
    }
}
