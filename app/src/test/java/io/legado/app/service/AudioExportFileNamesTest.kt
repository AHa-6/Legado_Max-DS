package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AudioExportFileNamesTest {
    @Test
    fun `single track uses book and author without chapter`() {
        assertEquals(listOf("夜曲 作者：周杰伦"), names("夜曲", "周杰伦", "夜曲 高清版"))
    }

    @Test
    fun `multiple tracks include distinct chapter names`() {
        assertEquals(listOf("专辑 第一首 作者：歌手", "专辑 第二首 作者：歌手"),
            names("专辑", "歌手", "第一首", "第二首"))
    }

    @Test
    fun `book prefix with brackets and episode suffix is removed`() {
        assertEquals(listOf("三体 第1集 作者：刘慈欣", "三体 第2集 作者：刘慈欣"),
            names("三体", "刘慈欣", "《三体》第1集", "三体第2集"))
    }

    @Test
    fun `book suffix separated from chapter is removed`() {
        assertEquals(listOf("三体 第一集 作者：刘慈欣", "三体 第二集 作者：刘慈欣"),
            names("三体", "刘慈欣", "第一集 - 三体", "第二集 - 三体"))
    }

    @Test
    fun `book name that is merely part of a word is retained`() {
        assertEquals(listOf("爱 爱情故事 作者：歌手", "爱 热爱 作者：歌手"),
            names("爱", "歌手", "爱情故事", "热爱"))
    }

    @Test
    fun `empty and book-only chapters get stable directory numbers`() {
        assertEquals(listOf("三体 1 作者：刘慈欣", "三体 2 作者：刘慈欣"),
            names("三体", "刘慈欣", "三体", ""))
    }

    @Test
    fun `duplicates after safe filename mapping are disambiguated`() {
        assertEquals(listOf("专辑 A／B（1） 作者：歌手", "专辑 A／B（2） 作者：歌手"),
            names("专辑", "歌手", "A/B", "A／B"))
    }

    @Test
    fun `generated numbers cannot steal another original chapter name`() {
        assertEquals(listOf("专辑 同名（1-2） 作者：歌手", "专辑 同名（2） 作者：歌手", "专辑 同名（1） 作者：歌手"),
            names("专辑", "歌手", "同名", "同名", "同名（1）"))
    }

    @Test
    fun `case insensitive filesystems cannot overwrite tracks`() {
        val result = names("专辑", "歌手", "Song", "song")
        assertEquals(2, result.map { it.lowercase(Locale.ROOT) }.toSet().size)
        assertEquals("专辑 Song（1） 作者：歌手", result[0])
        assertEquals("专辑 song（2） 作者：歌手", result[1])
    }

    @Test
    fun `partial cache still uses names computed from whole directory`() {
        val fullDirectory = names("专辑", "歌手", "第一首", "第二首", "第三首")
        // 只导出第二首时仍取完整目录中的名称，不能把单个缓存当成单曲书。
        assertEquals("专辑 第二首 作者：歌手", fullDirectory[1])
    }

    @Test
    fun `missing author and missing book produce safe nonempty names`() {
        assertEquals(listOf("audio"), names(" ", " ", "章节"))
        assertTrue(AudioExportFileNames.create("专辑", "歌手", emptyList()).isEmpty())
    }

    @Test
    fun `chapter qualifiers keep their balanced brackets`() {
        assertEquals(listOf("专辑 同名（1） 作者：歌手", "专辑 第二集（下） 作者：歌手"),
            names("专辑", "歌手", "同名（1）", "第二集（下）"))
    }

    @Test
    fun `long unicode components keep authors and fit a filesystem filename`() {
        val result = names("书名".repeat(100), "作者".repeat(50), "曲目😀".repeat(100), "曲目😀".repeat(100))
        assertEquals(2, result.toSet().size)
        result.forEach { name ->
            assertTrue(name.toByteArray(Charsets.UTF_8).size <= 240)
            assertTrue(name.contains(" 作者："))
            assertEquals(name, String(name.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
        }
    }

    @Test
    fun `free output name retains the requested book chapter and author`() {
        val stem = "专辑 第一首 作者：歌手"
        assertEquals("$stem.mp3", AudioExportFileNames.available(stem, "mp3") { false })
    }

    @Test
    fun `existing output names get a free number without replacing old files`() {
        val stem = "专辑 Song 作者：歌手"
        val existing = setOf("专辑 song 作者：歌手.mp3", "专辑 song 作者：歌手（2）.mp3")
        val result = AudioExportFileNames.available(stem, "mp3") {
            it.lowercase(Locale.ROOT) in existing
        }
        assertEquals("$stem（3）.mp3", result)
        assertEquals(2, existing.size)
    }

    @Test
    fun `numbered output names remain within the byte limit with unicode`() {
        val stem = names("书名".repeat(100), "作者".repeat(50),
            "曲目😀".repeat(100), "另一曲目😀".repeat(100)).first()
        assertTrue(stem.contains("😀"))
        assertTrue(stem.toByteArray(Charsets.UTF_8).size >= 235)
        val first = AudioExportFileNames.available(stem, "mp3") { false }
        val numbered = AudioExportFileNames.available(stem, "mp3") { it == first }
        assertTrue(numbered != first)
        assertTrue(numbered.endsWith("（2）.mp3"))
        assertTrue(numbered.toByteArray(Charsets.UTF_8).size <= 255)
        assertEquals(numbered, String(numbered.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
    }

    private fun names(book: String, author: String, vararg titles: String): List<String> =
        AudioExportFileNames.create(book, author, titles.toList())
}
