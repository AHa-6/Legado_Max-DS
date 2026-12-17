package io.legado.app.help.ai

import io.legado.app.R
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.help.http.okHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.EventListener
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import splitties.init.appCtx
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * AI 专用 HTTP 边界：复用共享连接配置，隔离抓包、Cookie、缓存和自动转发。
 * 回调只交接响应，读取由调用协程执行；取消观察子任务覆盖阻塞读取与流式背压等待。
 * 服务端错误正文及网络异常 cause 永不进入可展示异常。
 */
internal object AiHttpTransport {
    private val isolatedClient by lazy { isolatedClient(okHttpClient) }

    internal fun isolatedClient(base: OkHttpClient): OkHttpClient = base.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
    }.cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .eventListener(EventListener.NONE)
        .build()

    internal fun clientFor(provider: AiProviderConfig, base: OkHttpClient = isolatedClient): OkHttpClient {
        val seconds = provider.effectiveTimeoutSeconds.toLong()
        return base.newBuilder().connectTimeout(seconds, TimeUnit.SECONDS)
            .readTimeout(seconds, TimeUnit.SECONDS).writeTimeout(seconds, TimeUnit.SECONDS)
            .callTimeout(seconds, TimeUnit.SECONDS).build()
    }

    /** 自定义头忽略字段名大小写覆盖默认认证；不保留可能包含值的校验异常。 */
    fun headers(provider: AiProviderConfig, streaming: Boolean = false): Map<String, String> {
        val builder = Headers.Builder().set("Content-Type", "application/json; charset=UTF-8")
            .set("Accept", if (streaming) "text/event-stream" else "application/json")
        try {
            val key = provider.apiKey.trim()
            when (provider.protocol) {
                AiApiProtocol.OPENAI -> if (key.isNotEmpty()) builder.set("Authorization", "Bearer $key")
                AiApiProtocol.ANTHROPIC -> {
                    builder.set("anthropic-version", "2023-06-01")
                    if (key.isNotEmpty()) builder.set("x-api-key", key)
                }
                AiApiProtocol.GEMINI -> if (key.isNotEmpty()) builder.set("x-goog-api-key", key)
            }
            provider.headers.lineSequence().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                val colon = trimmed.indexOf(':')
                if (colon <= 0) throw AiChatException(appCtx.getString(R.string.ai_request_headers_invalid))
                builder.set(trimmed.substring(0, colon).trim(), trimmed.substring(colon + 1).trim())
            }
        } catch (_: IllegalArgumentException) {
            throw AiChatException(appCtx.getString(R.string.ai_request_headers_invalid))
        }
        val result = builder.build()
        return result.names().associateWith { result[it].orEmpty() }
    }

    /** 生成体不可重放；OkHttp 的 503/421 follow-up 也必须停止。 */
    internal fun generationBody(payload: String): RequestBody {
        val delegate = payload.toRequestBody("application/json; charset=UTF-8".toMediaType())
        return object : RequestBody() {
            override fun contentType() = delegate.contentType()
            override fun contentLength() = delegate.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
        }
    }

    /** 读取函数不得把响应或其 source 带出作用域；返回前和取消时均会关闭。 */
    suspend fun <T> read(
        provider: AiProviderConfig,
        url: String,
        payload: String? = null,
        streaming: Boolean = false,
        consume: suspend (Response) -> T,
    ): T = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        try {
            val request = Request.Builder().url(url).apply {
                headers(provider, streaming).forEach { (key, value) -> header(key, value) }
                if (payload == null) get() else post(generationBody(payload))
            }.build()
            readCall(clientFor(provider).newCall(request), consume)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiChatException) {
            currentCoroutineContext().ensureActive()
            throw e
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            throw AiChatException(appCtx.getString(R.string.ai_request_network_error))
        }
    }

    internal suspend fun <T> readCall(call: Call, consume: suspend (Response) -> T): T = coroutineScope {
        // 当 readUtf8Line/string 阻塞时，子任务的取消仍立即关闭 Call 的 socket。
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            awaitResponse(call).use { response ->
                currentCoroutineContext().ensureActive()
                if (!response.isSuccessful) throw httpError(response.code)
                consume(response).also { currentCoroutineContext().ensureActive() }
            }
        } catch (error: Exception) {
            // Call.cancel 引起的 IOException 必须恢复为调用方的协程取消。
            currentCoroutineContext().ensureActive()
            throw error
        } finally {
            cancellation.cancel()
            call.cancel()
        }
    }

    private suspend fun awaitResponse(call: Call): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(
                    AiChatException(appCtx.getString(R.string.ai_request_network_error))
                )
            }

            override fun onResponse(call: Call, response: Response) {
                // prompt cancellation 发生在交接之后也要关闭尚未被 use 接管的响应。
                continuation.resume(response, onCancellation = { _, resource, _ -> resource.close() })
            }
        })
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
}
