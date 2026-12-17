package io.legado.app.help.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatEngineTurnTest {
    @Test fun `重试替换失败助手消息并保留同一个用户消息ID`() {
        val user = ChatMessage("user", "question", id = "user-id")
        val failed = ChatMessage("assistant", "partial", error = true, id = "answer-id", state = "failed")
        val prepared = ChatEngine.prepareTurn(ChatSession("s", "", listOf(user, failed)), "question", true)
        assertEquals(listOf(user), prepared.messages)
    }

    @Test fun `改写问题始终追加新用户回合`() {
        val session = ChatSession("s", "", listOf(ChatMessage("user", "old", id = "u"),
            ChatMessage("assistant", "", state = "interrupted")))
        val prepared = ChatEngine.prepareTurn(session, "new", true)
        assertEquals(3, prepared.messages.size)
        assertEquals("new", prepared.messages.last().content)
    }
}