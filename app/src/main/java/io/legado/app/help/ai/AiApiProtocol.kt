package io.legado.app.help.ai

/** 持久化协议 id 与展示名称解耦；旧配置及未知 id 继续使用 OpenAI 兼容接口。 */
enum class AiApiProtocol(val id: String) {
    OPENAI("openai"),
    ANTHROPIC("anthropic"),
    GEMINI("gemini");

    companion object {
        fun fromId(id: String?): AiApiProtocol =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: OPENAI
    }
}
