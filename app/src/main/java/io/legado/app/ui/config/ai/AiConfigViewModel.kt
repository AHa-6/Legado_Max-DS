package io.legado.app.ui.config.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.domain.gateway.AiConfigGateway
import io.legado.app.domain.model.AiConfigModel
import io.legado.app.domain.model.AiConfigModelRef
import io.legado.app.domain.model.AiConfigProvider
import io.legado.app.domain.model.AiFeatureBinding
import io.legado.app.help.ai.AiChatException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 配置页的编辑状态与请求所有者。通过构造注入已有存储/传输边界；不接触 Context。
 * 编辑、保存或删除前先使请求代次失效，取消后的迟到结果不能覆盖新配置。
 */
internal class AiConfigViewModel(
    private val gateway: AiConfigGateway,
    private val logFailure: (String, Throwable) -> Unit,
) : ViewModel() {
    private val state = MutableStateFlow(AiConfigUiState())
    val uiState: StateFlow<AiConfigUiState> = state.asStateFlow()
    // Toast 为非关键反馈，只保留最近一次；详细请求结果仍保留在 uiState 可恢复区域。
    private val feedback = Channel<AiConfigFeedback>(Channel.CONFLATED)
    val events = feedback.receiveAsFlow()
    private val jobs = mutableMapOf<String, Job>()
    private val requestIds = mutableMapOf<String, Int>()
    private var nextRequestId = 0
    private var testJob: Job? = null
    private var testRequestId = 0
    private var loadJob: Job? = null

    init { reload() }

    fun reload() {
        if (state.value.saving) return
        cancelRequests()
        loadJob?.cancel()
        state.update { it.copy(loading = true, loadError = null) }
        loadJob = viewModelScope.launch {
            try {
                val snapshot = gateway.load().first()
                state.update { it.copy(snapshot = snapshot, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                recordFailure("loadConfiguration", error)
                state.update { it.copy(loading = false, loadError = AiConfigFeedback(AiConfigFeedbackKind.LOAD_FAILED)) }
            }
        }
    }

    fun editProvider(provider: AiConfigProvider?) {
        if (state.value.saving) return
        provider?.let { cancelProviderRequests(it.id) }
        state.update { it.copy(providerDraft = AiProviderDraft.from(provider ?: AiConfigProvider(id = "")),
            modelEditor = null, bindingPicker = null, keyVisible = false, editError = null) }
    }

    fun updateProvider(change: AiProviderDraft.() -> AiProviderDraft) {
        if (state.value.saving) return
        state.update { it.copy(providerDraft = it.providerDraft?.change(), editError = null) }
    }

    fun toggleKeyVisibility() { state.update { it.copy(keyVisible = !it.keyVisible) } }

    fun editModel(providerId: String, model: AiConfigModel?) {
        if (state.value.saving) return
        cancelProviderRequests(providerId)
        state.update { it.copy(providerDraft = null, keyVisible = false, bindingPicker = null,
            modelEditor = AiModelEditor(providerId, AiModelDraft.from(model ?: AiConfigModel(id = ""),
                state.value.snapshot.providers.firstOrNull { it.id == providerId }?.protocol
                    ?: io.legado.app.help.ai.AiApiProtocol.OPENAI)), editError = null) }
    }

    fun updateModel(change: AiModelDraft.() -> AiModelDraft) {
        if (state.value.saving) return
        state.update { current -> current.copy(modelEditor = current.modelEditor?.let {
            it.copy(draft = it.draft.change())
        }, editError = null) }
    }

    fun dismissEditor() {
        if (state.value.saving) return
        state.update { it.copy(providerDraft = null, modelEditor = null, keyVisible = false, editError = null) }
    }

    fun saveProvider() {
        val draft = state.value.providerDraft ?: return
        val provider = draft.toConfig() ?: return
        cancelProviderRequests(provider.id)
        var saved: AiConfigProvider? = null
        changeConfiguration(closeEditor = true, onLoaded = { saved?.let(::refreshModels) }) {
            saved = gateway.saveProvider(provider, draft.base.id.isBlank())
        }
    }

    fun saveModel() {
        val editor = state.value.modelEditor ?: return
        val model = editor.draft.toConfig() ?: return
        cancelProviderRequests(editor.providerId)
        changeConfiguration(closeEditor = true) { gateway.saveModel(editor.providerId, model) }
    }

    fun removeProvider(id: String) {
        cancelProviderRequests(id)
        changeConfiguration { gateway.removeProvider(id) }
    }

    fun removeModel(providerId: String, modelId: String) {
        cancelProviderRequests(providerId)
        changeConfiguration { gateway.removeModel(providerId, modelId) }
    }

    fun showBindingPicker(feature: AiFeatureBinding?) {
        if (!state.value.saving) state.update { it.copy(bindingPicker = feature) }
    }

    fun bind(feature: AiFeatureBinding, ref: AiConfigModelRef) {
        changeConfiguration { gateway.bind(feature, ref) }
    }

    private fun changeConfiguration(
        closeEditor: Boolean = false,
        onLoaded: (() -> Unit)? = null,
        block: suspend () -> Unit,
    ) {
        if (state.value.saving) return
        cancelRequests()
        loadJob?.cancel()
        state.update { it.copy(saving = true, editError = null, actionError = null) }
        viewModelScope.launch {
            var loaded = false
            try {
                block()
                // 已落盘后关闭新增草稿，避免随后读取失败重试时重复新增供应商。
                state.update { current -> if (closeEditor) current.copy(providerDraft = null,
                    modelEditor = null, keyVisible = false) else current.copy(bindingPicker = null) }
                try {
                    val snapshot = gateway.load().first()
                    state.update { it.copy(snapshot = snapshot, loading = false, loadError = null) }
                    loaded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Exception) {
                    recordFailure("reloadAfterSave", error)
                    state.update { it.copy(loading = false, loadError = AiConfigFeedback(AiConfigFeedbackKind.LOAD_FAILED)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Exception) {
                recordFailure("saveConfiguration", failure)
                val error = AiConfigFeedback(AiConfigFeedbackKind.SAVE_FAILED)
                state.update { if (closeEditor) it.copy(editError = error) else it.copy(actionError = error) }
                feedback.trySend(error)
            } finally {
                state.update { it.copy(saving = false) }
            }
            // 仅在写入和重读都成功后使用落盘 ID 获取一次列表，不自动生成。
            if (loaded) onLoaded?.invoke()
        }
    }

    fun toggleExpanded(id: String) {
        state.update { it.copy(expandedProviders = if (id in it.expandedProviders) it.expandedProviders - id else it.expandedProviders + id) }
    }

    fun cancelRefresh(id: String) {
        cancelDiscovery(id)
        state.update { it.copy(discoveryResults = it.discoveryResults + (id to AiConfigFeedback(AiConfigFeedbackKind.CANCELLED))) }
    }

    private fun cancelDiscovery(id: String) {
        requestIds.remove(id)
        jobs.remove(id)?.cancel()
        state.update { it.copy(fetching = it.fetching - id) }
    }

    private fun cancelProviderRequests(id: String) {
        cancelDiscovery(id)
        if (state.value.testingRef?.providerId == id) cancelTest()
        state.update { it.copy(discoveryResults = it.discoveryResults - id,
            testResults = it.testResults.filterKeys { ref -> ref.providerId != id }) }
    }

    fun refreshModels(provider: AiConfigProvider) {
        if (state.value.saving || state.value.providerDraft?.base?.id == provider.id ||
            state.value.modelEditor?.providerId == provider.id) return
        cancelDiscovery(provider.id)
        val requestId = ++nextRequestId
        requestIds[provider.id] = requestId
        state.update { it.copy(fetching = it.fetching + provider.id, discoveryResults = it.discoveryResults - provider.id) }
        // LAZY 防止同步 Fake/缓存立即完成后把已结束 Job 重新写进任务表。
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val ids = gateway.discover(provider).first()
                if (requestIds[provider.id] != requestId) return@launch
                val added = gateway.mergeDiscovery(provider, ids) ?: return@launch
                if (requestIds[provider.id] != requestId) return@launch
                val snapshot = gateway.load().first()
                if (requestIds[provider.id] != requestId) return@launch
                val result = AiConfigFeedback(AiConfigFeedbackKind.MODELS_LOADED, found = ids.size, added = added)
                val loadedProvider = snapshot.providers.firstOrNull { it.id == provider.id }
                state.update { current -> current.copy(
                    snapshot = current.snapshot.copy(providers = current.snapshot.providers.map { existing ->
                        if (existing.id == provider.id) loadedProvider ?: existing else existing
                    }),
                    discoveryResults = current.discoveryResults + (provider.id to result),
                ) }
                feedback.trySend(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordFailure("discoverModels", e)
                if (requestIds[provider.id] == requestId) {
                    val error = AiConfigFeedback(AiConfigFeedbackKind.MODELS_FAILED, safeDetail(e))
                    state.update { it.copy(discoveryResults = it.discoveryResults + (provider.id to error)) }
                    feedback.trySend(error)
                }
            } finally {
                if (requestIds[provider.id] == requestId) {
                    state.update { it.copy(fetching = it.fetching - provider.id) }
                    requestIds.remove(provider.id)
                    jobs.remove(provider.id)
                }
            }
        }
        jobs[provider.id] = job
        job.start()
    }

    fun cancelTest() {
        testRequestId++
        testJob?.cancel()
        testJob = null
        state.update { current -> current.copy(testingRef = null,
            testResults = current.testingRef?.let { current.testResults + (it to AiConfigFeedback(AiConfigFeedbackKind.CANCELLED)) }
                ?: current.testResults) }
    }

    fun testModel(provider: AiConfigProvider, model: AiConfigModel) {
        if (state.value.saving || state.value.providerDraft?.base?.id == provider.id ||
            state.value.modelEditor?.providerId == provider.id) return
        cancelTest()
        val requestId = testRequestId
        val ref = AiConfigModelRef(provider.id, model.id)
        state.update { it.copy(testingRef = ref, testResults = it.testResults - ref) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                gateway.test(provider, model)
                if (requestId == testRequestId) {
                    val result = AiConfigFeedback(AiConfigFeedbackKind.TEST_SUCCESS)
                    state.update { it.copy(testResults = it.testResults + (ref to result)) }
                    feedback.trySend(result)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordFailure("testModel", e)
                if (requestId == testRequestId) {
                    val error = AiConfigFeedback(AiConfigFeedbackKind.TEST_FAILED, safeDetail(e))
                    state.update { it.copy(testResults = it.testResults + (ref to error)) }
                    feedback.trySend(error)
                }
            } finally {
                if (requestId == testRequestId) {
                    state.update { it.copy(testingRef = null) }
                    testJob = null
                }
            }
        }
        testJob = job
        job.start()
    }

    /** 视图离开时停止网络任务；ViewModel 保留未保存草稿供重建后的页面继续编辑。 */
    fun cancelRequests() {
        jobs.keys.toList().forEach(::cancelDiscovery)
        cancelTest()
    }

    /** 保留异常栈定位，丢弃可能含用户输入的 message、cause 与 suppressed。 */
    private fun recordFailure(operation: String, error: Throwable) {
        val diagnostic = Exception("AI configuration operation failed").apply {
            stackTrace = error.stackTrace.copyOf()
        }
        logFailure(operation, diagnostic)
    }

    private fun safeDetail(error: Exception): String? = (error as? AiChatException)?.message
}
