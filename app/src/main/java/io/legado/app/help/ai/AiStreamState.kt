package io.legado.app.help.ai

import org.json.JSONObject

/** 单次请求的 SSE 状态；正文、推理、用量与终止原因分别处理。 */
internal class AiStreamState(private val protocol: AiApiProtocol, fallbackModel: String) {
    private val filter = AiIncrementalTextFilter()
    private val content = StringBuilder()
    private var model = fallbackModel
    private var inputTokens = 0
    private var outputTokens = 0
    private var finishReason: String? = null
    private var started = false
    private val blocks = mutableMapOf<Int, String>()
    private val closedBlocks = mutableSetOf<Int>()
    var isTerminal: Boolean = false
        private set

    /** 返回本帧新增且已剥离推理的正文，调用方不能转发原始 delta。 */
    fun accept(event: AiSseEvent): String {
        if (isTerminal) invalid()
        if (event.event == "error") throw AiProtocolException(AiResponseFailure.SERVICE)
        if (protocol == AiApiProtocol.OPENAI && event.data.trim() == "[DONE]") {
            AiProtocolCodec.checkFinish(protocol, finishReason)
            isTerminal = true
            return ""
        }
        val json = AiProtocolCodec.json(event.data)
        AiProtocolCodec.checkError(json)
        val raw = when (protocol) {
            AiApiProtocol.OPENAI -> openAi(json)
            AiApiProtocol.ANTHROPIC -> anthropic(json, event.event)
            AiApiProtocol.GEMINI -> gemini(json)
        }
        val delta = filter.push(raw)
        if (content.length.toLong() + delta.length > MAX_CONTENT_CHARS) {
            throw AiProtocolException(AiResponseFailure.TOO_LARGE)
        }
        content.append(delta)
        return delta
    }

    /** EOF 不等于成功；OpenAI 需要 [DONE]，Anthropic 需要 message_stop。 */
    fun finish(): AiResult {
        if (protocol != AiApiProtocol.GEMINI && !isTerminal) incomplete()
        AiProtocolCodec.checkFinish(protocol, finishReason)
        if (blocks.isNotEmpty()) incomplete()
        content.append(filter.finish())
        return AiProtocolCodec.cleanedResult(content.toString(), model, inputTokens to outputTokens)
    }

    private fun openAi(json: JSONObject): String {
        (json.opt("model") as? String)?.takeIf(String::isNotBlank)?.let { model = it }
        updateUsage(json.optJSONObject("usage"))
        val choices = json.optJSONArray("choices")
        if (choices == null) {
            if (json.optJSONObject("usage") == null) invalid()
            return ""
        }
        if (choices.length() == 0) return ""
        val choice = (0 until choices.length()).map { choices.optJSONObject(it) ?: invalid() }
            .firstOrNull { it.optInt("index", 0) == 0 } ?: return ""
        val delta = choice.optJSONObject("delta")
        val text = delta?.let { AiProtocolCodec.openAiText(it, "content") }.orEmpty()
        if (finishReason != null && text.isNotEmpty()) invalid()
        (choice.opt("finish_reason") as? String)?.takeIf(String::isNotBlank)?.let {
            AiProtocolCodec.checkFinish(protocol, it)
            if (finishReason != null && finishReason != it) invalid()
            finishReason = it
        }
        // reasoning_content / reasoning / tool_calls 从不拼入正文。
        return text
    }


