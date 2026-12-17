package io.legado.app.ui.config.ai

import io.legado.app.domain.model.AiConfigModel
import io.legado.app.domain.model.AiConfigProvider
import io.legado.app.help.ai.AiApiProtocol
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 校验只返回类型，不携带用户输入，避免把密钥、请求头或代理查询参数放进错误信息。 */
internal enum class AiFormError {
    NAME_REQUIRED, MODEL_ID_REQUIRED, ENDPOINT_INVALID, API_KEY_INVALID,
    HEADERS_INVALID, POSITIVE_INTEGER, TIMEOUT_RANGE, TEMPERATURE_RANGE, OUTPUT_EXCEEDS_CONTEXT,
}

internal data class AiProviderValidation(
    val name: AiFormError? = null,
    val baseUrl: AiFormError? = null,
    val apiKey: AiFormError? = null,
    val headers: AiFormError? = null,
    val timeoutSeconds: AiFormError? = null,
) {
    val isValid: Boolean get() = listOf(name, baseUrl, apiKey, headers, timeoutSeconds).all { it == null }
}

internal data class AiModelValidation(
    val modelId: AiFormError? = null,
    val maxTokens: AiFormError? = null,
    val temperature: AiFormError? = null,
    val contextWindow: AiFormError? = null,
) {
    val isValid: Boolean get() = listOf(modelId, maxTokens, temperature, contextWindow).all { it == null }
}

/**
 * 供应商编辑草稿保留原始文本，协议改变只改变协议字段。保存沿用原配置的 copy，
 * 不重建实体，避免丢失模型、稳定标识和新增传输选项。此层无平台依赖或 IO。
 */
internal data class AiProviderDraft(
    val base: AiConfigProvider,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val headers: String,
    val protocol: AiApiProtocol,
    val timeoutSeconds: String,
) {
    fun validate(): AiProviderValidation {
        val url = baseUrl.trim().toHttpUrlOrNull()
        return AiProviderValidation(
            name = AiFormError.NAME_REQUIRED.takeIf { name.isBlank() },
            baseUrl = AiFormError.ENDPOINT_INVALID.takeIf {
                url == null || url.username.isNotEmpty() || url.password.isNotEmpty()
            },
            apiKey = AiFormError.API_KEY_INVALID.takeUnless { validKey(apiKey) },
            headers = AiFormError.HEADERS_INVALID.takeUnless { validHeaders(headers) },
            timeoutSeconds = positiveIntegerError(timeoutSeconds) ?: AiFormError.TIMEOUT_RANGE.takeIf {
                (timeoutSeconds.trim().toIntOrNull() ?: 120) > 3600
            },
        )
    }

    /** 非空的无效文本永不转为 null；调用者必须留在表单内修正。 */
    fun toConfig(): AiConfigProvider? {
        if (!validate().isValid) return null
        return base.copy(
            name = name.trim(),
            baseUrl = baseUrl.trim(),
            apiKey = apiKey.trim(),
            headers = headers.trim(),
            apiType = protocol.id,
            requestTimeoutSeconds = timeoutSeconds.trim().toIntOrNull(),
        )
    }

    companion object {
        fun from(provider: AiConfigProvider) = AiProviderDraft(
            base = provider, name = provider.name, baseUrl = provider.baseUrl,
            apiKey = provider.apiKey, headers = provider.headers, protocol = provider.protocol,
            timeoutSeconds = provider.requestTimeoutSeconds?.toString().orEmpty(),
        )
    }
}

