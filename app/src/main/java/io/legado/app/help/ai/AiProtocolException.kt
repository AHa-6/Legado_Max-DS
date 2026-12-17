package io.legado.app.help.ai

import io.legado.app.R
import splitties.init.appCtx

/** 可供上层区分失败的稳定类别；不包含 URL、正文、服务端错误详情或模型输出。 */
enum class AiResponseFailure { INVALID, SERVICE, EMPTY, TRUNCATED, INCOMPLETE, UNSUPPORTED, TOO_LARGE }

/** 协议校验异常保持安全文案，且永不附带原始解析异常。 */
class AiProtocolException(val reason: AiResponseFailure) : AiChatException(
    appCtx.getString(when (reason) {
        AiResponseFailure.SERVICE -> R.string.ai_request_error_response
        AiResponseFailure.EMPTY -> R.string.ai_request_empty_content
        else -> R.string.ai_request_invalid_response
    }),
    debugLog = "AI ${reason.name}",
)