package io.legado.app.data.entities.ai

import com.google.gson.annotations.SerializedName

/**
 * AI 供应商配置。
 *
 * 一个供应商 = 一套 OpenAI 兼容的 `POST {baseUrl}/chat/completions` 端点 + 一把 apiKey。
 * 之所以统一走 OpenAI 兼容协议而不是给每家写适配器：国内主流服务（DeepSeek、
 * 通义、智谱、Moonshot、硅基流动、OpenRouter、自建 one-api）都暴露同一套 schema，
 * 一套代码就能覆盖，新增供应商只需填 baseUrl + modelId。
 *
 * @param id 稳定标识，配置项改名字也不变，用来在「朗读分角色」等引用处绑定
 * @param name 展示名，用户可改
 * @param baseUrl 形如 `https://api.deepseek.com/v1`，末尾不加斜杠
 * @param apiKey 明文存储，与书源等既有数据同级（都在本机 SharedPreferences/DB）
 * @param headers 额外请求头，逐行 `K: V`，给需要特殊头的代理网关用
 * @param models 该供应商下用户配置的模型
 */
data class AiProviderConfig(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String = "",
    @SerializedName("baseUrl") val baseUrl: String = "",
    @SerializedName("apiKey") val apiKey: String = "",
    @SerializedName("headers") val headers: String = "",
    @SerializedName("models") val models: List<AiModelConfig> = emptyList(),
) {
    val displayName: String get() = name.ifBlank { baseUrl }

    /** 该供应商是否配置到「能发请求」的程度。 */
    val isUsable: Boolean get() = baseUrl.isNotBlank() && models.isNotEmpty()

    fun model(modelId: String?): AiModelConfig? {
        if (modelId.isNullOrBlank()) return null
        return models.firstOrNull { it.id == modelId }
    }
}

/**
 * AI 模型配置。
 *
 * @param id 稳定标识（同一供应商内唯一），配置引用用它
 * @param name 展示名
 * @param modelId 真实模型名，例如 `deepseek-chat`
 * @param maxTokens 单次输出上限，null 表示不显式限制（交给服务端默认）
 * @param temperature 采样温度，null 用服务端默认
 * @param supportsReasoning 该模型是否输出思维链（决定是否要剥 think 块、是否压 maxTokens）
 * @param contextWindow 上下文窗口（字符估算法用），null 用全局默认
 */
data class AiModelConfig(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String = "",
    @SerializedName("modelId") val modelId: String = "",
    @SerializedName("maxTokens") val maxTokens: Int? = null,
    @SerializedName("temperature") val temperature: Float? = null,
    @SerializedName("supportsReasoning") val supportsReasoning: Boolean = false,
    @SerializedName("contextWindow") val contextWindow: Int? = null,
) {
    val displayName: String get() = name.ifBlank { modelId }
    val isUsable: Boolean get() = modelId.isNotBlank()
}

/**
 * 某项 AI 功能选定的供应商/模型。
 *
 * 用「引用」而不是把配置复制一份：用户在设置里改模型名，所有引用处自动跟着变。
 */
data class AiModelRef(
    @SerializedName("providerId") val providerId: String = "",
    @SerializedName("modelId") val modelId: String = "",
) {
    val isConfigured: Boolean get() = providerId.isNotBlank() && modelId.isNotBlank()

    companion object {
        val NONE = AiModelRef()
    }
}
