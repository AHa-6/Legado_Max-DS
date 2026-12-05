package io.legado.app.help.ai

import io.legado.app.R
import io.legado.app.data.entities.ai.AiProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import splitties.init.appCtx

/**
 * OpenAI 兼容模型发现：GET API 根路径下的 models，复用生成请求的认证与取消处理。
 * 只合并服务端名称；列表请求成功不代表每个模型支持聊天，用户仍可逐个测试或手动添加。
 */
object AiModelDiscovery {
    /** 不发送生成请求；空列表、错误信封和不支持列表的服务都有明确提示。 */
    suspend fun fetch(provider: AiProviderConfig): List<String> = withContext(Dispatchers.IO) {
        val body = try {
            AiChatService.requestJson(provider, "/models")
        } catch (e: AiChatException) {
            if (e.debugLog == "HTTP 404" || e.debugLog == "HTTP 405") {
                throw AiChatException(appCtx.getString(R.string.ai_models_unsupported_hint))
            }
            throw e
        }
        currentCoroutineContext().ensureActive()
        val array = parseArray(body)
        val ids = buildList {
            for (index in 0 until array.length()) {
                currentCoroutineContext().ensureActive()
                val id = when (val item = array.opt(index)) {
                    is JSONObject -> (item.opt("id") as? String)?.takeIf(String::isNotBlank)
                        ?: (item.opt("name") as? String).orEmpty()
                    is String -> item
                    else -> ""
                }.trim()
                if (id.isNotEmpty()) add(id)
            }
        }.distinct().sorted()
        if (ids.isEmpty()) throw AiChatException(appCtx.getString(R.string.ai_models_empty))
        ids
    }

    private fun parseArray(body: String): JSONArray {
        val text = body.trim().removePrefix("\uFEFF").trimStart()
        try {
            if (text.startsWith("[")) return JSONArray(text)
            val json = JSONObject(text)
            if (json.has("error") && !json.isNull("error")) {
                throw AiChatException(appCtx.getString(R.string.ai_request_error_response))
            }
            // OpenAI: data[].id；兼容网关: models[].name；另支持顶层字符串/对象数组。
            return json.optJSONArray("data") ?: json.optJSONArray("models")
                ?: throw AiChatException(appCtx.getString(R.string.ai_models_missing))
        } catch (e: AiChatException) {
            throw e
        } catch (_: Exception) {
            // JSON 异常可能带原始响应片段，不能附到上层可记录的异常 cause 中。
            throw AiChatException(appCtx.getString(R.string.ai_models_invalid))
        }
    }
}
