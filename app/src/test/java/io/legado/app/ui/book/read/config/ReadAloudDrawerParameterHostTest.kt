package io.legado.app.ui.book.read.config

import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudDrawerParameterHostTest {
    private fun snapshot() = ReadAloudDrawerParameterSnapshot(
        bookUrl = "book-a", engineKey = "builtin", readerBookUrl = "book-a",
        activeBookUrl = "book-a", serviceRunning = true, paused = true,
        chapterIndex = 2, chapterCount = 8,
    )

    @Test
    fun `倒计时章节和暂停刷新保持草稿会话身份`() = runTest {
        var live = snapshot()
        val host = ReadAloudDrawerParameterHost({ live }) { _, _ -> }
        host.refresh()
        val first = host.state.value.sessionKey
        live = live.copy(chapterIndex = 3, timerMinutes = 9, paused = false)
        host.refresh()
        assertEquals(first, host.state.value.sessionKey)
    }

    @Test
    fun `提交前引擎改变拒绝旧草稿且切回也不复活旧身份`() = runTest {
        var live = snapshot()
        val writes = mutableListOf<ReadAloudDrawerParameterCommand>()
        val host = ReadAloudDrawerParameterHost({ live }) { command, _ -> writes += command }
        host.refresh()
        val oldKey = host.state.value.sessionKey
        live = live.copy(engineKey = "script:second")
        assertFalse(host.submit(oldKey, ReadAloudDrawerParameterCommand.Speed(false, 10)))
        live = snapshot()
        host.refresh()
        assertNotEquals(oldKey, host.state.value.sessionKey)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `切书后拒绝速度和默认定时偏好写入`() = runTest {
        var live = snapshot()
        var writes = 0
        val host = ReadAloudDrawerParameterHost({ live }) { _, _ -> writes++ }
        host.refresh()
        val key = host.state.value.sessionKey
        live = live.copy(activeBookUrl = "book-b", readerBookUrl = "book-b")
        assertFalse(host.submit(key, ReadAloudDrawerParameterCommand.Speed(true, 5)))
        assertFalse(host.submit(key, ReadAloudDrawerParameterCommand.DefaultTimer(20)))
        assertEquals(0, writes)
    }

    @Test
    fun `章节提交按最新进度复核上限而非面板旧值`() = runTest {
        var live = snapshot()
        var writes = 0
        val host = ReadAloudDrawerParameterHost({ live }) { _, _ -> writes++ }
        host.refresh()
        val key = host.state.value.sessionKey
        live = live.copy(chapterIndex = 7)
        assertFalse(host.submit(key, ReadAloudDrawerParameterCommand.Chapters(2)))
        assertTrue(host.submit(key, ReadAloudDrawerParameterCommand.Chapters(1)))
        assertEquals(1, writes)
    }

    @Test
    fun `已停止服务拒绝当前定时但默认值仅交给默认命令`() = runTest {
        val live = snapshot().copy(serviceRunning = false, activeBookUrl = null)
        val commands = mutableListOf<ReadAloudDrawerParameterCommand>()
        val host = ReadAloudDrawerParameterHost({ live }) { command, _ -> commands += command }
        host.refresh()
        val key = host.state.value.sessionKey
        assertFalse(host.submit(key, ReadAloudDrawerParameterCommand.Minutes(10)))
        assertTrue(host.submit(key, ReadAloudDrawerParameterCommand.DefaultTimer(10)))
        assertEquals(listOf(ReadAloudDrawerParameterCommand.DefaultTimer(10)), commands)
    }

    @Test
    fun `提交持有最新暂停意图且失败解除忙态以便重试`() = runTest {
        var fail = true
        val paused = mutableListOf<Boolean>()
        val host = ReadAloudDrawerParameterHost({ snapshot() }) { _, fresh ->
            if (fail) throw IllegalStateException("save failed")
            paused += fresh.paused
        }
        host.refresh()
        val key = host.state.value.sessionKey
        assertFalse(host.submit(key, ReadAloudDrawerParameterCommand.Speed(false, 20)))
        assertFalse(host.state.value.submitting)
        fail = false
        assertTrue(host.submit(key, ReadAloudDrawerParameterCommand.Speed(false, 20)))
        assertEquals(listOf(true), paused)
        assertNull(host.state.value.error)
    }

    @Test
    fun `取消读写透传并解除提交忙态`() = runTest {
        val host = ReadAloudDrawerParameterHost({ snapshot() }) { _, _ -> throw CancellationException("cancel") }
        host.refresh()
        try {
            host.submit(host.state.value.sessionKey, ReadAloudDrawerParameterCommand.Speed(false, 10))
            throw AssertionError("CancellationException expected")
        } catch (_: CancellationException) {
            assertFalse(host.state.value.submitting)
            assertNull(host.state.value.error)
        }
    }

    @Test
    fun `不支持多人时拒绝启用但允许退出旧多人值`() = runTest {
        var writes = 0
        val host = ReadAloudDrawerParameterHost({ snapshot().copy(multiVoiceSupported = false) }) { _, _ -> writes++ }
        host.refresh()
        val key = host.state.value.sessionKey
        assertFalse(host.submit(key, ReadAloudDrawerParameterCommand.Mode(true)))
        assertTrue(host.submit(key, ReadAloudDrawerParameterCommand.Mode(false)))
        assertEquals(1, writes)
    }
}


class ReadAloudDrawerParameterTargetTest {
    private val first = ReadAloudDrawerParameterSnapshot(
        bookUrl = "a", engineKey = "builtin|cache-v1", readerBookUrl = "a", activeBookUrl = "a",
        serviceRunning = true, paused = true, chapterIndex = 1, chapterCount = 5,
    )

    @Test
    fun `写边界相同目标不把倒计时章节和暂停变化当成切会话`() {
        assertTrue(first.sameTarget(first.copy(chapterIndex = 2, timerMinutes = 8, paused = false)))
    }

    @Test
    fun `写边界拒绝书引擎服务归属和服务启停变化`() {
        assertFalse(first.sameTarget(first.copy(bookUrl = "b")))
        assertFalse(first.sameTarget(first.copy(engineKey = "script:x|cache-v2")))
        assertFalse(first.sameTarget(first.copy(activeBookUrl = "b")))
        assertFalse(first.sameTarget(first.copy(serviceRunning = false, activeBookUrl = null)))
    }
}

class ReadAloudDrawerParameterRejectionTest {
    @Test
    fun `越界返回可展示的错误种类而不是把输入静默修正`() = runTest {
        val snapshot = ReadAloudDrawerParameterSnapshot("a", "builtin", "a", "a", true, true, 4, 5)
        val host = ReadAloudDrawerParameterHost({ snapshot }) { _, _ -> throw AssertionError("must not write") }
        host.refresh()
        assertFalse(host.submit(host.state.value.sessionKey, ReadAloudDrawerParameterCommand.Chapters(2)))
        assertEquals(ReadAloudDrawerParameterIssue.CHAPTERS_RANGE, host.state.value.issue)
    }
}


class ReadAloudDrawerParameterInvalidationTest {
    private val snapshot = ReadAloudDrawerParameterSnapshot("a", "builtin", "a", "a", true, true, 0, 5)

    @Test
    fun `旧回调得到会话变化反馈且不会执行写入`() = runTest {
        var live = snapshot
        var writes = 0
        val host = ReadAloudDrawerParameterHost({ live }) { _, _ -> writes++ }
        host.refresh()
        val oldKey = host.state.value.sessionKey
        live = live.copy(engineKey = "script:new")
        host.refresh()
        assertFalse(host.submit(oldKey, ReadAloudDrawerParameterCommand.Speed(false, 5)))
        assertEquals(ReadAloudDrawerParameterIssue.SESSION_CHANGED, host.state.value.issue)
        assertEquals(0, writes)
    }

    @Test
    fun `刷新失效不能在前一次写入未结束时释放提交锁`() = runTest {
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        var writes = 0
        val host = ReadAloudDrawerParameterHost({ snapshot }) { _, _ ->
            writes++
            started.complete(Unit)
            release.await()
        }
        host.refresh()
        val first = async {
            host.submit(host.state.value.sessionKey, ReadAloudDrawerParameterCommand.Speed(false, 5))
        }
        started.await()
        host.invalidate()
        assertTrue(host.state.value.submitting)
        assertFalse(host.submit("obsolete", ReadAloudDrawerParameterCommand.DefaultTimer(10)))
        release.complete(Unit)
        assertFalse(first.await())
        assertFalse(host.state.value.submitting)
        assertEquals(1, writes)
        host.refresh()
        assertTrue(host.state.value.sessionKey.isNotEmpty())
    }
}

class ReadAloudDrawerParameterBridgeRejectionTest {
    @Test
    fun `平台二次复核带回最新章节上限供界面提示`() = runTest {
        val first = ReadAloudDrawerParameterSnapshot("a", "builtin", "a", "a", true, true, 1, 5)
        val latest = first.copy(chapterIndex = 4)
        val host = ReadAloudDrawerParameterHost({ first }) { _, _ ->
            throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.CHAPTERS_RANGE, latest)
        }
        host.refresh()
        val key = host.state.value.sessionKey
        assertFalse(host.submit(key, ReadAloudDrawerParameterCommand.Chapters(3)))
        assertEquals(key, host.state.value.sessionKey)
        assertEquals(latest, host.state.value.snapshot)
        assertEquals(ReadAloudDrawerParameterIssue.CHAPTERS_RANGE, host.state.value.issue)
    }
}
