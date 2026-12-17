package io.legado.app.ui.book.read.config

import io.legado.app.domain.model.TtsPickerVoiceUndo
import io.legado.app.domain.model.TtsPickerVoiceUndoTarget
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 书级提示和异步反馈的身份，不依赖 Android Snackbar 的计时。 */
class ReadAloudPlayerVoiceUndoTest {
    private fun receipt(book: String = "a", key: String = "builtin") =
        TtsPickerVoiceUndo(book, 3, key, "new", "old", target = TtsPickerVoiceUndoTarget.SINGLE)

    @Test
    fun `保存凭据以实际选择键为准不继承尚未刷新完的旧引擎`() {
        val guard = ReadAloudPlayerVoiceUndo()
        guard.observe("a", "script:old", "script:old:1")
        val saved = receipt()
        assertTrue(guard.offer(saved, "a"))
        guard.observe("a", "builtin", "builtin:translator:rate-v2")
        assertSame(saved, guard.receipt)
    }

    @Test
    fun `同书换章相同引擎不消费书级撤销`() {
        val guard = ReadAloudPlayerVoiceUndo()
        val saved = receipt()
        guard.offer(saved, "a")
        // 章节不属于身份；两次会话读取可以来自不同章节。
        repeat(2) { guard.observe("a", "builtin", "builtin:translator:rate-v2") }
        val attempt = guard.consume(saved)
        assertNotNull(attempt)
        assertTrue(guard.isCurrent(attempt!!))
        assertNull(guard.consume(saved))
    }

    @Test
    fun `缓存版本变化及A到B再A均使旧反馈失效`() {
        val guard = ReadAloudPlayerVoiceUndo()
        val saved = receipt(key = "script:engine")
        guard.offer(saved, "a")
        guard.observe("a", "script:engine", "script:engine:1")
        val attempt = guard.consume(saved)!!
        guard.observe("a", "script:engine", "script:engine:2")
        guard.observe("a", "script:engine", "script:engine:1")
        assertFalse(guard.isCurrent(attempt))
        assertNull(guard.receipt)
    }

    @Test
    fun `新保存和跨书后返回都不接收旧撤销的迟到结果`() {
        val guard = ReadAloudPlayerVoiceUndo()
        val first = receipt()
        guard.offer(first, "a")
        val old = guard.consume(first)!!
        val next = receipt()
        guard.offer(next, "a")
        assertFalse(guard.isCurrent(old))
        assertSame(next, guard.receipt)
        val active = guard.consume(next)!!
        guard.bindBook("b")
        guard.bindBook("a")
        assertFalse(guard.isCurrent(active))
    }

    @Test
    fun `反馈必须匹配实际选择及已知缓存键且只接受原对象`() {
        val guard = ReadAloudPlayerVoiceUndo()
        val saved = receipt()
        guard.offer(saved, "a")
        assertNull(guard.consume(saved.copy()))
        guard.observe("a", "builtin", "builtin:translator:rate-v2")
        val attempt = guard.consume(saved)!!
        assertTrue(guard.matches(attempt, "a", "builtin", "builtin:translator:rate-v2"))
        assertFalse(guard.matches(attempt, "a", "script:x", "script:x:1"))
        assertFalse(guard.matches(attempt, "b", "builtin", "builtin:translator:rate-v2"))
    }
}
