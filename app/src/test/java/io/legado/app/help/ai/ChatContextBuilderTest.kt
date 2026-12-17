package io.legado.app.help.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 请求预算在纯函数边界验证，不访问网络或设备偏好。仅测试源，本环境不运行 JVM。 */
class ChatContextBuilderTest {
    private fun user(text: String) = ChatMessage(ChatMessage.ROLE_USER, text, time = 1)
    private fun assistant(text: String, state: String? = null, error: Boolean = false) =
        ChatMessage(ChatMessage.ROLE_ASSISTANT, text, time = 2, error = error, state = state)

    @Test
    fun `裁剪完整旧轮次但保留当前问题与系统提示`() {
        val session = ChatSession("s", "", listOf(user("旧问题".repeat(300)), assistant("旧回答".repeat(300)), user("当前问题")))
        val result = ChatContextBuilder.build(session, "system", null, contextWindow = 512, outputTokens = 128)
        assertEquals("system", result.messages.first().content)
        assertEquals("当前问题", result.messages.last().content)
        assertTrue(result.historyTrimmed)
        assertEquals(2, result.messages.size)
        assertTrue(result.estimatedInputTokens <= result.inputBudget)
    }

    @Test
    fun `错误与中止回答不会作为成功历史回传`() {
        val session = ChatSession("s", "", listOf(user("a"), assistant("broken", "failed", true),
            user("b"), assistant("partial", "interrupted"), user("now")))
        val result = ChatContextBuilder.build(session, "system", null, 4096, 512)
        assertEquals(listOf("system", "now"), result.messages.map { it.content })
    }

    @Test
    fun `阅读上下文只按剩余预算截断不会挤走当前问题`() {
        val result = ChatContextBuilder.build(ChatSession("s", "", listOf(user("keep this question"))),
            "system", "原文".repeat(5000), 1024, 128)
        assertTrue(result.contextTrimmed)
        assertEquals("keep this question", result.messages.last().content)
        assertTrue(result.estimatedInputTokens <= result.inputBudget)
    }

    @Test(expected = ChatContextTooLargeException::class)
    fun `当前问题本身超窗时明确失败不静默截断`() {
        ChatContextBuilder.build(ChatSession("s", "", listOf(user("问题".repeat(400)))), "system", null, 256, 128)
    }

    @Test
    fun `长阅读原文仍保留最近完整成功轮次`() {
        val session = ChatSession("s", "", listOf(user("remember me"), assistant("recent answer"), user("now")))
        val result = ChatContextBuilder.build(session, "system", "原文".repeat(5000), 1024, 128)
        assertTrue(result.contextTrimmed)
        assertFalse(result.historyTrimmed)
        assertTrue(result.messages.any { it.content == "remember me" })
        assertTrue(result.messages.any { it.content == "recent answer" })
        assertEquals("now", result.messages.last().content)
        assertTrue(result.estimatedInputTokens <= result.inputBudget)
    }

    @Test(expected = ChatContextTooLargeException::class)
    fun `极端输出参数不因整数回绕变为可用预算`() {
        ChatContextBuilder.build(ChatSession("s", "", listOf(user("now"))),
            "system", null, contextWindow = 4096, outputTokens = Int.MIN_VALUE)
    }

    @Test
    fun `最大窗口和输出不会绕过预算失败`() {
        val result = ChatContextBuilder.build(ChatSession("s", "", listOf(user("now"))),
            "system", null, contextWindow = Int.MAX_VALUE, outputTokens = 128)
        assertTrue(result.estimatedInputTokens > 0)
        assertTrue(result.estimatedInputTokens <= result.inputBudget)
    }

    @Test
    fun `空上下文保持关闭且保留一组完整历史`() {
        val result = ChatContextBuilder.build(ChatSession("s", "", listOf(user("a"), assistant("b"), user("c"))),
            "system", null, 4096, 512)
        assertFalse(result.contextTrimmed)
        assertEquals(listOf("system", "a", "b", "c"), result.messages.map { it.content })
    }
}
