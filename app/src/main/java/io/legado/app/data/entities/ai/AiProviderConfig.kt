package io.legado.app.data.entities.ai

import com.google.gson.annotations.SerializedName
import io.legado.app.help.ai.AiApiProtocol

/**
 * 供应商端点、认证和模型配置，继续由原有 aiProviders JSON 保存。
 * apiType 使用稳定协议 id；旧 Gson JSON 经 AiProviderConfigCodec 补齐后再构造配置。
 * nullable 新字段仍通过安全 getter 兼容历史值；此实体不执行网络或存储 IO。
 */
data class AiProviderConfig(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String = "",
    @SerializedName("baseUrl") val baseUrl: String = "",
    @SerializedName("apiKey") val apiKey: String = "",
    @SerializedName("headers") val headers: String = "",
    @SerializedName("models") val models: List<AiModelConfig> = emptyList(),
    @SerializedName("apiType") val apiType: String = "openai",
    @SerializedName("requestTimeoutSeconds") val requestTimeoutSeconds: Int? = 120,
) {
    val displayName: String get() = name.ifBlank { baseUrl }
    val protocol: AiApiProtocol get() = AiApiProtocol.fromId(apiType)

    /** 缺失、null 或非正的旧值采用两分钟；显式配置限制在一小时内。 */
    val effectiveTimeoutSeconds: Int
        get() = requestTimeoutSeconds?.takeIf { it > 0 }?.coerceAtMost(3600) ?: 120

    val isUsable: Boolean get() = baseUrl.isNotBlank() && models.isNotEmpty()

    fun model(modelId: String?): AiModelConfig? {
        if (modelId.isNullOrBlank()) return null
        return models.firstOrNull { it.id == modelId }
    }
}

/** 模型的稳定引用、生成参数及能力；streaming 为 null 时兼容旧 JSON 并启用流式。 */
data class AiModelConfig(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String = "",
    @SerializedName("modelId") val modelId: String = "",
    @SerializedName("maxTokens") val maxTokens: Int? = null,
    @SerializedName("temperature") val temperature: Float? = null,
    @SerializedName("supportsReasoning") val supportsReasoning: Boolean = false,
    @SerializedName("contextWindow") val contextWindow: Int? = null,
    @SerializedName("streaming") val streaming: Boolean? = true,
) {
    val displayName: String get() = name.ifBlank { modelId }
    val isUsable: Boolean get() = modelId.isNotBlank()
    val usesStreaming: Boolean get() = streaming != false
}

/** 某项功能绑定的供应商/模型引用；保留旧字段与原 pref key。 */
data class AiModelRef(
    @SerializedName("providerId") val providerId: String = "",
    @SerializedName("modelId") val modelId: String = "",
) {
    val isConfigured: Boolean get() = providerId.isNotBlank() && modelId.isNotBlank()

    companion object {
        val NONE = AiModelRef()
    }
}
