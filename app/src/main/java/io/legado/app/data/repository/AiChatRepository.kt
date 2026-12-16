package io.legado.app.data.repository

import io.legado.app.R
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.domain.gateway.AiChatGateway
import io.legado.app.domain.model.AiChatConfiguration
import io.legado.app.domain.model.AiChatMessage
import io.legado.app.domain.model.AiChatModelOption
import io.legado.app.domain.model.AiChatModelSelection
import io.legado.app.domain.model.AiChatReply
import io.legado.app.domain.model.AiChatSession
import io.legado.app.domain.model.AiChatUpdate
import io.legado.app.help.ai.AiChatException
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.ChatEngine
import io.legado.app.help.ai.ChatMessage
import io.legado.app.help.ai.ChatModelPicker
import io.legado.app.help.ai.ChatSession
import io.legado.app.help.ai.ChatStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/**
 * 对话页面与存量偏好会话、生成引擎之间的边界。
 * 构造注入已有配置源，存储转换和 IO 归 Repository，页面仅接收领域值。
 */
internal class AiChatRepository(
    private val chatStore: ChatStore = ChatStore,
    private val configStore: AiConfigStore = AiConfigStore,
) : AiChatGateway {
    override fun session(sessionId: String?, separateContext: Boolean): Flow<AiChatSession> = flow {
        val session = if (sessionId != null) {
            chatStore.load(sessionId)
                ?: throw AiChatException(appCtx.getString(R.string.ai_chat_history_error))
        } else if (separateContext) chatStore.newSession()
        else chatStore.latestSession() ?: chatStore.newSession()
        emit(session.toDomainSession())
    }.flowOn(Dispatchers.IO)

    override fun configuration(): Flow<AiChatConfiguration> = flow {
        configStore.invalidate()
        val selected = ChatModelPicker.resolve().toSelection()
        val models = configStore.all().flatMap { provider ->
            provider.models.map { model ->
                val ref = AiModelRef(provider.id, model.id)
                AiChatModelOption(ref.toSelection(), model.displayName,
                    "${provider.displayName} · ${model.modelId}", configStore.isConfigured(ref))
            }
        }
        emit(AiChatConfiguration(selected, models))
    }.flowOn(Dispatchers.IO)

    override fun history(): Flow<List<AiChatSession>> = flow {
        emit(chatStore.sessions().map { it.toDomainSession() })
    }.flowOn(Dispatchers.IO)

    override suspend fun newSession(): AiChatSession =
        withContext(Dispatchers.IO) { chatStore.newSession().also(chatStore::save).toDomainSession() }

    override suspend fun bindModel(selection: AiChatModelSelection) = withContext(Dispatchers.IO) {
        ChatModelPicker.bind(selection.toRef())
    }

    override suspend fun interruptedSession(sessionId: String): AiChatSession? =
        withContext(Dispatchers.IO) { chatStore.load(sessionId)?.toDomainSession() }

    override suspend fun saveContext(session: AiChatSession) {
        withContext(Dispatchers.IO) { chatStore.saveContext(session.toStoredSession()) }
    }

    override suspend fun send(session: AiChatSession, text: String, selection: AiChatModelSelection,
        context: String?): AiChatReply = withContext(Dispatchers.IO) {
        val reply = ChatEngine.send(session.toStoredSession(), text, selection.toRef(), context = context)
        AiChatReply(reply.session.toDomainSession(), reply.error)
    }

    override fun stream(session: AiChatSession, text: String, selection: AiChatModelSelection,
        context: String?, includeContext: Boolean, retryLast: Boolean): Flow<AiChatUpdate> =
        ChatEngine.stream(session.toStoredSession(), text, selection.toRef(), context = context,
            retryLast = retryLast, includeContext = includeContext).map { update ->
            AiChatUpdate(update.session.toDomainSession(), update.finished, update.error,
                update.contextTrimmed, update.historyTrimmed)
        }.flowOn(Dispatchers.IO)

    private fun AiModelRef.toSelection() = AiChatModelSelection(providerId, modelId)
    private fun AiChatModelSelection.toRef() = AiModelRef(providerId, modelId)

    private fun ChatSession.toDomainSession(): AiChatSession {
        val occurrences = mutableMapOf<Pair<Long, String>, Int>()
        return AiChatSession(id, title, messages.map { message ->
            val identity = message.time to message.role
            val occurrence = occurrences[identity] ?: 0
            occurrences[identity] = occurrence + 1
            AiChatMessage(message.id ?: "$id:${message.time}:${message.role}:$occurrence",
                message.role, message.content, message.time, message.error, message.incomplete,
                message.state == ChatMessage.STATE_PENDING, message.failureMessage)
        }, createdAt, updatedAt, context, includeContext != false)
    }

    private fun AiChatSession.toStoredSession() = ChatSession(id, title, messages.map {
        ChatMessage(it.role, it.content, it.time, it.error, it.id,
            when {
                it.error -> ChatMessage.STATE_FAILED
                it.generating -> ChatMessage.STATE_PENDING
                it.incomplete -> ChatMessage.STATE_INTERRUPTED
                else -> ChatMessage.STATE_COMPLETE
            }, it.failureMessage)
    }, createdAt, updatedAt, context, includeContext)
}
