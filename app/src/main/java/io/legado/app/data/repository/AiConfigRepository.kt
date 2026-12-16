package io.legado.app.data.repository

import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.domain.gateway.AiConfigGateway
import io.legado.app.domain.model.AiConfigModel
import io.legado.app.domain.model.AiConfigModelRef
import io.legado.app.domain.model.AiConfigProvider
import io.legado.app.domain.model.AiConfigSnapshot
import io.legado.app.domain.model.AiFeatureBinding
import io.legado.app.help.ai.AiChatService
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.AiModelDiscovery
import io.legado.app.help.ai.ChatModelPicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * 将原 SharedPreferences 配置适配为领域值，保留旧 pref 与稳定引用。
 * 本模块没有 Room DAO，构造注入现有配置源；所有存储读改写都在 IO，网络不持有配置锁。
 */
internal class AiConfigRepository(
    private val store: AiConfigStore = AiConfigStore,
) : AiConfigGateway {
    override fun load(): Flow<AiConfigSnapshot> = flow {
        emit(loadSnapshot())
    }.flowOn(Dispatchers.IO)

    private fun loadSnapshot(): AiConfigSnapshot = synchronized(store) {
        AiConfigSnapshot(store.all().map { it.toDomain() }, ChatModelPicker.resolve().toDomain(),
            store.purifyModel().toDomain(), store.castingModel().toDomain())
    }

    override suspend fun saveProvider(provider: AiConfigProvider, newProvider: Boolean): AiConfigProvider =
        withContext(Dispatchers.IO) {
            if (newProvider) store.add(provider.toStored()).toDomain() else {
                // 连接编辑期间发现列表可能已更新；同一锁内保留落盘最新模型。
                synchronized(store) {
                    val latest = store.provider(provider.id) ?: error("Provider no longer exists")
                    provider.toStored().copy(models = latest.models).also(store::upsert).toDomain()
                }
            }
        }

    override suspend fun removeProvider(id: String) = withContext(Dispatchers.IO) { store.remove(id) }
    override suspend fun saveModel(providerId: String, model: AiConfigModel) = withContext(Dispatchers.IO) {
        synchronized(store) {
            checkNotNull(store.provider(providerId))
            val stored = model.toStored()
            val withId = if (stored.id.isBlank()) stored.copy(id = store.newModelId(providerId, stored.modelId)) else stored
            store.upsertModel(providerId, withId)
        }
    }
    override suspend fun removeModel(providerId: String, modelId: String) = withContext(Dispatchers.IO) {
        store.removeModel(providerId, modelId)
    }
    override suspend fun bind(feature: AiFeatureBinding, ref: AiConfigModelRef) = withContext(Dispatchers.IO) {
        when (feature) {
            AiFeatureBinding.CHAT -> ChatModelPicker.bind(ref.toStored())
            AiFeatureBinding.PURIFY -> store.setPurifyModel(ref.toStored())
            AiFeatureBinding.CASTING -> store.setCastingModel(ref.toStored())
        }
    }
    override fun discover(provider: AiConfigProvider): Flow<List<String>> = flow {
        emit(AiModelDiscovery.fetch(provider.toStored()))
    }.flowOn(Dispatchers.IO)
    override suspend fun mergeDiscovery(provider: AiConfigProvider, ids: List<String>): Int? = withContext(Dispatchers.IO) {
        val requestContext = currentCoroutineContext()
        requestContext.ensureActive()
        synchronized(store) {
            requestContext.ensureActive()
            val current = store.provider(provider.id) ?: return@synchronized null
            if (current.apiType != provider.apiType || current.requestTimeoutSeconds != provider.requestTimeoutSeconds) {
                return@synchronized null
            }
            store.mergeDiscoveredModels(provider.toStored(), ids)
        }
    }
    override suspend fun test(provider: AiConfigProvider, model: AiConfigModel) {
        AiChatService.testConnection(provider.toStored(), model.toStored())
    }

    private fun AiProviderConfig.toDomain() = AiConfigProvider(id, name, baseUrl, apiKey, headers,
        models.map { it.toDomain() }, apiType, requestTimeoutSeconds)
    private fun AiConfigProvider.toStored() = AiProviderConfig(id, name, baseUrl, apiKey, headers,
        models.map { it.toStored() }, apiType, requestTimeoutSeconds)
    private fun AiModelConfig.toDomain() = AiConfigModel(id, name, modelId, maxTokens, temperature,
        supportsReasoning, contextWindow, streaming)
    private fun AiConfigModel.toStored() = AiModelConfig(id, name, modelId, maxTokens, temperature,
        supportsReasoning, contextWindow, streaming)
    private fun AiModelRef.toDomain() = AiConfigModelRef(providerId, modelId)
    private fun AiConfigModelRef.toStored() = AiModelRef(providerId, modelId)
}
