package io.legado.app.help.tts

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.exception.NoStackTraceException
import io.legado.app.utils.GSON
import io.legado.app.help.http.newCallResponse
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InputStream

/**
 * 脚本 TTS 引擎客户端（移植自 NG 的 `TtsScriptEngineClient`，收窄到 HTTP 传输）。
 *
 * ## 契约
 *
 * 引擎脚本里必须导出这几个函数（都是可选的，缺哪个就跳过对应能力）：
 *
 * - `voices()` → 音色数组，每项形如 `{id, name, language, gender, style, tags, sample_text, extra}`
 * - `options()` → 引擎级可选配置项
 * - `synthesize(text, voice, params, options, ctx)` → **请求描述**（见 [TtsScriptRequest]）
 *
 * 关键点：`synthesize` **不自己发请求**。它只返回「打到哪、用什么方法、带什么头、body 是啥」，
 * 真正的网络请求由本类发出。这条边界是整套设计能安全的原因：
 * 超时、重试、响应体大小、Cookie、日志全部集中在 Kotlin 侧，脚本出错也绕不开这些保护。
 *
 * ## 相对 NG 收窄了什么
 *
 * NG 还支持 WebSocket、SSE、PCM 流式与本地音频处理（SoundTouch 变速变调）。
 * 本移植先只做 **HTTP 一次性返回音频**：内置的微软翻译脚本走的就是这条，
 * 中文网文听书的绝大多数场景也够用。流式要接播放器的自定义数据源，属独立一档工作。
 * 保留 [TtsScriptRequest.audioPath] 以支持「响应是 JSON、音频在某个字段里（base64）」这一类。
 */
object TtsScriptEngineClient {

    /**
     * 取音色列表。
     *
     * 脚本没导出 `voices()` 时返回空表而不是抛错：有些引擎的音色是固定的，
     * 脚本只在 `synthesize` 里按 voiceId 拼 SSML，不需要单独列音色。
     */
    fun fetchVoices(
        engine: TtsEngineSetting,
        options: Map<String, String> = emptyMap(),
    ): List<TtsVoice> {
        // 按脚本约定传 `(options, ctx)`：内置脚本当前不用 options，但自定义引擎可能会用
        // （例如按选项过滤方言音色）。传 null 会让 `voices(options, ctx)` 里的
        // `options.xxx` 直接抛 TypeError，脚本作者很难查到原因。
        val raw = callEngineFunction(
            engine,
            "voices",
            rawArguments = "${GSON.toJson(options)}, null",
        ) ?: return emptyList()
        return runCatching {
            GSON.fromJsonArray<TtsVoice>(raw).getOrThrow()
        }.getOrElse { emptyList<TtsVoice>() }
    }

    /** 引擎级可选项（形如 `[{key, name, values:[{name,value}]}]`）。当前 UI 未消费，留给后续。 */
    fun fetchOptions(engine: TtsEngineSetting): String? = callEngineFunction(engine, "options")

    /**
     * 合成一段文本，返回音频流与 MIME。
     *
     * @throws NoStackTraceException 脚本缺失 / 脚本没返回可用请求 / 服务端非 2xx / 响应不是音频
     */
    suspend fun synthesize(
        engine: TtsEngineSetting,
        text: String,
        voice: TtsVoice?,
        params: TtsSynthesisParams,
        options: Map<String, String> = emptyMap(),
    ): Pair<InputStream, String?> {
        currentCoroutineContext().ensureActive()
        val request = buildSynthesisRequest(engine, text, voice, params, options)
        currentCoroutineContext().ensureActive()
        return executeRequest(engine, request)
    }

