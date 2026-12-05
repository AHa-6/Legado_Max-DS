package io.legado.app.ui.ai.chat

// 依照仓库当前 DI 使用手动 Factory；沿用现有服务，不引入 Hilt 入口或虚构迁移期限。
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 持有会话、失败草稿与请求快照；Activity/Compose 重建不再重发请求。 */
internal class AiChatViewModel(
    private val gateway: AiChatGateway,
    private val savedState: SavedStateHandle,
    private val logFailure: (String, Throwable) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        AiChatUiState(
            draft = savedState[DRAFT] ?: "",
            context = savedState[CONTEXT],
            model = AiChatModelSelection(savedState[PROVIDER] ?: "", savedState[MODEL] ?: ""),
            showModelPicker = savedState[PICKER] ?: false,
        )
    )
    val uiState = mutableState.asStateFlow()
    private var configurationJob: Job? = null
    private var configurationRevision = 0

    init {
        loadSession()
        refreshConfiguration()
    }

    fun sessionIdForRecreation(): String? = mutableState.value.session?.id ?: savedState[SESSION_ID]

    fun updateDraft(value: String) {
        if (mutableState.value.sending) return
        savedState[DRAFT] = value
        mutableState.update { it.copy(draft = value) }
    }

    fun showModelPicker(show: Boolean) {
        if (show && mutableState.value.sending) return
        savedState[PICKER] = show
        mutableState.update { it.copy(showModelPicker = show) }
    }

    /** 设置返回时重新读取配置；在途请求继续使用点击发送时捕获的引用。 */
    fun refreshConfiguration() {
        val revision = ++configurationRevision
        configurationJob?.cancel()
        mutableState.update { it.copy(refreshingModels = true) }
        configurationJob = viewModelScope.launch {
            try {
                applyConfiguration(gateway.configuration().flowOn(ioDispatcher).first())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("refreshConfiguration sessionId=${savedState.get<String>(SESSION_ID)}", error)
                mutableState.update { it.copy(error = AiChatError.Failure(error.message)) }
            } finally {
                if (revision == configurationRevision) mutableState.update { it.copy(refreshingModels = false) }
            }
        }
    }

    fun selectModel(selection: AiChatModelSelection) {
        if (mutableState.value.sending || mutableState.value.refreshingModels) return
        val revision = ++configurationRevision
        configurationJob?.cancel()
        showModelPicker(false)
        mutableState.update { it.copy(refreshingModels = true) }
        configurationJob = viewModelScope.launch {
            try {
                val configuration = withContext(ioDispatcher) {
                    gateway.bindModel(selection)
                    gateway.configuration().first()
                }
                applyConfiguration(configuration)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("selectModel providerId=${selection.providerId} modelId=${selection.modelId}", error)
                mutableState.update { it.copy(error = AiChatError.Failure(error.message)) }
            } finally {
                if (revision == configurationRevision) mutableState.update { it.copy(refreshingModels = false) }
            }
        }
    }

    fun retryLoadSession() {
        if (!mutableState.value.loading && mutableState.value.session == null) loadSession()
    }

    fun newSession() {
        if (mutableState.value.sending || mutableState.value.loading) return
        mutableState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val session = withContext(ioDispatcher) { gateway.newSession() }
                savedState[SESSION_ID] = session.id
                savedState[DRAFT] = ""
                mutableState.update { it.copy(session = session, draft = "") }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("newSession", error)
                mutableState.update { it.copy(error = AiChatError.Failure(error.message)) }
            } finally {
                mutableState.update { it.copy(loading = false) }
            }
        }
    }

    fun send() {
        val before = mutableState.value
        val session = before.session ?: return
        if (before.loading || before.refreshingModels || before.sending || before.draft.isBlank()) return
        if (!before.hasModel) {
            mutableState.update { it.copy(error = AiChatError.NoModel) }
            return
        }
        // 不清空原始草稿；异常、取消或进程重建后仍能原样重试。
        val requestModel = before.model
        mutableState.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            try {
                val reply = withContext(ioDispatcher) {
                    gateway.send(session, before.draft.trim(), requestModel, before.context)
                }
                val draft = if (reply.error == null) "" else before.draft
                savedState[SESSION_ID] = reply.session.id
                savedState[DRAFT] = draft
                mutableState.update {
                    it.copy(session = reply.session, draft = draft,
                        error = reply.error?.let { message -> AiChatError.Failure(message) })
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("send sessionId=${session.id} providerId=${requestModel.providerId} modelId=${requestModel.modelId}", error)
                mutableState.update { it.copy(error = AiChatError.Failure(error.message)) }
            } finally {
                mutableState.update { it.copy(sending = false) }
                // 设置可能在生成期间被修改，只影响下一次请求。
                if (currentCoroutineContext().isActive) refreshConfiguration()
            }
        }
    }

    private fun loadSession() {
        mutableState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val session = gateway.session(savedState[SESSION_ID],
                    !mutableState.value.context.isNullOrBlank()).flowOn(ioDispatcher).first()
                savedState[SESSION_ID] = session.id
                mutableState.update { it.copy(session = session) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("loadSession sessionId=${savedState.get<String>(SESSION_ID)}", error)
                mutableState.update { it.copy(error = AiChatError.Failure(error.message)) }
            } finally {
                mutableState.update { it.copy(loading = false) }
            }
        }
    }

    private fun applyConfiguration(configuration: AiChatConfiguration) {
        val selected = if (mutableState.value.sending) mutableState.value.model else configuration.selected
        savedState[PROVIDER] = selected.providerId
        savedState[MODEL] = selected.modelId
        mutableState.update { it.copy(models = configuration.models, model = selected) }
    }

    companion object {
        const val SESSION_ID = "aiChatSessionId"
        const val DRAFT = "aiChatDraft"
        const val CONTEXT = "aiChatContext"
        const val PROVIDER = "aiChatProvider"
        const val MODEL = "aiChatModelId"
        const val PICKER = "aiChatModelPicker"
    }
}
