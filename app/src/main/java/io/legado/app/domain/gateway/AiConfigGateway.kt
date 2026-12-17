package io.legado.app.domain.gateway

import io.legado.app.domain.model.AiConfigModel
import io.legado.app.domain.model.AiConfigModelRef
import io.legado.app.domain.model.AiConfigProvider
import io.legado.app.domain.model.AiConfigSnapshot
import io.legado.app.domain.model.AiFeatureBinding
import kotlinx.coroutines.flow.Flow

/** 设置状态机只依赖领域值；适配器负责 IO、Entity 转换与旧偏好兼容。 */
internal interface AiConfigGateway {
    fun load(): Flow<AiConfigSnapshot>
    suspend fun saveProvider(provider: AiConfigProvider, newProvider: Boolean): AiConfigProvider
    suspend fun removeProvider(id: String)
    suspend fun saveModel(providerId: String, model: AiConfigModel)
    suspend fun removeModel(providerId: String, modelId: String)
    suspend fun bind(feature: AiFeatureBinding, ref: AiConfigModelRef)
    fun discover(provider: AiConfigProvider): Flow<List<String>>
    suspend fun mergeDiscovery(provider: AiConfigProvider, ids: List<String>): Int?
    suspend fun test(provider: AiConfigProvider, model: AiConfigModel)
}
