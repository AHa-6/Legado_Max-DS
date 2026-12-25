package io.legado.app.help.book

import io.legado.app.utils.MD5Utils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CacheQualityReportStoreTest {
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