    /**
     * 调 `synthesize(...)` 并解析成 [TtsScriptRequest]。
     *
     * 参数用 JSON 字面量传进脚本，而不是拼 JS 对象字面量：文本里出现引号、换行、
     * Unicode 转义时，字符串拼接必然出错（且是只在特定文本上复现的偶发 bug）。
     * `JSON.parse` 在脚本侧解析，边界干净。
     */
    internal fun buildSynthesisRequest(
        engine: TtsEngineSetting,
        text: String,
        voice: TtsVoice?,
        params: TtsSynthesisParams,
        options: Map<String, String>,
    ): TtsScriptRequest {
        val voiceJson = voice?.let { GSON.toJson(it) } ?: "null"
        val paramsJson = GSON.toJson(params.normalized())
        val optionsJson = GSON.toJson(options)
        val textJson = GSON.toJson(text)
        val literal = listOf(textJson, voiceJson, paramsJson, optionsJson).joinToString(", ")
        val raw = callEngineFunction(engine, "synthesize", rawArguments = literal)
            ?: throw NoStackTraceException("TTS 引擎「${engine.name}」没有返回合成请求")
        return parseSynthesisRequest(raw, engine)
    }

    /**
     * 解析脚本返回的请求描述。
     *
     * 允许脚本直接返回一个 URL 字符串（最简形态），此时按 GET 处理。
     * 这不是宽容，而是契约的一部分：只返回 URL 的引擎也应该能工作。
     */
    internal fun parseSynthesisRequest(result: String, engine: TtsEngineSetting): TtsScriptRequest {
        val trimmed = result.trim()
        if (!trimmed.startsWith("{")) {
            return TtsScriptRequest(url = trimmed, contentType = engine.audioType)
        }
        val obj = GSON.fromJsonObject<JsonObject>(trimmed).getOrNull()
            ?: JsonParser.parseString(trimmed).asJsonObject
        val url = obj.stringValue("url")
            ?: throw NoStackTraceException("synthesize 返回的请求描述缺少 url")
        return TtsScriptRequest(
            url = url,
            method = obj.stringValue("method") ?: "GET",
            headers = obj.get("headers")
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.entrySet()
                ?.associate { it.key to it.value.asString }
                .orEmpty(),
            body = obj.get("body")?.let {
                if (it.isJsonPrimitive) it.asString else GSON.toJson(it)
            },
            audioPath = obj.stringValue("audioPath") ?: obj.stringValue("audio_path"),
            contentType = obj.stringValue("audioContentType")
                ?: obj.stringValue("audio_content_type")
                ?: obj.stringValue("audioType")
                ?: obj.stringValue("audio_type")
                ?: engine.audioType,
            requestContentType = obj.stringValue("requestContentType")
                ?: obj.stringValue("request_content_type"),
        )
    }

    /**
     * 真正发出请求。
     *
     * 复用蝶书自己的 [io.legado.app.help.http.okHttpClient]：那里已经配好超时、
     * 重定向策略与统一的 User-Agent，另起一个 OkHttpClient 会让 TTS 请求游离在
     * 全局网络策略之外（例如用户关了代理、改了 UA，TTS 不跟随）。
     */
    private suspend fun executeRequest(
        engine: TtsEngineSetting,
        request: TtsScriptRequest,
    ): Pair<InputStream, String?> {
        val response = io.legado.app.help.http.okHttpClient.newCallResponse {
            // `url(String)` 是 OkHttp 自带的重载；仓内另有 `get(url, queryMap)` 扩展，
            // 那个需要显式 query，这里已经拼好完整 URL，不要再走扩展。
            url(request.url)
            request.headers.forEach { (k, v) -> addHeader(k, v) }
            when (request.method.uppercase()) {
                "POST" -> {
                    // 请求头优先；NG 内置脚本通过 requestContentType 声明 SSML。
                    val contentType = request.headers.entries
                        .lastOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                        ?: request.requestContentType
                        ?: "application/json; charset=UTF-8"
                    post(request.body.orEmpty().toRequestBody(contentType.toMediaType()))
                }
                // GET 不需要额外调用：URL 已完整，OkHttp 默认就是 GET
                else -> Unit
            }
        }
        try {
            currentCoroutineContext().ensureActive()
            if (!response.isSuccessful) {
                val err = response.body.string()
                throw NoStackTraceException("TTS 服务返回 ${response.code}：${err.take(200)}")
            }
            // JSON 响应先完整读取；仅普通音频流把关闭责任移交给播放/缓存端。
            val audioPath = request.audioPath
            if (!audioPath.isNullOrBlank()) {
                val bodyText = response.body.string()
                currentCoroutineContext().ensureActive()
                val base64 = extractByPath(bodyText, audioPath)
                    ?: throw NoStackTraceException("TTS 响应里找不到音频字段「$audioPath」")
                val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                currentCoroutineContext().ensureActive()
                return bytes.inputStream() to (request.contentType ?: engine.audioType ?: "audio/mpeg")
            }
            val contentType = response.header("Content-Type")?.substringBefore(";")
            if (contentType != null &&
                (contentType.startsWith("text/") || contentType.contains("json"))
            ) {
                val snippet = response.body.string()
                throw NoStackTraceException("TTS 返回的不是音频：$contentType ${snippet.take(200)}")
            }
            currentCoroutineContext().ensureActive()
            return response.body.byteStream() to (contentType ?: request.contentType ?: engine.audioType)
        } catch (e: Throwable) {
            response.close()
            throw e
        }
    }

