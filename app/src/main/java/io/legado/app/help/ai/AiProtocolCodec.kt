package io.legado.app.help.ai

import io.legado.app.R
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiProviderConfig
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import splitties.init.appCtx

/**
 * 协议端点映射。只改路径和本协议参数，保留网关前缀及用户查询参数。
 * Gemini 的旧 key 查询参数移除，认证统一走 header，避免密钥进入 URL 记录。
 */
internal object AiProtocolCodec {
    /** 按线缆协议编码；native system 提示不混入普通历史角色。 */
    fun payload(
        protocol: AiApiProtocol,
        model: AiModelConfig,
        messages: List<AiMessage>,
        maxTokens: Int?,
        temperature: Float?,
        streaming: Boolean,
    ): JSONObject {
        if (messages.isEmpty()) throw AiChatException(appCtx.getString(R.string.ai_request_messages_empty))
        if (!model.isUsable) throw AiChatException(appCtx.getString(R.string.ai_request_model_missing))
        val tokens = maxTokens ?: model.maxTokens
        val sampling = temperature ?: model.temperature
        val temperatureLimit = if (protocol == AiApiProtocol.ANTHROPIC) 1f else 2f
        if ((tokens != null && tokens <= 0) ||
            (sampling != null && (!sampling.isFinite() || sampling !in 0f..temperatureLimit))
        ) throw AiChatException(appCtx.getString(R.string.ai_request_parameters_invalid))
        val history = JSONArray()
        val system = messages.filter { it.role == AiMessage.Role.SYSTEM }.joinToString("\n\n") { it.content }
        when (protocol) {
            AiApiProtocol.OPENAI -> {
                messages.forEach { history.put(JSONObject().put("role", it.role.wire).put("content", it.content)) }
                return JSONObject().put("model", model.modelId.trim()).put("messages", history)
                    .put("stream", streaming).apply {
                        tokens?.let { put("max_tokens", it) }
                        sampling?.let { put("temperature", it.toDouble()) }
                        if (streaming) put("stream_options", JSONObject().put("include_usage", true))
                    }
            }
            AiApiProtocol.ANTHROPIC -> {
                messages.filter { it.role != AiMessage.Role.SYSTEM }.forEach {
                    history.put(JSONObject().put("role", it.role.wire).put("content", it.content))
                }
                if (history.length() == 0) throw AiChatException(appCtx.getString(R.string.ai_request_messages_empty))
                return JSONObject().put("model", model.modelId.trim()).put("messages", history)
                    .put("max_tokens", tokens ?: 4096).put("stream", streaming).apply {
                        if (system.isNotBlank()) put("system", system)
                        sampling?.let { put("temperature", it.toDouble()) }
                    }
            }
            AiApiProtocol.GEMINI -> {
                messages.filter { it.role != AiMessage.Role.SYSTEM }.forEach {
                    history.put(JSONObject().put("role", if (it.role == AiMessage.Role.ASSISTANT) "model" else "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", it.content))))
                }
                if (history.length() == 0) throw AiChatException(appCtx.getString(R.string.ai_request_messages_empty))
                return JSONObject().put("contents", history).apply {
                    if (system.isNotBlank()) put("systemInstruction", JSONObject()
                        .put("parts", JSONArray().put(JSONObject().put("text", system))))
                    val config = JSONObject()
                    tokens?.let { config.put("maxOutputTokens", it) }
                    sampling?.let { config.put("temperature", it.toDouble()) }
                    if (config.length() > 0) put("generationConfig", config)
                }
            }
        }
    }

    /** 非流式输出同样必须具有成功终止原因；截断内容不得供净化/角色分配持久化。 */
    fun result(protocol: AiApiProtocol, body: String, fallbackModel: String): AiResult {
        val json = json(body)
        checkError(json)
        val usage: JSONObject?
        val text: String
        val model: String
        when (protocol) {
            AiApiProtocol.OPENAI -> {
                val choice = json.optJSONArray("choices")?.optJSONObject(0) ?: invalid()
                checkFinish(protocol, choice.opt("finish_reason") as? String)
                text = openAiText(choice.optJSONObject("message") ?: invalid(), "content")
                usage = json.optJSONObject("usage")
                model = json.opt("model") as? String ?: fallbackModel
            }
            AiApiProtocol.ANTHROPIC -> {
                checkFinish(protocol, json.opt("stop_reason") as? String)
                text = anthropicText(json.optJSONArray("content") ?: invalid())
                usage = json.optJSONObject("usage")
                model = json.opt("model") as? String ?: fallbackModel
            }
            AiApiProtocol.GEMINI -> {
                checkGeminiBlock(json)
                val candidate = json.optJSONArray("candidates")?.optJSONObject(0) ?: invalid()
                checkFinish(protocol, candidate.opt("finishReason") as? String)
                text = geminiText(candidate)
                usage = json.optJSONObject("usageMetadata")
                model = json.opt("modelVersion") as? String ?: fallbackModel
            }
        }
        return cleanedResult(text, model, tokenUsage(protocol, usage))
    }

    fun json(body: String): JSONObject = try {
        JSONObject(body.trim().removePrefix("\uFEFF"))
    } catch (_: Exception) {
        invalid()
    }

    fun checkError(json: JSONObject) {
        if (json.has("error") && !json.isNull("error")) throw AiProtocolException(AiResponseFailure.SERVICE)
    }

    fun checkGeminiBlock(json: JSONObject) {
        if (!json.optJSONObject("promptFeedback")?.optString("blockReason").isNullOrBlank()) {
            throw AiProtocolException(AiResponseFailure.SERVICE)
        }
    }

    /** 仅接受当前文本接口能完整消费的自然终止，工具/拒绝/长度上限均失败。 */
    fun checkFinish(protocol: AiApiProtocol, reason: String?) {
        if (reason.isNullOrBlank()) throw AiProtocolException(AiResponseFailure.INCOMPLETE)
        val accepted = when (protocol) {
            AiApiProtocol.OPENAI -> reason == "stop"
            AiApiProtocol.ANTHROPIC -> reason == "end_turn" || reason == "stop_sequence"
            AiApiProtocol.GEMINI -> reason == "STOP"
        }
        if (accepted) return
        if (reason in setOf("length", "max_tokens", "MAX_TOKENS", "model_context_window_exceeded")) {
            throw AiProtocolException(AiResponseFailure.TRUNCATED)
        }
        throw AiProtocolException(AiResponseFailure.UNSUPPORTED)
    }

    fun openAiText(message: JSONObject, field: String): String = when (val value = message.opt(field)) {
        is String -> value
        is JSONArray -> buildString {
            for (index in 0 until value.length()) {
                val part = value.optJSONObject(index) ?: invalid()
                if (part.optString("type") == "text") append(part.opt("text") as? String ?: "")
            }
        }
        null, JSONObject.NULL -> ""
        else -> invalid()
    }

    private fun anthropicText(content: JSONArray): String = buildString {
        for (index in 0 until content.length()) {
            val part = content.optJSONObject(index) ?: invalid()
            if (part.optString("type") == "text") append(part.opt("text") as? String ?: "")
        }
    }

    fun geminiText(candidate: JSONObject): String = buildString {
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: return@buildString
        for (index in 0 until parts.length()) {
            val part = parts.optJSONObject(index) ?: invalid()
            if (!part.optBoolean("thought", false)) append(part.opt("text") as? String ?: "")
        }
    }

    fun tokenUsage(protocol: AiApiProtocol, usage: JSONObject?): Pair<Int, Int> {
        fun number(key: String): Int = usage?.optLong(key, 0L)?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 0
        return when (protocol) {
            AiApiProtocol.OPENAI -> number("prompt_tokens") to number("completion_tokens")
            AiApiProtocol.ANTHROPIC -> {
                val input = number("input_tokens").toLong() + number("cache_read_input_tokens") + number("cache_creation_input_tokens")
                input.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() to number("output_tokens")
            }
            AiApiProtocol.GEMINI -> number("promptTokenCount") to number("candidatesTokenCount")
        }
    }

    fun cleanedResult(text: String, model: String, usage: Pair<Int, Int>): AiResult {
        val cleaned = AiChatService.stripReasoningBlocks(text).trim()
        if (cleaned.isEmpty()) throw AiProtocolException(AiResponseFailure.EMPTY)
        return AiResult(cleaned, model, usage.first, usage.second)
    }

    private fun invalid(): Nothing = throw AiProtocolException(AiResponseFailure.INVALID)

    fun generationUrl(provider: AiProviderConfig, model: String, streaming: Boolean): String =
        when (provider.protocol) {
            AiApiProtocol.OPENAI -> openAiUrl(provider.baseUrl, "/chat/completions")
            AiApiProtocol.ANTHROPIC -> nativeRoot(provider.baseUrl, "/v1", "/messages")
                .addPathSegment("messages").build().toString()
            AiApiProtocol.GEMINI -> {
                val id = model.trim().removePrefix("models/")
                if (id.isBlank() || id.contains('/') || id.contains(':') || id.any { it.isISOControl() }) {
                    throw AiChatException(appCtx.getString(R.string.ai_request_model_missing))
                }
                nativeRoot(provider.baseUrl, "/v1beta", "/models")
                    .addPathSegment("models")
                    .addPathSegment(id + if (streaming) ":streamGenerateContent" else ":generateContent")
                    .removeAllQueryParameters("key")
                    .removeAllQueryParameters("alt")
                    .apply { if (streaming) addQueryParameter("alt", "sse") }
                    .build().toString()
            }
        }

    fun modelsUrl(provider: AiProviderConfig): String = when (provider.protocol) {
        AiApiProtocol.OPENAI -> openAiUrl(provider.baseUrl, "/models")
        AiApiProtocol.ANTHROPIC -> nativeRoot(provider.baseUrl, "/v1", "/messages")
            .addPathSegment("models").build().toString()
        AiApiProtocol.GEMINI -> nativeRoot(provider.baseUrl, "/v1beta", "/models")
            .addPathSegment("models").removeAllQueryParameters("key")
            .removeAllQueryParameters("alt").build().toString()
    }

    /** 兼容旧 URL：不自动插入 v1，完整聊天或模型路径可相互转换。 */
    fun openAiUrl(baseUrl: String, path: String): String {
        val parsed = parse(baseUrl)
        val original = parsed.encodedPath.trimEnd('/')
        val prefix = when {
            original.endsWith("/chat/completions") -> original.removeSuffix("/chat/completions")
            original.endsWith("/models") -> original.removeSuffix("/models")
            else -> original
        }
        return parsed.newBuilder().encodedPath(prefix + path).fragment(null).build().toString()
    }

    private fun nativeRoot(baseUrl: String, version: String, endpoint: String): HttpUrl.Builder {
        val parsed = parse(baseUrl)
        var prefix = parsed.encodedPath.trimEnd('/')
        if (endpoint == "/models") {
            val modelPath = prefix.lastIndexOf("/models/")
            if (modelPath >= 0) prefix = prefix.substring(0, modelPath)
        }
        prefix = prefix.removeSuffix(endpoint).removeSuffix("/models")
        if (prefix.isEmpty()) prefix = version
        return parsed.newBuilder().encodedPath(prefix).fragment(null)
    }

    private fun parse(baseUrl: String): HttpUrl {
        val parsed = baseUrl.trim().toHttpUrlOrNull()
            ?: throw AiChatException(appCtx.getString(R.string.ai_endpoint_invalid))
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            throw AiChatException(appCtx.getString(R.string.ai_endpoint_invalid))
        }
        return parsed
    }
}
