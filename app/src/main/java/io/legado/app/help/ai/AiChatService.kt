package io.legado.app.help.ai

import io.legado.app.R
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/** AI 调用失败；诊断信息不得包含请求头、URL 查询、请求正文或原始响应。 */
open class AiChatException(
    message: String,
    val debugLog: String = "",
    cause: Throwable? = null,
) : Exception(message, cause)

/** 一条调用方管理的消息；历史裁剪与上下文选择在本层之外完成。 */
data class AiMessage(val role: Role, val content: String) {
    enum class Role(val wire: String) {
        SYSTEM("system"), USER("user"), ASSISTANT("assistant"),
    }
}

/** 仅在完整成功终止后返回的正文和服务端 token 统计。 */
data class AiResult(
    val content: String,
    val model: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
)

/** Delta 是安全的新增正文，Complete 只在协议成功结束时携带完整清理结果。 */
sealed interface AiGenerationEvent {
    data class Delta(val content: String) : AiGenerationEvent
    data class Complete(val result: AiResult) : AiGenerationEvent
}

/**
 * 三协议文本生成入口。协议编解码与网络隔离分别收敛到专属组件。
 * generateText 始终执行一次非流式请求，避免改变净化/角色分析的原有调用契约。
 * 错误/长度上限不返回部分结果，不自动重试任何生成请求。
 */
object AiChatService {
    private const val REQUEST_PATH = "/chat/completions"
    private const val MAX_JSON_BYTES = 16L * 1024 * 1024

    /** 用原有功能绑定引用生成完整文本；调用方负责保存模型引用。 */
    suspend fun generateText(
        ref: AiModelRef,
        messages: List<AiMessage>,
        maxTokens: Int? = null,
        temperature: Float? = null,
    ): AiResult {
        val (provider, model) = resolve(ref)
        return generateText(provider, model, messages, maxTokens, temperature)
    }

    suspend fun generateText(
        provider: AiProviderConfig,
        model: AiModelConfig,
        messages: List<AiMessage>,
        maxTokens: Int? = null,
        temperature: Float? = null,
    ): AiResult = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val payload = AiProtocolCodec.payload(provider.protocol, model, messages, maxTokens, temperature, false)
        val url = AiProtocolCodec.generationUrl(provider, model.modelId, false)
        val body = requestJsonAt(provider, url, payload.toString())
        currentCoroutineContext().ensureActive()
        AiProtocolCodec.result(provider.protocol, body, model.modelId)
    }

    /** 每次收集解析一次引用，不在创建 Flow 时发请求。 */
    fun streamText(
        ref: AiModelRef,
        messages: List<AiMessage>,
        maxTokens: Int? = null,
        temperature: Float? = null,
    ): Flow<AiGenerationEvent> = flow {
        val (provider, model) = resolve(ref)
        emitAll(streamText(provider, model, messages, maxTokens, temperature))
    }

    /**
     * 一次收集最多一条收费请求。禁用 streaming 的模型只交出 Complete；native 流错误
     * 不降级重发非流式请求。零缓冲使下游背压可取消，正文增量不会被 trySend 丢弃。
     */
    fun streamText(
        provider: AiProviderConfig,
        model: AiModelConfig,
        messages: List<AiMessage>,
        maxTokens: Int? = null,
        temperature: Float? = null,
    ): Flow<AiGenerationEvent> = flow {
        currentCoroutineContext().ensureActive()
        if (!model.usesStreaming) {
            emit(AiGenerationEvent.Complete(generateText(provider, model, messages, maxTokens, temperature)))
        } else {
            val payload = AiProtocolCodec.payload(provider.protocol, model, messages, maxTokens, temperature, true)
            val url = AiProtocolCodec.generationUrl(provider, model.modelId, true)
            val result = AiHttpTransport.read(provider, url, payload.toString(), streaming = true) { response ->
                val contentType = response.body.contentType()
                if (contentType == null || contentType.type != "text" || contentType.subtype != "event-stream") {
                    throw AiProtocolException(AiResponseFailure.INVALID)
                }
                AiStreamReader.read(provider.protocol, model.modelId, response.body.source()) { delta ->
                    emit(AiGenerationEvent.Delta(delta))
                }
            }
            currentCoroutineContext().ensureActive()
            emit(AiGenerationEvent.Complete(result))
        }
    }.flowOn(Dispatchers.IO).buffer(0)

    /** 独立生成测试沿用模型的输出预算，避免推理模型被人为的极短预算误判。 */
    suspend fun testConnection(provider: AiProviderConfig, model: AiModelConfig): AiResult =
        generateText(provider, model,
            listOf(AiMessage(AiMessage.Role.USER, "Reply only with OK.")),
            maxTokens = model.maxTokens?.takeIf { it > 0 } ?: 2048)

    private fun resolve(ref: AiModelRef): Pair<AiProviderConfig, AiModelConfig> {
        val provider = AiConfigStore.provider(ref.providerId)
            ?: throw AiChatException(appCtx.getString(R.string.ai_request_provider_missing))
        val model = provider.model(ref.modelId)
            ?: throw AiChatException(appCtx.getString(R.string.ai_request_model_missing))
        return provider to model
    }

    /** 保持旧 OpenAI 前缀/完整端点/查询转换行为。 */
    internal fun buildUrl(baseUrl: String, path: String = REQUEST_PATH): String =
        AiProtocolCodec.openAiUrl(baseUrl, path)

    internal fun buildHeaders(provider: AiProviderConfig): Map<String, String> = AiHttpTransport.headers(provider)

    internal suspend fun requestJson(provider: AiProviderConfig, path: String, payload: String? = null): String =
        requestJsonAt(provider, buildUrl(provider.baseUrl, path), payload)

    /** 响应读取与取消处于同一受保护作用域；限制意外巨型 JSON。 */
    internal suspend fun requestJsonAt(provider: AiProviderConfig, url: String, payload: String? = null): String =
        AiHttpTransport.read(provider, url, payload) { response ->
            val source = response.body.source()
            val buffer = okio.Buffer()
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = source.read(buffer, 8192)
                if (count == -1L) break
                if (buffer.size > MAX_JSON_BYTES) throw AiProtocolException(AiResponseFailure.TOO_LARGE)
            }
            buffer.readUtf8()
        }

    /** 保持旧净化接口：移除 think 类块和包裹正文的代码栅栏。 */
    fun stripReasoningBlocks(text: String): String {
        if (text.isEmpty()) return text
        val filter = AiIncrementalTextFilter()
        var output = filter.push(text) + filter.finish()
        val trimmed = output.trim()
        if (trimmed.startsWith("```") && trimmed.endsWith("```") && trimmed.length > 6) {
            output = trimmed.lines().drop(1).dropLastWhile { it.trim() == "```" }.joinToString("\n")
        }
        return output
    }

}