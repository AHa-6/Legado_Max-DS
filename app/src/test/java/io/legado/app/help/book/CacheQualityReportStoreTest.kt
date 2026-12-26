package io.legado.app.help.book

import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.CacheBatch
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CacheQualityReportStoreTest {
    @Test
    fun `未入队时主动停止目录准备也检查已有缓存但只读请求不触发`() {
        val reading = CacheBatch(Any())
        reading.stop(byUser = true)
        assertFalse(reading.takeCheck())

        val preparing = CacheBatch(Any())
        preparing.stop(byUser = true)
        preparing.stop(byUser = false)
        assertTrue(preparing.takeCheck(stoppedDuringPreparation = true))
        assertFalse(preparing.takeCheck())

        val queued = CacheBatch(Any())
        queued.enqueue()
        queued.stop(byUser = true)
        assertTrue(queued.takeCheck(stoppedDuringPreparation = true))
        assertFalse(queued.takeCheck()) // 同一本书原有队列和未入队范围只检查一次。
    }

    @Test
    fun `停止后取消重试但必须等最后一次写入结束才检查本书`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val batch = CacheBatch(Any())
        val other = CacheBatch(Any())
        val dir = folder.newFolder("stopped")
        val file = dir.resolve("1.nb")
        val text = "错误码：503"
        val issue = CacheQualityIssue(fileName = file.name, contentHash = MD5Utils.md5Encode(text))
        var retries = 0
        var checks = 0
        fun finish(stopped: Boolean) {
            assertTrue(stopped)
            if (batch.takeCheck()) {
                checks++
                assertTrue(issue.deleteIfUnchanged(dir) { !batch.hasTasks })
            }
        }
        batch.enqueue()
        other.enqueue()
        batch.start(Coroutine.async(this, dispatcher, CoroutineStart.LAZY, dispatcher) {
            // 测试调度器推进虚拟时间，模拟取消后仍在执行的文件写入。
            withContext(NonCancellable) {
                delay(2000)
                savePendingChapter(file, text) { false }
            }
        }, ::finish)
        batch.start(Coroutine.async(this, dispatcher, CoroutineStart.LAZY, dispatcher) {
            delay(1000)
            retries++
        }, ::finish)
        testScheduler.runCurrent()
        batch.stop(byUser = true)
        batch.stop(byUser = false) // 服务销毁不能撤销已请求的检查。
        testScheduler.runCurrent()
        assertTrue(batch.hasTasks)
        assertFalse(batch.takeCheck())
        assertEquals(0, checks)
        assertFalse(other.stopped)
        other.stop(byUser = true)
        assertTrue(other.takeCheck()) // 没有在途写入的书不必等另一本。
        testScheduler.advanceUntilIdle()
        assertFalse(batch.hasTasks)
        assertFalse(file.exists())
        assertEquals(1, checks)
        assertFalse(batch.takeCheck())
        assertEquals(0, retries)
    }

    @Test
    fun `内部结束不清理且快速重开不会把旧批次取消当作重试`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val batch = CacheBatch(Any())
        batch.enqueue()
        batch.stop(byUser = false)
        assertFalse(batch.takeCheck())
        batch.enqueue()
        var oldStopped = false
        batch.start(Coroutine.async(this, dispatcher, CoroutineStart.LAZY, dispatcher) {
            delay(1000)
        }) { oldStopped = it }
        testScheduler.runCurrent()
        batch.stop(byUser = true)
        batch.enqueue()
        assertTrue(batch.draining)
        testScheduler.advanceUntilIdle()
        assertTrue(oldStopped)
        assertFalse(batch.draining)
        assertFalse(batch.stopped)
        assertTrue(batch.checkPending)
    }

    @Test
    fun `批量异常保留到任务结束且不覆盖并发写入的正常缓存`() {
        val dir = folder.newFolder("batch")
        val file = dir.resolve("00001-test.nb")
        val content = "错误码：503"
        val issue = CacheQualityIssue(fileName = file.name, contentHash = MD5Utils.md5Encode(content))
        assertTrue(savePendingChapter(file, content) { false })
        assertFalse(issue.deleteIfUnchanged(dir) { false })
        assertEquals(content, file.readText())
        assertTrue(issue.deleteIfUnchanged(dir) { true })
        // 旧清单还指向另一份有效文件，或在请求期间已经写入同名文件。
        assertFalse(savePendingChapter(file, content) { true })
        assertFalse(file.exists())
        file.writeText("正常正文")
        assertFalse(savePendingChapter(file, content) { false })
        assertEquals("正常正文", file.readText())
    }

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `自动清理只删除仍一致的正文且任务开始或设置改变时保留文件`() {
        val dir = folder.newFolder("book")
        val file = dir.resolve("00001-test.nb").apply { writeText("错误码：403") }
        val issue = CacheQualityIssue(
            fileName = file.name,
            contentHash = MD5Utils.md5Encode(file.readText()),
        )
        assertFalse(issue.deleteIfUnchanged(dir) { false })
        assertTrue(file.isFile)
        file.writeText("后来重新下载的正文")
        assertFalse(issue.deleteIfUnchanged(dir) { true })
        assertEquals("后来重新下载的正文", file.readText())
        file.writeText("错误码：403")
        assertTrue(issue.deleteIfUnchanged(dir) { true })
        assertFalse(file.exists())
        assertFalse(issue.deleteIfUnchanged(dir) { true })
    }

    @Test
    fun `逐章清理后中断只移除本书已删文件且保留未扫描章节和失败记录`() {
        val file = folder.newFile("partial.json").apply { delete() }
        val store = CacheQualityReportStore(file)
        val first = CacheQualityIssue(bookUrl = "a", chapterUrl = "1", fileName = "1.nb")
        val other = first.copy(bookUrl = "b")
        val next = first.copy(chapterUrl = "2", fileName = "2.nb")
        val failed = CacheQualityFailure(bookUrl = "a", chapterUrl = "1")
        store.checked(CacheQualityCheck("a"), listOf(first, next))
        store.checked(CacheQualityCheck("b"), listOf(other))
        store.recordFailure(failed)
        val check = CacheQualityCheck("a", checkedChapters = 1, autoCleared = 1)
        store.partiallyCleared(check, setOf("1.nb"))
        val report = CacheQualityReportStore(file).snapshot()
        assertEquals(setOf(next, other), report.issues.toSet())
        assertEquals(listOf(failed), report.failures)
        assertEquals(1, report.checks.single { it.bookUrl == "a" }.autoCleared)
    }

    @Test
    fun `旧报告默认为手动且自动清理数只反映每本书最近的检查`() {
        val file = folder.newFile("quality.json")
        file.writeText("""{"checks":[{"bookUrl":"a","settings":{"shortChapterThreshold":600}}]}""")
        val store = CacheQualityReportStore(file)
        val old = store.snapshot().checks.single()
        assertFalse(old.settings.autoClear)
        assertEquals(0, old.autoCleared)
        store.recordFailure(CacheQualityFailure(bookUrl = "a", chapterUrl = "failed"))
        store.checked(old.copy(settings = old.settings.copy(autoClear = true), autoCleared = 2), emptyList())
        val saved = CacheQualityReportStore(file).snapshot()
        assertTrue(saved.checks.single().settings.autoClear)
        assertEquals(2, saved.checks.single().autoCleared)
        assertEquals(1, saved.failures.size)
        store.checked(old, emptyList())
        assertEquals(0, store.snapshot().checks.single().autoCleared)
    }

    @Test
    fun `请求失败落盘且重启后可回看并由成功重试清除`() {
        val file = folder.newFile("report.json").apply { delete() }
        val store = CacheQualityReportStore(file)
        val failure = CacheQualityFailure(bookUrl = "a", chapterUrl = "chapter", attempts = 3, message = "503")
        store.recordFailure(failure)
        store.recordFailure(failure.copy(message = "timeout"))
        val reopened = CacheQualityReportStore(file)
        assertEquals(1, reopened.snapshot().failures.size)
        assertEquals("timeout", reopened.snapshot().failures.single().message)
        reopened.clearFailure("a", "chapter")
        assertTrue(CacheQualityReportStore(file).snapshot().failures.isEmpty())
    }

    @Test
    fun `重查替换本书结果不丢别的书且清理正文不清除失败记录`() {
        val file = folder.newFile("report.json").apply { delete() }
        val store = CacheQualityReportStore(file)
        val a = CacheQualityIssue(bookUrl = "a", chapterUrl = "1")
        val b = CacheQualityIssue(bookUrl = "b", chapterUrl = "1")
        store.checked(CacheQualityCheck(bookUrl = "a"), listOf(a))
        store.checked(CacheQualityCheck(bookUrl = "b"), listOf(b))
        store.recordFailure(CacheQualityFailure(bookUrl = "a", chapterUrl = "1"))
        store.checked(CacheQualityCheck(bookUrl = "b"), emptyList())
        assertEquals(listOf(a), store.snapshot().issues)
        store.removeIssues(setOf(a.id))
        assertTrue(store.snapshot().issues.isEmpty())
        assertEquals(1, store.snapshot().failures.size)
    }
}
