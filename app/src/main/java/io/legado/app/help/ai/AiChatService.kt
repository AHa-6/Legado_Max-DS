package io.legado.app.help.ai

import io.legado.app.R
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.postJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import splitties.init.appCtx
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** AI 调用失败。诊断信息不得包含请求头、URL 查询参数或服务端原始响应。 */
class AiChatException(
    message: String,
    val debugLog: String = "",
    cause: Throwable? = null,
) : Exception(message, cause)

/** 一条对话消息。 */
data class AiMessage(val role: Role, val content: String) {
    enum class Role(val wire: String) {
        SYSTEM("system"), USER("user"), ASSISTANT("assistant"),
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
 * OpenAI 兼容的非流式文本生成与 JSON 传输。
 *
 * 对话、净化、分角色共享同一套地址和认证规则。调用方管理历史和模型引用；
 * 本层只发送请求和校验响应。取消覆盖建连到响应体读取完成的整个阶段。
 */
object AiChatService {
    private const val REQUEST_PATH = "/chat/completions"

    // 复用应用的传输配置，但不让 URL 记录器、调试抓包或书源 Cookie 截获 AI 凭据与正文。
    // 自定义认证头也可能含密钥，重定向必须交给用户修改端点，不能自动转发这些头。
    private val client by lazy {
        okHttpClient.newBuilder().apply {
            interceptors().clear()
            networkInterceptors().clear()
        }.cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /** 用功能绑定的稳定引用生成文本；配置错误和协议错误均转换成可展示的异常。 */
    suspend fun generateText(
        ref: AiModelRef,
        messages: List<AiMessage>,
        maxTokens: Int? = null,
        temperature: Float? = null,
    ): AiResult {
        val provider = AiConfigStore.provider(ref.providerId)
            ?: throw AiChatException(appCtx.getString(R.string.ai_request_provider_missing))
        val model = provider.model(ref.modelId)
            ?: throw AiChatException(appCtx.getString(R.string.ai_request_model_missing))
        return generateText(provider, model, messages, maxTokens, temperature)
    }

    suspend fun generateText(
        provider: AiProviderConfig,
        model: AiModelConfig,
        messages: List<AiMessage>,
        maxTokens: Int? = null,
        temperature: Float? = null,
    ): AiResult = withContext(Dispatchers.IO) {
        if (messages.isEmpty()) {
            throw AiChatException(appCtx.getString(R.string.ai_request_messages_empty))
        }
        if (!model.isUsable) {
            throw AiChatException(appCtx.getString(R.string.ai_request_model_missing))
        }
        val payload = buildPayload(model, messages, maxTokens, temperature)
        val body = requestJson(provider, REQUEST_PATH, payload.toString())
        currentCoroutineContext().ensureActive()
        parseResult(body, model.modelId)
    }

    /** 发一条短消息验证生成接口；与获取模型列表是两个独立操作。 */
    suspend fun testConnection(provider: AiProviderConfig, model: AiModelConfig): AiResult =
        generateText(
            provider, model,
            listOf(AiMessage(AiMessage.Role.USER, "hi")),
            maxTokens = 16,
        )

    /** 保留代理前缀和查询参数；支持 API 根路径、完整聊天端点或完整模型列表端点。 */
    internal fun buildUrl(baseUrl: String, path: String = REQUEST_PATH): String {
        val parsed = baseUrl.trim().toHttpUrlOrNull()
            ?: throw AiChatException(appCtx.getString(R.string.ai_endpoint_invalid))
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            throw AiChatException(appCtx.getString(R.string.ai_endpoint_invalid))
        }
        val original = parsed.encodedPath.trimEnd('/')
        val prefix = when {
            original.endsWith(REQUEST_PATH) -> original.removeSuffix(REQUEST_PATH)
            original.endsWith("/models") -> original.removeSuffix("/models")
            else -> original
        }
        return parsed.newBuilder().encodedPath(prefix + path).fragment(null).build().toString()
    }

    /** 自定义字段覆盖默认字段，字段名按 HTTP 规则忽略大小写；无密钥的本地服务也可用。 */
    internal fun buildHeaders(provider: AiProviderConfig): Map<String, String> {
        val builder = Headers.Builder()
            .set("Content-Type", "application/json; charset=UTF-8")
            .set("Accept", "application/json")
        try {
            if (provider.apiKey.isNotBlank()) {
                builder.set("Authorization", "Bearer ${provider.apiKey.trim()}")
            }
            provider.headers.lineSequence().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                val colon = trimmed.indexOf(':')
                if (colon <= 0) {
                    throw AiChatException(appCtx.getString(R.string.ai_request_headers_invalid))
                }
                builder.set(trimmed.substring(0, colon).trim(), trimmed.substring(colon + 1).trim())
            }
        } catch (_: IllegalArgumentException) {
            // OkHttp 的原始校验异常可能包含完整 header 值，不能保留为 cause。
            throw AiChatException(appCtx.getString(R.string.ai_request_headers_invalid))
        }
        val headers = builder.build()
        return headers.names().associateWith { headers[it].orEmpty() }
    }

