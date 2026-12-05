package io.legado.app.ui.config.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.legado.app.R
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.help.ai.AiChatException
import io.legado.app.help.ai.AiChatService
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.AiModelDiscovery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import splitties.init.appCtx

/** 设置页瞬态状态。请求绑定组合生命周期，编辑或删除供应商时取消并丢弃旧请求。 */
internal class AiConfigState(
    private val scope: CoroutineScope,
    private val onToast: (String) -> Unit,
) {
    var revision by mutableStateOf(0)
    var editingProvider by mutableStateOf<AiProviderConfig?>(null)
    var showProviderDialog by mutableStateOf(false)
    var editingModelTarget by mutableStateOf<String?>(null)
    var editingModel by mutableStateOf<AiModelConfig?>(null)
    var testingRef by mutableStateOf<AiModelRef?>(null)
        private set
    var fetching by mutableStateOf(setOf<String>())
        private set
    var discoveryErrors by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var expandedProviders by mutableStateOf(setOf<String>())
        private set
    private val jobs = mutableMapOf<String, Job>()
    private val requestIds = mutableMapOf<String, Int>()
    private var nextRequestId = 0
    private var testJob: Job? = null
    private var testRequestId = 0

    fun toggleExpanded(id: String) {
        expandedProviders = if (id in expandedProviders) expandedProviders - id else expandedProviders + id
    }

    private fun cancelTest() {
        testRequestId++
        testJob?.cancel()
        testJob = null
        testingRef = null
    }

    fun removeProvider(id: String) {
        requestIds.remove(id)
        jobs.remove(id)?.cancel()
        fetching = fetching - id
        discoveryErrors = discoveryErrors - id
        expandedProviders = expandedProviders - id
        if (testingRef?.providerId == id) cancelTest()
        AiConfigStore.remove(id)
        revision++
    }

    fun removeModel(providerId: String, modelId: String) {
        if (testingRef == AiModelRef(providerId, modelId)) cancelTest()
        AiConfigStore.removeModel(providerId, modelId)
        revision++
    }

    fun saveModel(providerId: String, model: AiModelConfig) {
        if (testingRef == AiModelRef(providerId, model.id)) cancelTest()
        AiConfigStore.upsertModel(providerId, model)
        revision++
    }

    fun refreshModels(provider: AiProviderConfig) {
        if (testingRef?.providerId == provider.id) cancelTest()
        val requestId = ++nextRequestId
        requestIds[provider.id] = requestId
        jobs.remove(provider.id)?.cancel()
        fetching = fetching + provider.id
        discoveryErrors = discoveryErrors - provider.id
        jobs[provider.id] = scope.launch {
            try {
                val models = AiModelDiscovery.fetch(provider)
                if (requestIds[provider.id] != requestId) return@launch
                val added = AiConfigStore.mergeDiscoveredModels(provider, models) ?: return@launch
                revision++
                onToast(appCtx.getString(R.string.ai_models_loaded, models.size, added))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestIds[provider.id] == requestId) {
                    val message = (e as? AiChatException)?.message
                        ?: appCtx.getString(R.string.ai_models_failed)
                    discoveryErrors = discoveryErrors + (provider.id to message)
                    onToast(message)
                }
            } finally {
                if (requestIds[provider.id] == requestId) {
                    fetching = fetching - provider.id
                    jobs.remove(provider.id)
                    requestIds.remove(provider.id)
                }
            }
        }
    }

    fun testModel(provider: AiProviderConfig, model: AiModelConfig) {
        cancelTest()
        val requestId = testRequestId
        testingRef = AiModelRef(provider.id, model.id)
        testJob = scope.launch {
            try {
                AiChatService.testConnection(provider, model)
                if (requestId == testRequestId) onToast(appCtx.getString(R.string.ai_test_success))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestId == testRequestId) {
                    onToast((e as? AiChatException)?.message ?: appCtx.getString(R.string.ai_test_failed))
                }
            } finally {
                if (requestId == testRequestId) {
                    testingRef = null
                    testJob = null
                }
            }
        }
    }
}
