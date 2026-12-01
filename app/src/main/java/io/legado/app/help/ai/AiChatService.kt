package io.legado.app.help.ai

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.postJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** AI 调用失败。message 直接面向用户，debugLog 面向排查。 */
class AiChatException(
    message: String,
    val debugLog: String = "",
    cause: Throwable? = null,
) : Exception(message, cause)

/** 一条对话消息。 */
data class AiMessage(
    val role: Role,
    val content: String,
) {
    enum class Role(val wire: String) {
        SYSTEM("system"),
        USER("user"),
        ASSISTANT("assistant"),
    }
}

/** 一次生成的结果。 */
data class AiResult(
    val content: String,
    val model: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
)

/**
 * AI 文本生成服务。
 *
 * 只做一件事：把「供应商 + 模型 + 消息」发出去，把文本拿回来。
 * 不缓存、不管对话历史、不管上下文裁剪——那些是调用方（净化 / 分角色）的职责，
 * 免得这一层变成第二套真相。
 *
 * 协议：OpenAI 兼容 `POST {baseUrl}/chat/completions`，非流式。
 * 净化与分角色都是「一次要一句完整的话」，流式的增量拼接没有收益，
 * 却要额外处理 SSE 粘包与半截 UTF-8。需要流式的场景（如 AI 对话）
 * 另行实现，不把两种模式混在一个函数里。
 */
object AiChatService {

    private const val REQUEST_PATH = "/chat/completions"

    /**
     * 用指定模型引用生成文本。
     *
     * @throws AiChatException 未配置、网络失败、服务端报错、返回体不可解析时抛出；
     *         message 可直接展示给用户
     */
    suspend fun generateText(
        ref: AiModelRef,
        messages: List<AiMessage>,
        maxTokens: Int? = null,
        temperature: Float? = null,
    ): AiResult {
        val provider = AiConfigStore.provider(ref.providerId)
            ?: throw AiChatException("未配置 AI 供应商，请先到「设置 → AI」里添加")
        val model = provider.model(ref.modelId)
            ?: throw AiChatException("未选择 AI 模型，请先到「设置 → AI」里指定")
        return generateText(provider, model, messages, maxTokens, temperature)
    }

    suspend fun generateText(
        provider: AiProviderConfig,
        model: AiModelConfig,
        messages: List<AiMessage>,
        maxTokens: Int? = null,
        temperature: Float? = null,
    ): AiResult = withContext(Dispatchers.IO) {
        if (messages.isEmpty()) throw AiChatException("消息列表为空")
        if (provider.baseUrl.isBlank()) {
            throw AiChatException("供应商「${provider.displayName}」未填写接口地址")
        }
        if (model.modelId.isBlank()) {
            throw AiChatException("供应商「${provider.displayName}」下没有可用的模型名")
        }

        val url = buildUrl(provider.baseUrl)
        val payload = buildPayload(model, messages, maxTokens, temperature)

        val response = try {
            okHttpClient.newCallResponse {
                url(url)
                addHeaders(buildHeaders(provider))
                postJson(payload.toString())
            }
        } catch (e: IOException) {
            AppLog.put("AI 请求网络错误\n${e.localizedMessage}", e)
            throw AiChatException(
                message = "网络请求失败：${e.localizedMessage ?: "请求超时"}",
                cause = e
            )
        }

        val body = response.body.string()
        if (!response.isSuccessful) {
            val reason = response.message.ifBlank { "HTTP ${response.code}" }
            val detail = extractErrorMessage(body)
            AppLog.put("AI 请求失败 code=${response.code} body=$body")
            throw AiChatException(
                message = buildString {
                    append("AI 服务返回错误（$reason）")
                    if (detail.isNotBlank()) append("：$detail")
                },
                debugLog = "url=$url\ncode=${response.code}\nbody=${body.take(2000)}"
            )
        }

        parseResult(body, model.modelId)
    }

    /**
     * 连通性测试：发一条极短消息，只关心能不能通。
     * 设置页的「测试」按钮用它，错误原样冒泡给 UI 展示。
     */
    suspend fun testConnection(
        provider: AiProviderConfig,
        model: AiModelConfig,
    ): AiResult {
        return generateText(
            provider = provider,
            model = model,
            messages = listOf(AiMessage(AiMessage.Role.USER, "hi")),
            maxTokens = 16,
        )
    }

