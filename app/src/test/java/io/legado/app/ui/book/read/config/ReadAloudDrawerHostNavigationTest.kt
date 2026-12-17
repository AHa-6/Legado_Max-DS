package io.legado.app.ui.book.read.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadAloudDrawerHostNavigationTest {
    @Test
    fun `引擎保存回到单人页且再次返回关闭根页`() {
        val voice = ReadAloudDrawerState(listOf(ReadAloudDrawerPage.VOICE))
        val engines = voice.open(ReadAloudDrawerPage.ENGINES)
        assertEquals(voice, engines.engineSaved())
        assertNull(engines.engineSaved()?.back())
    }

    @Test
    fun `直开引擎保存关闭且重复入口不增长栈`() {
        val engines = ReadAloudDrawerState()
        assertNull(engines.engineSaved())
        assertEquals(engines, engines.open(ReadAloudDrawerPage.ENGINES))
    }

    @Test
    fun `再次打开栈内页弹回该页而不产生循环`() {
        val mode = ReadAloudDrawerState(listOf(ReadAloudDrawerPage.MODE))
        val nested = mode.open(ReadAloudDrawerPage.ENGINES).open(ReadAloudDrawerPage.CAST)
        assertEquals(mode, nested.open(ReadAloudDrawerPage.MODE))
    }

    @Test
    fun `恢复栈过滤未知页并去除循环及保证非空`() {
        assertEquals(ReadAloudDrawerState(), ReadAloudDrawerState.fromNames(emptyList()))
        assertEquals(listOf(ReadAloudDrawerPage.VOICE, ReadAloudDrawerPage.ENGINES),
            ReadAloudDrawerState.fromNames(listOf("VOICE", "unknown", "ENGINES", "VOICE", "ENGINES")).pages)
    }
}