    private fun anthropic(json: JSONObject, eventName: String): String {
        val type = json.optString("type")
        if (eventName.isNotEmpty() && eventName != type) invalid()
        when (type) {
            "error" -> throw AiProtocolException(AiResponseFailure.SERVICE)
            "ping" -> return ""
            "message_start" -> {
                if (started) invalid()
                started = true
                val message = json.optJSONObject("message") ?: invalid()
                if ((message.optJSONArray("content")?.length() ?: 0) > 0) invalid()
                (message.opt("model") as? String)?.takeIf(String::isNotBlank)?.let { model = it }
                updateUsage(message.optJSONObject("usage"))
            }
            "content_block_start" -> {
                if (!started || finishReason != null) invalid()
                val index = json.optInt("index", -1)
                if (index < 0 || index in blocks || index in closedBlocks) invalid()
                val block = json.optJSONObject("content_block") ?: invalid()
                val kind = block.optString("type")
                if (kind !in setOf("text", "thinking", "redacted_thinking")) {
                    throw AiProtocolException(AiResponseFailure.UNSUPPORTED)
                }
                blocks[index] = kind
                return if (kind == "text") block.opt("text") as? String ?: "" else ""
            }
            "content_block_delta" -> {
                if (!started || finishReason != null) invalid()
                val kind = blocks[json.optInt("index", -1)] ?: invalid()
                val delta = json.optJSONObject("delta") ?: invalid()
                when (delta.optString("type")) {
                    "text_delta" -> {
                        if (kind != "text") invalid()
                        return delta.opt("text") as? String ?: invalid()
                    }
                    "thinking_delta", "signature_delta" -> if (kind != "thinking") invalid()
                    else -> throw AiProtocolException(AiResponseFailure.UNSUPPORTED)
                }
            }
            "content_block_stop" -> {
                val index = json.optInt("index", -1)
                if (blocks.remove(index) == null) invalid()
                closedBlocks.add(index)
            }
            "message_delta" -> {
                if (!started || blocks.isNotEmpty()) invalid()
                val reason = json.optJSONObject("delta")?.opt("stop_reason") as? String
                AiProtocolCodec.checkFinish(protocol, reason)
                if (finishReason != null && finishReason != reason) invalid()
                finishReason = reason
                updateUsage(json.optJSONObject("usage"))
            }
            "message_stop" -> {
                if (!started || blocks.isNotEmpty()) incomplete()
                AiProtocolCodec.checkFinish(protocol, finishReason)
                isTerminal = true
            }
            else -> invalid()
        }
        return ""
    }
    private fun gemini(json: JSONObject): String {
        AiProtocolCodec.checkGeminiBlock(json)
        (json.opt("modelVersion") as? String)?.takeIf(String::isNotBlank)?.let { model = it }
        updateUsage(json.optJSONObject("usageMetadata"))
        val candidates = json.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            if (json.optJSONObject("usageMetadata") == null) invalid()
            return ""
        }
        val candidate = (0 until candidates.length()).map { candidates.optJSONObject(it) ?: invalid() }
            .firstOrNull { it.optInt("index", 0) == 0 } ?: return ""
        val text = AiProtocolCodec.geminiText(candidate)
        if (finishReason != null && text.isNotEmpty()) invalid()
        (candidate.opt("finishReason") as? String)?.takeIf(String::isNotBlank)?.let {
            AiProtocolCodec.checkFinish(protocol, it)
            if (finishReason != null && finishReason != it) invalid()
            finishReason = it
        }
        return text
    }

    private fun updateUsage(usage: JSONObject?) {
        if (usage == null) return
        val (input, output) = AiProtocolCodec.tokenUsage(protocol, usage)
        val inputFields = when (protocol) {
            AiApiProtocol.OPENAI -> listOf("prompt_tokens")
            AiApiProtocol.ANTHROPIC -> listOf("input_tokens", "cache_read_input_tokens", "cache_creation_input_tokens")
            AiApiProtocol.GEMINI -> listOf("promptTokenCount")
        }
        val outputField = when (protocol) {
            AiApiProtocol.OPENAI -> "completion_tokens"
            AiApiProtocol.ANTHROPIC -> "output_tokens"
            AiApiProtocol.GEMINI -> "candidatesTokenCount"
        }
        // 单请求 usage 是快照，不逐 chunk 累加；Anthropic 末帧仅有输出量。
        if (inputFields.any { usage.has(it) }) inputTokens = input
        if (usage.has(outputField)) outputTokens = output
    }

    private fun invalid(): Nothing = throw AiProtocolException(AiResponseFailure.INVALID)
    private fun incomplete(): Nothing = throw AiProtocolException(AiResponseFailure.INCOMPLETE)

    private companion object {
        const val MAX_CONTENT_CHARS = 8 * 1024 * 1024
    }
}