    /** 把 baseUrl 补成完整的 chat/completions 地址，容忍带不带尾斜杠。 */
    private fun buildUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.endsWith(REQUEST_PATH)) return trimmed
        return trimmed + REQUEST_PATH
    }

    private fun buildHeaders(provider: AiProviderConfig): Map<String, String> {
        val headers = mutableMapOf(
            "Content-Type" to "application/json; charset=UTF-8",
            "Accept" to "application/json",
        )
        if (provider.apiKey.isNotBlank()) {
            headers["Authorization"] = "Bearer ${provider.apiKey.trim()}"
        }
        provider.headers.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val index = trimmed.indexOf(':')
            if (index <= 0) return@forEach
            val key = trimmed.substring(0, index).trim()
            val value = trimmed.substring(index + 1).trim()
            if (key.isNotEmpty()) headers[key] = value
        }
        return headers
    }

    private fun buildPayload(
        model: AiModelConfig,
        messages: List<AiMessage>,
        maxTokens: Int?,
        temperature: Float?,
    ): JSONObject {
        val array = JSONArray()
        messages.forEach { message ->
            array.put(
                JSONObject().apply {
                    put("role", message.role.wire)
                    put("content", message.content)
                }
            )
        }
        val payload = JSONObject().apply {
            put("model", model.modelId)
            put("messages", array)
            put("stream", false)
        }
        val resolvedMaxTokens = maxTokens ?: model.maxTokens
        if (resolvedMaxTokens != null && resolvedMaxTokens > 0) {
            payload.put("max_tokens", resolvedMaxTokens)
        }
        val resolvedTemperature = temperature ?: model.temperature
        if (resolvedTemperature != null) {
            payload.put("temperature", resolvedTemperature.toDouble())
        }
        return payload
    }

    private fun parseResult(body: String, fallbackModel: String): AiResult {
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            // 少数网关在出错时返回纯文本而不是 JSON
            throw AiChatException(
                message = "AI 返回内容无法解析：${body.take(200)}",
                debugLog = body.take(2000),
                cause = e
            )
        }

        // 有些兼容实现把错误塞在 200 响应体里
        json.optJSONObject("error")?.let { error ->
            throw AiChatException(
                message = "AI 服务报错：${error.optString("message").ifBlank { error.toString() }}",
                debugLog = body.take(2000)
            )
        }

        val choices = json.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            throw AiChatException(
                message = "AI 未返回任何内容",
                debugLog = body.take(2000)
            )
        }
        val message = choices.getJSONObject(0).optJSONObject("message")
        val content = message?.optString("content").orEmpty()
        // 推理模型的思考块不属于正文，剥掉再返回；调用方拿到的一定是可直接用的文本
        val cleaned = stripReasoningBlocks(content).trim()
        if (cleaned.isEmpty()) {
            throw AiChatException(
                message = "AI 返回了空内容（可能是思维链耗尽或触发了内容过滤）",
                debugLog = body.take(2000)
            )
        }

        val usage = json.optJSONObject("usage")
        return AiResult(
            content = cleaned,
            model = json.optString("model").ifBlank { fallbackModel },
            inputTokens = usage?.optInt("prompt_tokens") ?: 0,
            outputTokens = usage?.optInt("completion_tokens") ?: 0,
        )
    }

    /**
     * 剥掉思维链标签。不同模型的写法不统一（`think`/`thinking`/`analysis`/`reasoning`），
     * 统一处理，避免这些标签混进朗读文本里被念出来。
     */
    fun stripReasoningBlocks(text: String): String {
        if (text.isEmpty()) return text
        var output = text
        for (tag in REASONING_TAGS) {
            output = output.replace(
                Regex("<$tag>[\\s\\S]*?</$tag>", RegexOption.IGNORE_CASE), ""
            )
        }
        // 未闭合的思考块：从标签起到结尾整段丢弃（模型被截断时常见）
        for (tag in REASONING_TAGS) {
            output = output.replace(
                Regex("<$tag>[\\s\\S]*$", RegexOption.IGNORE_CASE), ""
            )
        }
        // Markdown 代码栅栏：模型偶尔会把正文包一层
        val trimmed = output.trim()
        if (trimmed.startsWith("```") && trimmed.endsWith("```") && trimmed.length > 6) {
            output = trimmed.lines()
                .drop(1)
                .dropLastWhile { it.trim() == "```" }
                .joinToString("\n")
        }
        return output
    }

    private val REASONING_TAGS = listOf("think", "thinking", "analysis", "reasoning")

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return try {
            val json = JSONObject(body)
            val error = json.optJSONObject("error")
            when {
                error != null -> error.optString("message").ifBlank { error.toString() }
                else -> json.optString("message").ifBlank { body.take(200) }
            }
        } catch (e: Exception) {
            body.take(200)
        }
    }
}