    /**
     * 共享 JSON 请求。payload 为空时显式 GET，否则 POST。
     * 响应在回调内读完再恢复协程，使取消处理器在 body.string() 期间仍能取消 Call。
     */
    internal suspend fun requestJson(
        provider: AiProviderConfig,
        path: String,
        payload: String? = null,
    ): String = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val request = Request.Builder().url(buildUrl(provider.baseUrl, path)).apply {
            buildHeaders(provider).forEach { (key, value) -> header(key, value) }
            if (payload == null) get() else postJson(payload)
        }.build()
        val call = client.newCall(request)
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            AiChatException(appCtx.getString(R.string.ai_request_network_error))
                        )
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!continuation.isActive) return
                        try {
                            if (!it.isSuccessful) throw httpError(it.code)
                            val body = it.body.string()
                            if (continuation.isActive) continuation.resume(body)
                        } catch (e: Exception) {
                            if (continuation.isActive) {
                                // 不把网络/解析异常原样带到上层日志，避免响应回显泄露凭据。
                                continuation.resumeWithException(
                                    e as? AiChatException ?: AiChatException(
                                        appCtx.getString(R.string.ai_request_network_error)
                                    )
                                )
                            }
                        }
                    }
                }
            })
        }
    }

    private fun httpError(code: Int): AiChatException {
        val hint = when (code) {
            401, 403 -> R.string.ai_models_auth_hint
            404, 405 -> R.string.ai_request_endpoint_hint
            429 -> R.string.ai_request_rate_limit_hint
            in 300..399 -> R.string.ai_request_redirect_hint
            else -> R.string.ai_request_retry_hint
        }
        return AiChatException(
            appCtx.getString(R.string.ai_request_http_error, code, appCtx.getString(hint)),
            debugLog = "HTTP $code",
        )
    }

    private fun buildPayload(
        model: AiModelConfig,
        messages: List<AiMessage>,
        maxTokens: Int?,
        temperature: Float?,
    ): JSONObject {
        val array = JSONArray()
        messages.forEach { message ->
            array.put(JSONObject().put("role", message.role.wire).put("content", message.content))
        }
        val payload = JSONObject().put("model", model.modelId.trim())
            .put("messages", array).put("stream", false)
        val tokens = maxTokens ?: model.maxTokens
        val sampling = temperature ?: model.temperature
        if ((tokens != null && tokens <= 0) ||
            (sampling != null && (!sampling.isFinite() || sampling !in 0f..2f))
        ) {
            throw AiChatException(appCtx.getString(R.string.ai_request_parameters_invalid))
        }
        tokens?.let { payload.put("max_tokens", it) }
        sampling?.let { payload.put("temperature", it.toDouble()) }
        return payload
    }

    private fun parseResult(body: String, fallbackModel: String): AiResult {
        val json = try {
            JSONObject(body)
        } catch (_: Exception) {
            throw AiChatException(appCtx.getString(R.string.ai_request_invalid_response))
        }
        if (json.has("error") && !json.isNull("error")) {
            throw AiChatException(appCtx.getString(R.string.ai_request_error_response))
        }
        val message = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: throw AiChatException(appCtx.getString(R.string.ai_request_invalid_response))
        val content = when (val value = message.opt("content")) {
            is String -> value
            is JSONArray -> buildString {
                for (i in 0 until value.length()) {
                    val part = value.optJSONObject(i) ?: continue
                    if (part.optString("type") == "text") {
                        append(part.opt("text") as? String ?: "")
                    }
                }
            }
            else -> ""
        }
        val cleaned = stripReasoningBlocks(content).trim()
        if (cleaned.isEmpty()) {
            throw AiChatException(appCtx.getString(R.string.ai_request_empty_content))
        }
        val usage = json.optJSONObject("usage")
        return AiResult(
            cleaned,
            (json.opt("model") as? String)?.takeIf(String::isNotBlank) ?: fallbackModel,
            usage?.optInt("prompt_tokens") ?: 0,
            usage?.optInt("completion_tokens") ?: 0,
        )
    }

    /** 剥掉思维链标签及包住正文的代码栅栏，避免把推理内容当作正文或朗读文本。 */
    fun stripReasoningBlocks(text: String): String {
        if (text.isEmpty()) return text
        var output = text
        for (tag in REASONING_TAGS) {
            output = output.replace(Regex("<$tag>[\\s\\S]*?</$tag>", RegexOption.IGNORE_CASE), "")
        }
        for (tag in REASONING_TAGS) {
            output = output.replace(Regex("<$tag>[\\s\\S]*$", RegexOption.IGNORE_CASE), "")
        }
        val trimmed = output.trim()
        if (trimmed.startsWith("```") && trimmed.endsWith("```") && trimmed.length > 6) {
            output = trimmed.lines().drop(1).dropLastWhile { it.trim() == "```" }.joinToString("\n")
        }
        return output
    }

    private val REASONING_TAGS = listOf("think", "thinking", "analysis", "reasoning")
}
