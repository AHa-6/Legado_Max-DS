package io.legado.app.ui.ai.chat

// 当前项目使用调用方构造服务 + 手动 Factory；适配存量服务，无新增 DI 依赖。
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.lifecycle.AbstractSavedStateViewModelFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.savedstate.SavedStateRegistryOwner
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.ChatEngine
import io.legado.app.help.ai.ChatMessage
import io.legado.app.help.ai.ChatModelPicker
import io.legado.app.help.ai.ChatSession
import io.legado.app.help.ai.ChatStore
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** AI 对话与「划词问 AI」共用的全屏宿主；服务适配留在工厂边界。 */
class AiChatActivity : BaseComposeActivity() {
    private val viewModelDelegate = viewModels<AiChatViewModel> {
        AiChatViewModelFactory(this, intent.extras)
    }
    private val viewModel by viewModelDelegate

    override fun onResume() {
        super.onResume()
        viewModel.refreshConfiguration()
    }

    override fun recreate() {
        if (viewModelDelegate.isInitialized()) {
            // BaseComposeActivity.recreate 会全新启动 Activity，不能只依赖 SavedStateHandle。
            val state = viewModel.uiState.value
            intent.putExtra(AiChatViewModel.SESSION_ID, viewModel.sessionIdForRecreation())
            intent.putExtra(AiChatViewModel.DRAFT, state.draft)
            intent.putExtra(EXTRA_CONTEXT, state.context)
            intent.putExtra(AiChatViewModel.PROVIDER, state.model.providerId)
            intent.putExtra(AiChatViewModel.MODEL, state.model.modelId)
            intent.putExtra(AiChatViewModel.PICKER, state.showModelPicker)
        }
        super.recreate()
    }

    @Composable
    override fun ComposeContent() {
        AiChatScreen(
            viewModel = viewModel,
            onBackClick = { finish() },
            onOpenSettings = {
                startActivity(Intent(this, ConfigActivity::class.java)
                    .putExtra("configTag", ConfigTag.AI_CONFIG))
            },
        )
    }

    companion object {
        private const val EXTRA_CONTEXT = AiChatViewModel.CONTEXT
        private const val MAX_CONTEXT_CHARS = 24000

        /** 限制划词上下文的 Binder 大小；截断提示与原文一起保留到会话状态。 */
        fun start(context: Context, presetContext: String? = null) {
            val intent = Intent(context, AiChatActivity::class.java)
            if (!presetContext.isNullOrBlank()) {
                val bounded = if (presetContext.length > MAX_CONTEXT_CHARS) {
                    context.getString(io.legado.app.R.string.ai_chat_context_truncated) + "\n" +
                        presetContext.take(MAX_CONTEXT_CHARS)
                } else presetContext
                intent.putExtra(EXTRA_CONTEXT, bounded)
            }
            context.startActivity(intent)
        }
    }
}

private class AiChatViewModelFactory(
    owner: SavedStateRegistryOwner,
    defaultArgs: Bundle?,
) : AbstractSavedStateViewModelFactory(owner, defaultArgs) {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(key: String, modelClass: Class<T>, handle: SavedStateHandle): T {
        require(modelClass == AiChatViewModel::class.java)
        return AiChatViewModel(
            gateway = LegacyAiChatGateway(),
            savedState = handle,
            logFailure = { operation, error -> AppLog.put("AppTag.AiChat $operation", error) },
        ) as T
    }
}

/** 仅工厂接触存量 Entity/Store；ViewModel 使用可替换的值对象契约，全部调用由 IO 调度。 */
private class LegacyAiChatGateway : AiChatGateway {
    override fun session(sessionId: String?, separateContext: Boolean): Flow<AiChatSession> = flow {
        val session = if (sessionId != null) {
            // 新建的空会话可能还没落盘，也不能回退到其它来源的最近历史。
            ChatStore.load(sessionId) ?: ChatSession(id = sessionId, title = "")
        } else if (separateContext) {
            ChatStore.newSession()
        } else {
            ChatStore.latestSession() ?: ChatStore.newSession()
        }
        emit(session.toUiSession())
    }

    override fun configuration(): Flow<AiChatConfiguration> = flow {
        AiConfigStore.invalidate()
        val selected = ChatModelPicker.resolve().toSelection()
        val models = AiConfigStore.all().flatMap { provider ->
            provider.models.map { model ->
                val ref = AiModelRef(provider.id, model.id)
                AiChatModelOption(
                    selection = ref.toSelection(),
                    name = model.displayName,
                    detail = "${provider.displayName} · ${model.modelId}",
                    configured = AiConfigStore.isConfigured(ref),
                )
            }
        }
        emit(AiChatConfiguration(selected, models))
    }

    override suspend fun newSession(): AiChatSession = ChatStore.newSession().also(ChatStore::save).toUiSession()

    override suspend fun bindModel(selection: AiChatModelSelection) {
        ChatModelPicker.bind(selection.toRef())
    }

    override suspend fun send(
        session: AiChatSession,
        text: String,
        selection: AiChatModelSelection,
        context: String?,
    ): AiChatReply {
        val reply = ChatEngine.send(session.toStoredSession(), text, selection.toRef(), context = context)
        return AiChatReply(reply.session.toUiSession(), reply.error)
    }

    private fun AiModelRef.toSelection() = AiChatModelSelection(providerId, modelId)
    private fun AiChatModelSelection.toRef() = AiModelRef(providerId, modelId)

    private fun ChatSession.toUiSession(): AiChatSession {
        // 旧历史没有消息 ID。时间 + 角色 + 同时间同角色的重数保持追加、重载后的身份，
        // 不依赖正文或列表位置；同毫秒重复消息也不会产生重复 key。
        val occurrences = mutableMapOf<Pair<Long, String>, Int>()
        return AiChatSession(id, title, messages.map { message ->
            val identity = message.time to message.role
            val occurrence = occurrences[identity] ?: 0
            occurrences[identity] = occurrence + 1
            AiChatMessage(
                id = "$id:${message.time}:${message.role}:$occurrence",
                role = message.role,
                content = message.content,
                time = message.time,
                error = message.error,
            )
        }, createdAt, updatedAt)
    }

    private fun AiChatSession.toStoredSession() = ChatSession(
        id = id,
        title = title,
        messages = messages.map { ChatMessage(it.role, it.content, it.time, it.error) },
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}
