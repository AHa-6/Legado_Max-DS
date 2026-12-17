package io.legado.app.ui.book.read.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadAloudDrawerStateTest {
    @Test
    fun `人物进入引擎保存后返回同一人物页`() {
        val initial = ReadAloudDrawerState(listOf(ReadAloudDrawerPage.CAST))
        val selecting = initial.open(ReadAloudDrawerPage.ENGINES)
        assertEquals(initial, selecting.engineSaved())
    }

    @Test
    fun `重复打开同页不叠栈且根页返回关闭`() {
        val initial = ReadAloudDrawerState(listOf(ReadAloudDrawerPage.VOICE))
        assertEquals(initial, initial.open(ReadAloudDrawerPage.VOICE))
        assertNull(initial.back())
    }

    @Test
    fun `返回按原路径且恢复时忽略失效页名`() {
        val stack = ReadAloudDrawerState.fromNames(listOf("MODE", "unknown", "ENGINES"))
        assertEquals(ReadAloudDrawerPage.ENGINES, stack.page)
        assertEquals(ReadAloudDrawerPage.MODE, stack.back()?.page)
        assertEquals(ReadAloudDrawerPage.ENGINES, ReadAloudDrawerState.fromNames(emptyList()).page)
    }
}
