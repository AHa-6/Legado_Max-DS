package io.legado.app.domain.model

import io.legado.app.help.tts.TtsEngineStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 引擎保存决策的纯逻辑测试。
 *
 * 断言直接跑生产代码里被 [io.legado.app.data.repository.TtsPickerRepository] 调用的
 * [TtsPickerEngineDecision]，不是重写一份等价实现。哨兵串取自生产常量，
 * 因此旧 pref 兼容格式一旦被改动，这里会立刻失败。
 */
class TtsPickerEngineDecisionTest {

    private val sentinel = TtsEngineStore.BOOK_ENGINE_SELECTION

    @Test
    fun `书级保存只写本书覆盖`() {
        val decision = TtsPickerEngineDecision.of(selection = "42", builtin = false, global = false)
        assertEquals("42", decision.bookSelection)
        assertFalse(decision.writeGlobal)
        assertNull(decision.globalSelection)
        assertFalse(decision.applyVoice)
    }

    @Test
    fun `全局保存同时清除本书覆盖`() {
        val decision = TtsPickerEngineDecision.of(selection = "7", builtin = false, global = true)
        // 原页面语义：选全局时本书覆盖被清掉，改为跟随全局。
        assertNull(decision.bookSelection)
        assertTrue(decision.writeGlobal)
        assertFalse(decision.globalBuiltin)
        assertEquals("7", decision.globalSelection)
    }

    @Test
    fun `跟随全局只清覆盖不碰全局值`() {
        val decision = TtsPickerEngineDecision.of(selection = null, builtin = false, global = false)
        assertNull(decision.bookSelection)
        assertFalse(decision.writeGlobal)
        assertNull(decision.globalSelection)
    }

    @Test
    fun `内置哨兵串原样透传且启用音色层`() {
        val decision = TtsPickerEngineDecision.of(selection = sentinel, builtin = true, global = false)
        assertEquals(sentinel, decision.bookSelection)
        assertTrue(decision.applyVoice)
    }

    @Test
    fun `全局内置走开关而不是文本值`() {
        val decision = TtsPickerEngineDecision.of(selection = sentinel, builtin = true, global = true)
        assertNull(decision.bookSelection)
        assertTrue(decision.writeGlobal)
        assertTrue(decision.globalBuiltin)
        // 内置时不再写 AppConfig.ttsEngine，避免两处状态打架。
        assertNull(decision.globalSelection)
    }

    @Test
    fun `系统旧选择串按原样保存`() {
        // 系统引擎的旧串是 SelectItem 的 JSON，含引号与大括号，不能被二次编码。
        val legacy = """{"title":"系统默认","value":"com.example.tts"}"""
        val decision = TtsPickerEngineDecision.of(selection = legacy, builtin = false, global = false)
        assertEquals(legacy, decision.bookSelection)
    }
}