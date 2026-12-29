package io.legado.app.ui.book.toc

import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadCatalogTest {
    @Test
    fun defaultAndUnknownStylesKeepFullPage() {
        assertEquals(ReadCatalogStyle.PAGE, ReadCatalogStyle.fromValue(null))
        assertEquals(ReadCatalogStyle.PAGE, ReadCatalogStyle.fromValue("unknown"))
        assertEquals(ReadCatalogStyle.PAGE, ReadCatalogStyle.fromValue("card"))
        assertEquals(listOf("page", "compactSide", "compactList"), ReadCatalogStyle.entries.map { it.value })
        ReadCatalogStyle.entries.forEach {
            assertEquals(it, ReadCatalogStyle.fromValue(it.value))
        }
    }

    @Test
    fun locateRequiresAnActualChapter() {
        val chapters = (0..3).map { BookChapter(url = "$it", index = it, isVolume = it < 2) }
        assertEquals(2, resolveTocChapter(chapters, 0, filtered = false)?.index)
        assertEquals(3, resolveTocChapter(chapters, 3, filtered = false)?.index)
        // 渐进目录还没加载到正文时不能把定位请求消耗在卷头上。
        assertEquals(null, resolveTocChapter(chapters.take(2), 0, filtered = false))
        assertEquals(null, resolveTocChapter(chapters.take(3), 3, filtered = false))
    }

    @Test
    fun searchHitsDoNotInheritMissingVolumeHeaders() {
        // 只命中第一卷的标题和第二卷的正文，不能把后者当成第一卷的子章节。
        val hits = listOf(
            BookChapter(url = "0", index = 0, isVolume = true),
            BookChapter(url = "3", index = 3),
        )
        assertEquals(null, resolveTocChapter(hits, 0, filtered = true))
        assertEquals(null, resolveTocChapter(hits, 1, filtered = true))
        assertEquals(3, resolveTocChapter(hits, 3, filtered = true)?.index)
        val ascending = visibleTocChapters(hits, listOf(0), descending = false, filtered = true)
        val descending = visibleTocChapters(hits, listOf(0), descending = true, filtered = true)
        assertEquals(listOf(0, 3), ascending.map { it.index })
        assertEquals(listOf(3, 0), descending.map { it.index })
    }

    @Test
    fun descendingKeepsHeadersBeforeTheirChaptersAndNeverRenumbers() {
        val chapters = (0..7).map { BookChapter(url = "$it", index = it, isVolume = it == 2 || it == 5) }
        val reversed = visibleTocChapters(chapters, emptyList(), descending = true)
        assertEquals(listOf(5, 7, 6, 2, 4, 3, 1, 0), reversed.map { it.index })
        val folded = visibleTocChapters(chapters, listOf(5), descending = true)
        assertEquals(listOf(5, 2, 4, 3, 1, 0), folded.map { it.index })
        assertEquals((0..7).toList(), chapters.map { it.index })
        assertEquals(listOf(0, 1, 2, 5, 6, 7), visibleTocChapters(chapters, listOf(2), false).map { it.index })
    }
}
