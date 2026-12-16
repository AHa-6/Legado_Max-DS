package io.legado.app.help.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CacheQualityReportStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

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