/** 模型参数按原始文本校验，不通过过滤字符把负数、小数或溢出改写成别的配置。 */
internal data class AiModelDraft(
    val base: AiConfigModel,
    val modelId: String,
    val name: String,
    val maxTokens: String,
    val temperature: String,
    val contextWindow: String,
    val supportsReasoning: Boolean,
    val streaming: Boolean,
    val protocol: AiApiProtocol = AiApiProtocol.OPENAI,
) {
    fun validate(): AiModelValidation {
        val outputError = positiveIntegerError(maxTokens)
        val windowError = positiveIntegerError(contextWindow)
        val sampling = temperature.trim()
        val value = sampling.toFloatOrNull()
        val temperatureError = AiFormError.TEMPERATURE_RANGE.takeIf {
            sampling.isNotEmpty() && (value == null || !value.isFinite() || value !in 0f..(if (protocol == AiApiProtocol.ANTHROPIC) 1f else 2f))
        }
        // 与现有对话预算的默认值一致，窗口需留出协议开销和至少一个输入 token。
        // 转 Long 后相减，避免 Int.MAX_VALUE 一类输入在关系校验时溢出。
        val window = contextWindow.trim().toIntOrNull() ?: DEFAULT_CONTEXT_WINDOW
        val output = maxTokens.trim().toIntOrNull() ?: DEFAULT_OUTPUT_TOKENS
        val overhead = (window / 20).coerceIn(32, 256)
        val budgetError = AiFormError.OUTPUT_EXCEEDS_CONTEXT.takeIf {
            outputError == null && windowError == null && window.toLong() - output - overhead <= 0
        }
        return AiModelValidation(
            modelId = AiFormError.MODEL_ID_REQUIRED.takeIf { modelId.isBlank() },
            maxTokens = outputError ?: budgetError,
            temperature = temperatureError,
            contextWindow = windowError ?: budgetError,
        )
    }

    fun toConfig(): AiConfigModel? {
        if (!validate().isValid) return null
        return base.copy(
            modelId = modelId.trim(), name = name.trim(),
            maxTokens = maxTokens.trim().toIntOrNull(),
            temperature = temperature.trim().toFloatOrNull(),
            contextWindow = contextWindow.trim().toIntOrNull(),
            supportsReasoning = supportsReasoning,
            // 旧 JSON 的 null 等同开启；改其他字段时仍保留其原始表示。
            streaming = if (streaming == base.usesStreaming) base.streaming else streaming,
        )
    }

    companion object {
        // 外部契约：ChatContextBuilder 的默认窗口/输出及预留规则改变时同步这里。
        const val DEFAULT_CONTEXT_WINDOW = 16_384
        const val DEFAULT_OUTPUT_TOKENS = 2048
        fun from(model: AiConfigModel, protocol: AiApiProtocol = AiApiProtocol.OPENAI) = AiModelDraft(
            base = model, modelId = model.modelId, name = model.name,
            maxTokens = model.maxTokens?.toString().orEmpty(),
            temperature = model.temperature?.toString().orEmpty(),
            contextWindow = model.contextWindow?.toString().orEmpty(),
            supportsReasoning = model.supportsReasoning, streaming = model.usesStreaming, protocol = protocol,
        )
    }
}

/** 默认地址仅作提示，不能在协议切换时覆盖用户填写的代理地址。 */
internal fun AiApiProtocol.defaultEndpointHint(): String = when (this) {
    AiApiProtocol.OPENAI -> "https://api.openai.com/v1"
    AiApiProtocol.ANTHROPIC -> "https://api.anthropic.com/v1"
    AiApiProtocol.GEMINI -> "https://generativelanguage.googleapis.com/v1beta"
}

private fun positiveIntegerError(input: String): AiFormError? {
    val text = input.trim()
    return AiFormError.POSITIVE_INTEGER.takeIf { text.isNotEmpty() && (text.toIntOrNull() ?: 0) <= 0 }
}

private fun validKey(input: String): Boolean = try {
    // 空密钥合法：本地模型和有自定义认证头的网关均可能不需要它。
    Headers.Builder().set("Authorization", "Bearer ${input.trim()}")
    true
} catch (_: IllegalArgumentException) {
    false
}

private fun validHeaders(input: String): Boolean {
    return try {
        val builder = Headers.Builder()
        input.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isNotEmpty() && !line.startsWith("#")) {
                val colon = line.indexOf(':')
                if (colon <= 0) return false
                builder.set(line.substring(0, colon).trim(), line.substring(colon + 1).trim())
            }
        }
        true
    } catch (_: IllegalArgumentException) {
        false
    }
}
