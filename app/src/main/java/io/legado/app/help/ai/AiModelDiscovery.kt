package io.legado.app.help.ai

import io.legado.app.R
import io.legado.app.data.entities.ai.AiProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import splitties.init.appCtx

/**
 * 三协议模型发现，复用相同认证、超时与取消边界，不触发生成。
 * native 分页只复用初始端点和不透明 cursor，绝不跟随响应提供的外部 URL。
 */
object AiModelDiscovery {
    /** 返回文本模型名；列表成功不代表支持生成，仍允许手动填写或独立生成测试。 */
    suspend fun fetch(provider: AiProviderConfig): List<String> = withContext(Dispatchers.IO) {
        val base = AiProtocolCodec.modelsUrl(provider).toHttpUrl()
        val result = linkedSetOf<String>()
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        var pages = 0
        do {
            currentCoroutineContext().ensureActive()
            if (++pages > 100) throw AiProtocolException(AiResponseFailure.TOO_LARGE)
            val url = base.newBuilder().apply {
                when (provider.protocol) {
                    AiApiProtocol.OPENAI -> Unit
                    AiApiProtocol.ANTHROPIC -> {
                        setQueryParameter("limit", "100")
                        cursor?.let { setQueryParameter("after_id", it) }
                    }
                    AiApiProtocol.GEMINI -> {
                        setQueryParameter("pageSize", "100")
                        cursor?.let { setQueryParameter("pageToken", it) }
                    }
                }
            }.build().toString()
            val body = try {
                AiChatService.requestJsonAt(provider, url)
            } catch (e: AiChatException) {
                if (e.debugLog == "HTTP 404" || e.debugLog == "HTTP 405") {
                    throw AiChatException(appCtx.getString(R.string.ai_models_unsupported_hint))
                }
                throw e
            }
            currentCoroutineContext().ensureActive()
            val text = body.trim().removePrefix("\uFEFF").trimStart()
            val json: JSONObject?
            val array: JSONArray
            try {
                if (provider.protocol == AiApiProtocol.OPENAI && text.startsWith("[")) {
                    json = null
                    array = JSONArray(text)
                } else {
                    json = AiProtocolCodec.json(text)
                    AiProtocolCodec.checkError(json)
                    array = when (provider.protocol) {
                        AiApiProtocol.OPENAI -> json.optJSONArray("data") ?: json.optJSONArray("models")
                        AiApiProtocol.ANTHROPIC -> json.optJSONArray("data")
                        AiApiProtocol.GEMINI -> json.optJSONArray("models")
                    } ?: throw AiChatException(appCtx.getString(R.string.ai_models_missing))
                }
            } catch (e: AiChatException) {
                throw e
            } catch (_: Exception) {
                throw AiChatException(appCtx.getString(R.string.ai_models_invalid))
            }
            for (index in 0 until array.length()) {
                currentCoroutineContext().ensureActive()
                val item = array.opt(index)
                if (provider.protocol == AiApiProtocol.GEMINI && item is JSONObject) {
                    val methods = item.optJSONArray("supportedGenerationMethods")
                    if (methods != null && (0 until methods.length()).none {
                        methods.optString(it) in setOf("generateContent", "streamGenerateContent")
                    }) continue
                }
                var id = when (item) {
                    is JSONObject -> (item.opt("id") as? String)?.takeIf(String::isNotBlank)
                        ?: (item.opt("name") as? String).orEmpty()
                    is String -> item
                    else -> ""
                }.trim()
                if (provider.protocol == AiApiProtocol.GEMINI) id = id.removePrefix("models/")
                if (id.isNotEmpty()) result.add(id)
                if (result.size > 10000) throw AiProtocolException(AiResponseFailure.TOO_LARGE)
            }
            cursor = when (provider.protocol) {
                AiApiProtocol.OPENAI -> null
                AiApiProtocol.ANTHROPIC -> if (json?.optBoolean("has_more") == true) {
                    (json?.opt("last_id") as? String)?.takeIf(String::isNotBlank)
                        ?: throw AiProtocolException(AiResponseFailure.INVALID)
                } else null
                AiApiProtocol.GEMINI -> (json?.opt("nextPageToken") as? String)?.takeIf(String::isNotBlank)
            }
            if (cursor != null && !cursors.add(cursor)) throw AiProtocolException(AiResponseFailure.INVALID)
        } while (cursor != null)
        if (result.isEmpty()) throw AiChatException(appCtx.getString(R.string.ai_models_empty))
        result.sorted()
    }
}