    // ── 脚本调用 ───────────────────────────────────────────────

    /**
     * 调用脚本里的某个函数并把结果转成字符串。
     *
     * 每次调用都重新 eval 整段脚本：脚本内部可能持有 cache（例如 token 缓存），
     * 而 Rhino 的共享作用域是按 source 的 key 复用的，正好能让 token 在多次合成之间保留。
     * 这与 NG 的做法一致 —— 微软翻译的 token 有效期 10 分钟，每次重新取会显著变慢。
     *
     * @param rawArguments 已经是合法 JS 表达式的参数串；为 null 时按空参数调用
     */
    private fun callEngineFunction(
        engine: TtsEngineSetting,
        functionName: String,
        rawArguments: String = "",
    ): String? {
        if (engine.script.isBlank()) return null
        val js = """
            ${engine.script}
            (function() {
                if (typeof $functionName !== 'function') {
                    return null;
                }
                var value = $functionName($rawArguments);
                if (value == null) {
                    return null;
                }
                if (typeof value === 'string') {
                    return value;
                }
                return JSON.stringify(value);
            })();
        """.trimIndent()
        return runCatching {
            engine.evalJS(js)?.toString()?.takeIf { it.isNotBlank() && it != "null" }
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            io.legado.app.constant.AppLog.put(
                "TTS 引擎脚本执行失败：${engine.name} / $functionName", e
            )
            null
        }
    }

    // ── JSON 取值 ──────────────────────────────────────────────

    private fun JsonObject.stringValue(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }

    /**
     * 按 `a.b.c` 路径从 JSON 里取字符串。
     *
     * 支持数组下标（`data[0].audio`），因为部分引擎把音频放在数组里。
     * 取不到时返回 null 而不是抛错，由调用方给出更具体的报错。
     */
    internal fun extractByPath(body: String, path: String): String? {
        val root = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return null
        var current: com.google.gson.JsonElement = root
        path.split('.').forEach { rawSegment ->
            val segment = rawSegment.trim()
            if (segment.isEmpty()) return@forEach
            // 处理 `field[0]` 形式
            val bracket = segment.indexOf('[')
            val fieldName = if (bracket >= 0) segment.substring(0, bracket) else segment
            if (fieldName.isNotEmpty()) {
                if (!current.isJsonObject) return null
                current = current.asJsonObject.get(fieldName) ?: return null
            }
            if (bracket >= 0) {
                val end = segment.indexOf(']', bracket)
                if (end < 0) return null
                val index = segment.substring(bracket + 1, end).toIntOrNull() ?: return null
                if (!current.isJsonArray) return null
                val array = current.asJsonArray
                if (index < 0 || index >= array.size()) return null
                current = array[index]
            }
        }
        return if (current.isJsonPrimitive) current.asString else null
    }
}