package io.legado.app.ui.ai.chat

// 当前工程通过 Activity Factory 注入适配器，沿用手动构造。
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.domain.gateway.AiChatGateway
import io.legado.app.domain.model.AiChatConfiguration
import io.legado.app.domain.model.AiChatModelSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 持有生成任务和请求快照；停止、切换历史后拒绝旧任务的迟到结果。 */
internal class AiChatViewModel(
    private val gateway: AiChatGateway,
    private val savedState: SavedStateHandle,
    private val logFailure: (String, Throwable) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val mutableState = MutableStateFlow(AiChatUiState(
        draft = savedState[DRAFT] ?: "", context = savedState[CONTEXT],
        includeContext = savedState[INCLUDE_CONTEXT] ?: true,
        model = AiChatModelSelection(savedState[PROVIDER] ?: "", savedState[MODEL] ?: ""),
        showModelPicker = savedState[PICKER] ?: false,
        showHistory = savedState[HISTORY] ?: false))
    val uiState = mutableState.asStateFlow()
    private var configurationJob: Job? = null
    private var configurationRevision = 0
    private var generationJob: Job? = null
    private var generationRevision = 0
    private var sessionJob: Job? = null
    private var sessionRevision = 0
    private var historyJob: Job? = null
    private var historyRevision = 0
    private val contextSaveMutex = Mutex()

    init { loadSession(); refreshConfiguration() }

    fun sessionIdForRecreation(): String? = mutableState.value.session?.id ?: savedState[SESSION_ID]

    fun updateDraft(value: String) {
        if (mutableState.value.sending) return
        savedState[DRAFT] = value
        mutableState.update { it.copy(draft = value) }
    }

    fun setIncludeContext(includeContext: Boolean) {
        if (mutableState.value.sending) return
        savedState[INCLUDE_CONTEXT] = includeContext
        mutableState.update { state -> state.copy(includeContext = includeContext,
            session = state.session?.copy(context = state.context, includeContext = includeContext)) }
        val session = mutableState.value.session ?: return
        viewModelScope.launch {
            try {
                contextSaveMutex.withLock {
                    withContext(ioDispatcher) { gateway.saveContext(session) }
                }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                logFailure("saveContext", error)
                if (mutableState.value.session?.id == session.id) failState(error)
            }
        }
    }

    fun showModelPicker(show: Boolean) {
        if (show && mutableState.value.sending) return
        savedState[PICKER] = show
        savedState[HISTORY] = false
        historyRevision++
        historyJob?.cancel()
        mutableState.update { it.copy(showModelPicker = show, showHistory = false, historyLoading = false) }
    }

    /** 在途请求使用捕获的引用；设置刷新只影响下一次请求。 */
    fun refreshConfiguration() {
        val revision = ++configurationRevision
        configurationJob?.cancel()
        mutableState.update { it.copy(refreshingModels = true) }
        configurationJob = viewModelScope.launch {
            try {
                val configuration = gateway.configuration().flowOn(ioDispatcher).first()
                if (revision == configurationRevision) applyConfiguration(configuration)
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (revision == configurationRevision) fail("refreshConfiguration", error)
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
                if (revision == configurationRevision) applyConfiguration(configuration)
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (revision == configurationRevision) fail("selectModel", error)
            } finally {
                if (revision == configurationRevision) mutableState.update { it.copy(refreshingModels = false) }
            }
        }
    }

    fun showHistory(show: Boolean) {
        if (show && (mutableState.value.sending || mutableState.value.loading)) return
        val revision = ++historyRevision
        historyJob?.cancel()
        savedState[HISTORY] = show
        savedState[PICKER] = false
        mutableState.update { it.copy(showHistory = show, showModelPicker = false, historyLoading = show) }
        if (!show) return
        mutableState.update { it.copy(historyError = false) }
        historyJob = viewModelScope.launch {
            try {
                val history = gateway.history().flowOn(ioDispatcher).first()
                if (revision == historyRevision) mutableState.update { it.copy(history = history) }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                logFailure("history", error)
                if (revision == historyRevision) mutableState.update { it.copy(historyError = true) }
            } finally {
                if (revision == historyRevision) mutableState.update { it.copy(historyLoading = false) }
            }
        }
    }

    fun openSession(id: String) {
        if (mutableState.value.sending || mutableState.value.loading) return
        showHistory(false)
        savedState[SESSION_ID] = id
        savedState[DRAFT] = ""
        savedState.remove<String>(CONTEXT)
        savedState.remove<Boolean>(INCLUDE_CONTEXT)
        mutableState.update { it.copy(draft = "", context = null, includeContext = true,
            requestStopped = false, contextTrimmed = false, historyTrimmed = false) }
        loadSession(id)
    }

    fun retryLoadSession() {
        if (!mutableState.value.loading && mutableState.value.session == null) loadSession()
    }

    fun newSession() {
        if (mutableState.value.sending || mutableState.value.loading) return
        showHistory(false)
        showModelPicker(false)
        val revision = ++sessionRevision
        sessionJob?.cancel()
        mutableState.update { it.copy(session = null, loading = true, error = null) }
        sessionJob = viewModelScope.launch {
            try {
                val session = withContext(ioDispatcher) { gateway.newSession() }
                if (revision != sessionRevision) return@launch
                savedState[SESSION_ID] = session.id
                savedState[DRAFT] = ""
                saveContext(null, true)
                mutableState.update { it.copy(session = session, draft = "", context = null,
                    includeContext = true, contextTrimmed = false, historyTrimmed = false, requestStopped = false) }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (revision == sessionRevision) fail("newSession", error)
            } finally {
                if (revision == sessionRevision) mutableState.update { it.copy(loading = false) }
            }
        }
    }

    fun send() {
        val state = mutableState.value
        startGeneration(state.draft, state.canRetry && state.draft.trim() == state.lastQuestion)
    }

    fun retry() {
        val state = mutableState.value
        if (state.canRetry) startGeneration(state.lastQuestion.orEmpty(), retryLast = true)
    }

    fun stop() {
        if (!mutableState.value.sending || mutableState.value.stopping) return
        mutableState.update { it.copy(stopping = true) }
        generationJob?.cancel()
    }

    private fun startGeneration(text: String, retryLast: Boolean) {
        val before = mutableState.value
        val session = before.session ?: return
        if (before.loading || before.refreshingModels || before.sending || text.isBlank()) return
        if (!before.hasModel) {
            mutableState.update { it.copy(error = AiChatError.NoModel) }
            return
        }
        val revision = ++generationRevision
        val requestModel = before.model
        mutableState.update { it.copy(sending = true, stopping = false, requestStopped = false,
            contextTrimmed = false, historyTrimmed = false, error = null) }
        var entered = false
        generationJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            entered = true
            try {
                gateway.stream(session, text.trim(), requestModel, before.context, before.includeContext, retryLast)
                    .flowOn(ioDispatcher).collect { update ->
                        if (revision != generationRevision) return@collect
                        val draft = if (update.finished && update.error == null) "" else before.draft
                        savedState[SESSION_ID] = update.session.id
                        savedState[DRAFT] = draft
                        mutableState.update { it.copy(session = update.session, draft = draft,
                            contextTrimmed = update.contextTrimmed, historyTrimmed = update.historyTrimmed,
                            error = update.error?.let { message -> AiChatError.Failure(message) }) }
                    }
            } catch (error: CancellationException) {
                // flowOn 的缓冲交接可能尚未展示最后增量；先等引擎取消落盘，再回读同一会话。
                val recovered = withContext(NonCancellable + ioDispatcher) {
                    try { gateway.interruptedSession(session.id)?.takeIf { it.id == session.id } }
                    catch (readError: Exception) {
                        if (readError !== error) error.addSuppressed(readError)
                        logFailure("recoverInterruptedSession", readError)
                        null
                    }
                }
                if (revision == generationRevision) mutableState.update { current ->
                    val restored = recovered ?: current.session?.let { active ->
                        active.copy(messages = active.messages.map { message ->
                            if (message.generating) message.copy(generating = false, incomplete = true) else message
                        })
                    }
                    current.copy(requestStopped = restored?.messages?.lastOrNull()?.incomplete != false,
                        session = restored)
                }
                throw error
            } catch (error: Exception) {
                if (revision == generationRevision) {
                    mutableState.update { current -> current.copy(session = current.session?.let { active ->
                        active.copy(messages = active.messages.map { message ->
                            if (message.generating) message.copy(generating = false, incomplete = true) else message
                        })
                    }) }
                    fail("send", error)
                }
            } finally {
                if (revision == generationRevision) {
                    mutableState.update { it.copy(sending = false, stopping = false) }
                    generationJob = null
                    if (viewModelScope.coroutineContext.isActive) refreshConfiguration()
                }
            }
        }
        // LAZY 任务在首轮调度前也能被停止，此时协程体的 finally 不会执行。
        generationJob?.invokeOnCompletion {
            if (!entered && revision == generationRevision) {
                mutableState.update { it.copy(sending = false, stopping = false, requestStopped = true) }
                generationJob = null
            }
        }
        generationJob?.start()
    }

    private fun loadSession(id: String? = savedState[SESSION_ID]) {
        val revision = ++sessionRevision
        sessionJob?.cancel()
        val source = mutableState.value
        mutableState.update { it.copy(session = null, loading = true, error = null) }
        sessionJob = viewModelScope.launch {
            try {
                val session = gateway.session(id, !source.context.isNullOrBlank()).flowOn(ioDispatcher).first()
                if (revision != sessionRevision) return@launch
                savedState[SESSION_ID] = session.id
                val context = source.context ?: session.context
                // 加载期间的开关操作优先，不能用请求开始时的旧值覆盖。
                val includeContext = if (savedState.contains(INCLUDE_CONTEXT)) {
                    mutableState.value.includeContext
                } else session.includeContext
                val restored = session.copy(context = context, includeContext = includeContext)
                saveContext(context, includeContext)
                mutableState.update { it.copy(session = restored, context = context, includeContext = includeContext) }
                if (restored != session) contextSaveMutex.withLock {
                    withContext(ioDispatcher) { gateway.saveContext(restored) }
                }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (revision == sessionRevision) fail("loadSession", error)
            } finally {
                if (revision == sessionRevision) mutableState.update { it.copy(loading = false) }
                if (revision == sessionRevision && mutableState.value.showHistory) showHistory(true)
            }
        }
    }

    private fun saveContext(context: String?, includeContext: Boolean) {
        savedState[CONTEXT] = context
        savedState[INCLUDE_CONTEXT] = includeContext
    }

    private fun fail(operation: String, error: Exception) {
        logFailure(operation, error)
        failState(error)
    }

    private fun failState(error: Exception) {
        mutableState.update { it.copy(error = AiChatError.Failure(error.message)) }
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
        const val INCLUDE_CONTEXT = "aiChatIncludeContext"
        const val PROVIDER = "aiChatProvider"
        const val MODEL = "aiChatModelId"
        const val PICKER = "aiChatModelPicker"
        const val HISTORY = "aiChatHistory"
    }
}
