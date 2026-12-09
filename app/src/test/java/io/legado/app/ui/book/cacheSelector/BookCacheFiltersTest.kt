package io.legado.app.ui.book.cacheSelector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 仅保留测试源；本任务按授权不运行 JVM。 */
class BookCacheFiltersTest {
    private fun cached(
        url: String,
        name: String,
        author: String = "Author",
        group: Long = 0L,
        tags: String? = null,
        selected: Boolean = false
    ) = BookCacheItem(
        bookUrl = url,
        name = name,
        author = author,
        coverPath = null,
        sourceOrigin = "",
        group = group,
        customTag = tags,
        cacheSize = 1024L,
        formattedSize = "1 KB",
        isSelected = selected
    )

    @Test
    fun `书名作者忽略大小写且关键词两端空格不改变结果`() {
        val books = listOf(cached("a", "Moon"), cached("b", "River", author = "Moon Writer"))
        assertEquals(listOf("a", "b"), filterBookCacheItems(books, "  MOON  ", null, 3L, null).map { it.bookUrl })
    }

    @Test
    fun `搜索分组标签按与叠加且标签按完整值匹配`() {
        val books = listOf(
            cached("a", "Moon", group = 1L, tags = "玄幻,Fantasy"),
            cached("b", "Moon", group = 2L, tags = "Fantasy"),
            cached("c", "Moon", group = 1L, tags = "FantasyWorld")
        )
        assertEquals(listOf("a"), filterBookCacheItems(books, "moon", 1L, 3L, "fantasy").map { it.bookUrl })
    }

    @Test
    fun `未分组仅检查用户分组位且不受内置标志影响`() {
        val books = listOf(cached("a", "A", group = Long.MIN_VALUE), cached("b", "B", group = 1L))
        assertEquals(listOf("a"), filterBookCacheItems(books, "", GROUP_FILTER_NONE, 3L, null).map { it.bookUrl })
    }

    @Test
    fun `筛选和空结果不修改任何已选书籍`() {
        val books = listOf(cached("a", "A", selected = true), cached("b", "B"))
        assertTrue(filterBookCacheItems(books, "missing", null, 0L, null).isEmpty())
        assertTrue(books.first().isSelected)
        assertFalse(books.last().isSelected)
        assertEquals(books, filterBookCacheItems(books, " ", null, 0L, null))
    }

    @Test
    fun `当前结果批选按稳定id且保留筛选外选择`() {
        val books = listOf(cached("a", "Same", selected = true), cached("b", "Same"), cached("c", "Other"))
        val selected = updateBookCacheSelection(books, setOf("b"), true)
        assertEquals(listOf(true, true, false), selected.map { it.isSelected })
        val deselected = updateBookCacheSelection(selected.reversed(), setOf("b"), false)
        assertEquals(setOf("a"), deselected.filter { it.isSelected }.map { it.bookUrl }.toSet())
        assertEquals(books, updateBookCacheSelection(books, emptySet(), true))
    }
}