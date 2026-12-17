package io.legado.app.help.ai

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiProviderConfig

/**
 * aiProviders 的读取边界。Gson 可绕过 Kotlin 构造器，因此旧记录先读入可空 DTO，
 * 再构造可安全展示和 copy 的配置；不改供应商/模型 ID，不执行 IO 或自动写回。
 */
internal object AiProviderConfigCodec {
    private val storedType = object : TypeToken<List<StoredProvider?>>() {}.type

    /** 缺少稳定 ID 的损坏记录不可生成新引用；整体 JSON 损坏沿用空配置回退。 */
    fun decode(json: String, gson: Gson): List<AiProviderConfig> = runCatching {
        gson.fromJson<List<StoredProvider?>>(json, storedType)
            ?.mapNotNull { it?.toConfig() }.orEmpty()
    }.getOrDefault(emptyList())

    private data class StoredProvider(
        @SerializedName("id") val id: String? = null,
        @SerializedName("name") val name: String? = null,
        @SerializedName("baseUrl") val baseUrl: String? = null,
        @SerializedName("apiKey") val apiKey: String? = null,
        @SerializedName("headers") val headers: String? = null,
        @SerializedName("models") val models: List<StoredModel?>? = null,
        @SerializedName("apiType") val apiType: String? = null,
        @SerializedName("requestTimeoutSeconds") val requestTimeoutSeconds: Int? = null,
    ) {
        fun toConfig(): AiProviderConfig? {
            val stableId = id?.takeIf { it.isNotBlank() } ?: return null
            return AiProviderConfig(
                id = stableId,
                name = name.orEmpty(),
                baseUrl = baseUrl.orEmpty(),
                apiKey = apiKey.orEmpty(),
                headers = headers.orEmpty(),
                models = models?.mapNotNull { it?.toConfig() }.orEmpty(),
                apiType = apiType ?: AiApiProtocol.OPENAI.id,
                requestTimeoutSeconds = requestTimeoutSeconds,
            )
        }
    }

    private data class StoredModel(
        @SerializedName("id") val id: String? = null,
        @SerializedName("name") val name: String? = null,
        @SerializedName("modelId") val modelId: String? = null,
        @SerializedName("maxTokens") val maxTokens: Int? = null,
        @SerializedName("temperature") val temperature: Float? = null,
        @SerializedName("supportsReasoning") val supportsReasoning: Boolean? = null,
        @SerializedName("contextWindow") val contextWindow: Int? = null,
        @SerializedName("streaming") val streaming: Boolean? = null,
    ) {
        fun toConfig(): AiModelConfig? {
            val stableId = id?.takeIf { it.isNotBlank() } ?: return null
            return AiModelConfig(
                id = stableId,
                name = name.orEmpty(),
                modelId = modelId.orEmpty(),
                maxTokens = maxTokens,
                temperature = temperature,
                supportsReasoning = supportsReasoning ?: false,
                contextWindow = contextWindow,
                streaming = streaming,
            )
        }
    }
}
