package io.legado.app.ui.book.read.config

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 仅纯 Kotlin 的契约测试源；本任务不运行 JVM/JUnit。 */
class ReadAloudParameterStateTest {
    @Test
    fun `速度沿用原pref进度而不是把倍率当进度`() = runTest {
        assertEquals(0.5f, ReadAloudParameterRules.speedMultiplier(0), 0f)
        assertEquals(1f, ReadAloudParameterRules.speedMultiplier(5), 0f)
        assertEquals(5f, ReadAloudParameterRules.speedMultiplier(45), 0f)
    }

    @Test
    fun `分钟接受关闭和上限但拒绝负数越界与整数溢出`() = runTest {
        assertEquals(0, ReadAloudParameterRules.minutes("0"))
        assertEquals(180, ReadAloudParameterRules.minutes(" 180 "))
        listOf("", "-1", "181", "1.5", "+2", "1e2", "2147483648").forEach {
            assertNull(it, ReadAloudParameterRules.minutes(it))
        }
    }

    @Test
    fun `章节上限包含当前章节并处理未知索引和空目录`() = runTest {
        assertEquals(7, ReadAloudParameterRules.remainingChapters(3, 10))
        assertEquals(10, ReadAloudParameterRules.remainingChapters(-1, 10))
        assertEquals(0, ReadAloudParameterRules.remainingChapters(10, 10))
        assertEquals(0, ReadAloudParameterRules.remainingChapters(20, 10))
        assertEquals(0, ReadAloudParameterRules.remainingChapters(0, -1))
        assertEquals(Int.MAX_VALUE, ReadAloudParameterRules.remainingChapters(Int.MIN_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun `章节只接受当前剩余范围且零仍可关闭`() = runTest {
        val state = ReadAloudParameterState(chapterIndex = 8, chapterCount = 10)
        assertEquals(0, ReadAloudParameterRules.chapters("0", state))
        assertEquals(2, ReadAloudParameterRules.chapters(" 2 ", state))
        listOf("3", "-1", "", "2.0", "999999999999").forEach {
            assertNull(it, ReadAloudParameterRules.chapters(it, state))
        }
        assertEquals(0, ReadAloudParameterRules.chapters("0", state.copy(chapterCount = 0)))
        assertNull(ReadAloudParameterRules.chapters("1", state.copy(chapterCount = 0)))
    }

    @Test
    fun `滑动预览只生成新草稿不改变输入状态`() = runTest {
        val state = ReadAloudParameterState(speedProgress = 5, timerMinutes = 20)
        val draft = ReadAloudParameterDraft.from(state)
        val preview = draft.previewSpeed(23.7f).previewMinutes(73.4f)
        assertEquals(24, preview.speedProgress)
        assertEquals("73", preview.minutesInput)
        assertEquals(5, draft.speedProgress)
        assertEquals("20", draft.minutesInput)
        assertEquals(5, state.speedProgress)
        assertEquals(20, state.timerMinutes)
    }

    @Test
    fun `非有限滑条值不会破坏草稿且有限越界值被限制`() = runTest {
        val draft = ReadAloudParameterDraft()
        assertEquals(draft, draft.previewSpeed(Float.NaN))
        assertEquals(draft, draft.previewMinutes(Float.POSITIVE_INFINITY))
        assertEquals(45, draft.previewSpeed(100f).speedProgress)
        assertEquals(0, draft.previewSpeed(-100f).speedProgress)
        assertEquals("180", draft.previewMinutes(999f).minutesInput)
    }

    @Test
    fun `打开定时优先活动分钟否则仅预填已存默认分钟`() = runTest {
        val state = ReadAloudParameterState(timerMinutes = 12, defaultTimerMinutes = 45)
        assertEquals("12", ReadAloudParameterDraft.from(state).minutesInput)
        assertEquals("45", ReadAloudParameterDraft.from(state.copy(timerMinutes = 0)).minutesInput)
        assertEquals(0, state.copy(timerMinutes = 0).timerMinutes)
        assertEquals(ReadAloudParameterTimerUnit.CHAPTERS,
            ReadAloudParameterDraft.from(state.copy(timerChapters = 3)).timerUnit)
    }

    @Test
    fun `速度提交以草稿为准并在宿主忙时拒绝`() = runTest {
        val state = ReadAloudParameterState()
        val draft = ReadAloudParameterDraft(followsSystemSpeed = true, speedProgress = 25)
        assertEquals(ReadAloudParameterSpeed(true, 25), ReadAloudParameterRules.speed(draft, state))
        assertNull(ReadAloudParameterRules.speed(draft, state.copy(submitting = true)))
        assertNull(ReadAloudParameterRules.speed(draft.copy(speedProgress = 46), state))
        assertNull(ReadAloudParameterRules.speed(draft.copy(speedProgress = -1), state))
    }

    @Test
    fun `不支持多人仍保留当前多人状态并允许退回单人`() = runTest {
        val state = ReadAloudParameterState(multiVoice = true, multiVoiceSupported = false)
        assertTrue(state.multiVoice)
        assertTrue(ReadAloudParameterRules.canSelectMode(state, false))
        assertFalse(ReadAloudParameterRules.canSelectMode(state, true))
        assertFalse(ReadAloudParameterRules.canSelectMode(state.copy(multiVoice = false), true))
    }

    @Test
    fun `同模式或切换中不会发重复模式请求`() = runTest {
        val state = ReadAloudParameterState(multiVoiceSupported = true)
        assertFalse(ReadAloudParameterRules.canSelectMode(state, false))
        assertTrue(ReadAloudParameterRules.canSelectMode(state, true))
        assertFalse(ReadAloudParameterRules.canSelectMode(state.copy(modeChanging = true), true))
        assertFalse(ReadAloudParameterRules.canSelectMode(state.copy(submitting = true), true))
    }

    @Test
    fun `取消滑条手势会恢复草稿且迟到完成回调不能提交`() = runTest {
        val gesture = ReadAloudParameterGesture()
        gesture.begin()
        gesture.preview()
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.finish())
        assertEquals(ReadAloudParameterGestureResult.RESTORE, gesture.cancel())
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.finish())
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.release())
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.cancel())
    }

    @Test
    fun `滑条成功释放与完成回调无论先后都只提交一次`() = runTest {
        val gesture = ReadAloudParameterGesture()
        gesture.begin()
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.finish())
        assertEquals(ReadAloudParameterGestureResult.COMMIT, gesture.release())
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.finish())
        gesture.begin()
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.release())
        assertEquals(ReadAloudParameterGestureResult.COMMIT, gesture.finish())
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.release())
    }

    @Test
    fun `无指针的无障碍调值可提交并等待下次预览后再提交`() = runTest {
        val gesture = ReadAloudParameterGesture()
        gesture.preview()
        assertEquals(ReadAloudParameterGestureResult.COMMIT, gesture.finish())
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.finish())
        gesture.preview()
        assertEquals(ReadAloudParameterGestureResult.COMMIT, gesture.finish())
    }

    @Test
    fun `取消后开始新手势不会沿用上次的提交与取消状态`() = runTest {
        val gesture = ReadAloudParameterGesture()
        gesture.begin()
        assertEquals(ReadAloudParameterGestureResult.RESTORE, gesture.cancel())
        gesture.begin()
        gesture.preview()
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.finish())
        assertEquals(ReadAloudParameterGestureResult.COMMIT, gesture.release())
    }

    @Test
    fun `取消中的迟到预览被拒绝并在指针结束后允许键盘调值`() = runTest {
        val gesture = ReadAloudParameterGesture()
        gesture.begin()
        assertEquals(ReadAloudParameterGestureResult.RESTORE, gesture.cancel())
        assertFalse(gesture.preview())
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.finish())
        assertEquals(ReadAloudParameterGestureResult.NONE, gesture.release())
        assertTrue(gesture.preview())
        assertEquals(ReadAloudParameterGestureResult.COMMIT, gesture.finish())
    }

    @Test
    fun `倒计时变化不覆盖用户正在编辑的输入但新会话应新建草稿`() = runTest {
        val state = ReadAloudParameterState(sessionKey = "book-a:engine-a", timerMinutes = 10)
        val draft = ReadAloudParameterDraft.from(state).copy(chaptersInput = "99", minutesInput = "bad")
        assertNull(ReadAloudParameterRules.minutes(draft.minutesInput))
        assertNull(ReadAloudParameterRules.chapters(draft.chaptersInput, state.copy(chapterCount = 4)))
        assertEquals("bad", draft.minutesInput)
        assertNotNull(ReadAloudParameterRules.minutes(
            ReadAloudParameterDraft.from(state.copy(sessionKey = "book-b:engine-a", timerMinutes = 15)).minutesInput))
    }
}
