package io.legado.app.ui.config.detailpage

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class DetailHtmlSnippetTest {
    @Test
    fun `光标插入只改指定位置且保留空白与换行`() {
        val original = "<p>原文</p>\n  "
        val result = insertDetailHtmlSnippet(TextFieldValue(original, TextRange(3)), "{{name}}")
        assertEquals("<p>{{name}}原文</p>\n  ", result.text)
        assertEquals(TextRange(11), result.selection)
        assertNull(result.composition)
    }

    @Test
    fun `正向反向选区均只替换选中文字`() {
        val original = "前文\n旧内容\n后文"
        for (selection in listOf(TextRange(3, 6), TextRange(6, 3))) {
            val result = insertDetailHtmlSnippet(TextFieldValue(original, selection), "新片段")
            assertEquals("前文\n新片段\n后文", result.text)
            assertEquals(TextRange(6), result.selection)
        }
    }

    @Test
    fun `中文组合输入原文不丢失且插入后结束旧组合`() {
        val value = TextFieldValue("<p>中文</p>", TextRange(5), TextRange(3, 5))
        val result = insertDetailHtmlSnippet(value, "{{author}}")
        assertEquals("<p>中文{{author}}</p>", result.text)
        assertEquals(TextRange(15), result.selection)
        assertNull(result.composition)
    }

    @Test
    fun `同文档同步保持选区与输入组合不变`() {
        val value = TextFieldValue("编辑中", TextRange(1, 3), TextRange(0, 3))
        assertSame(value, syncDetailHtmlEditor(value, value.text))
    }

    @Test
    fun `恢复不同文档时不用旧选区或输入组合`() {
        val value = TextFieldValue("旧文档", TextRange(0, 3), TextRange(0, 3))
        val result = syncDetailHtmlEditor(value, "恢复的HTML")
        assertEquals("恢复的HTML", result.text)
        assertEquals(TextRange(result.text.length), result.selection)
        assertNull(result.composition)
    }

    @Test
    fun `字段富文本与主题片段标注实际使用位置且不伪造回调`() {
        val fields = detailHtmlSnippets(DetailHtmlAssistCategory.FIELDS)
        assertEquals(31, fields.size)
        assertEquals("{{name}}", fields.single { it.key == "name" }.code)
        assertEquals("window.bookData.introHtml", fields.single { it.key == "introHtml" }.code)
        assertEquals("window.bookData.authorWorks", fields.single { it.key == "authorWorks" }.code)
        val actions = detailHtmlSnippets(DetailHtmlAssistCategory.ACTIONS)
        assertEquals(17, actions.size)
        assertTrue(actions.single { it.key == "startRead" }.code.contains("AppBookInfo.startRead()"))
        val originalIntro = actions.single { it.key == "onButtonClick" }.code
        assertTrue(originalIntro.contains("window.bookData.introHtml"))
        assertFalse(originalIntro.contains("AppBookInfo.onButtonClick("))
        val theme = detailHtmlSnippets(DetailHtmlAssistCategory.THEME)
        assertEquals(6, theme.size)
        assertTrue(theme.all { it.code == "var(${it.key})" })
        for (category in DetailHtmlAssistCategory.entries) {
            val snippets = detailHtmlSnippets(category)
            assertEquals(snippets.size, snippets.map { it.key }.distinct().size)
        }
    }
}
