package io.legado.app.domain.model

import androidx.compose.runtime.Immutable
import io.legado.app.help.ai.AiApiProtocol

/** 配置页的编辑值；密钥仅保留在设置流程内，不复用存储 Entity 或执行 IO。 */
@Immutable
internal data class AiConfigProvider(
    val id: String,
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val headers: String = "",
    val models: List<AiConfigModel> = emptyList(),
    val apiType: String = "openai",
    val requestTimeoutSeconds: Int? = 120,
) {
    val displayName: String get() = name.ifBlank { baseUrl }
    val protocol: AiApiProtocol get() = AiApiProtocol.fromId(apiType)
    fun model(id: String?): AiConfigModel? = models.firstOrNull { it.id == id }
}

@Immutable
internal data class AiConfigModel(
    val id: String,
    val name: String = "",
    val modelId: String = "",
    val maxTokens: Int? = null,
    val temperature: Float? = null,
    val supportsReasoning: Boolean = false,
    val contextWindow: Int? = null,
    val streaming: Boolean? = true,
) {
    val displayName: String get() = name.ifBlank { modelId }
    val usesStreaming: Boolean get() = streaming != false
}

@Immutable
internal data class AiConfigModelRef(val providerId: String = "", val modelId: String = "") {
    companion object { val NONE = AiConfigModelRef() }
}

internal enum class AiFeatureBinding { CHAT, PURIFY, CASTING }
internal data class AiConfigSnapshot(
    val providers: List<AiConfigProvider> = emptyList(),
    val chat: AiConfigModelRef = AiConfigModelRef.NONE,
    val purify: AiConfigModelRef = AiConfigModelRef.NONE,
    val casting: AiConfigModelRef = AiConfigModelRef.NONE,
)
