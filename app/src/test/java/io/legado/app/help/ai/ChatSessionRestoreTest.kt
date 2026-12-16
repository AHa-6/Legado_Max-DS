package io.legado.app.help.ai

import org.junit.Assert.*
import org.junit.Test

/** 只解码内存 JSON；不访问 SharedPreferences。测试源未运行。 */
class ChatSessionRestoreTest {
    @Test fun `旧会话缺可选字段保留原消息并补稳定唯一标识`() {
        val json = """{"messages":[{"role":"user","content":"old question","time":1},{"role":"assistant","content":"old answer","time":2}]}"""
        val first = requireNotNull(ChatStore.decodeSession(json, "legacy"))
        val second = requireNotNull(ChatStore.decodeSession(json, "legacy"))
        assertEquals("legacy", first.id)
        assertEquals("", first.title)
        assertEquals(2, first.messages.size)
        assertEquals(first.messages.map { it.id }, second.messages.map { it.id })
        assertEquals(2, first.messages.map { it.id }.distinct().size)
        assertTrue(first.includeContext != false)
        assertFalse(first.messages.last().incomplete)
    }

    @Test fun `缺消息列表与空记录可恢复且pending转中止`() {
        assertTrue(requireNotNull(ChatStore.decodeSession("{}", "empty")).isEmpty)
        val json = """{"id":"wrong","title":null,"messages":[null,{"role":"assistant","content":"partial","id":"same","state":"pending"},{"role":"assistant","content":"again","id":"same"}]}"""
        val session = requireNotNull(ChatStore.decodeSession(json, "expected"))
        assertEquals("expected", session.id)
        assertEquals(2, session.messages.size)
        assertEquals(ChatMessage.STATE_INTERRUPTED, session.messages.first().state)
        assertEquals("partial", session.messages.first().content)
        assertEquals(2, session.messages.map { it.id }.distinct().size)
    }

    @Test fun `损坏JSON不替换成可发送的新会话`() {
        assertNull(ChatStore.decodeSession("not json", "bad"))
        assertNull(ChatStore.decodeSession("null", "bad"))
    }
}
