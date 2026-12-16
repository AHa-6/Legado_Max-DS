package io.legado.app.help.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheQualityCheckerTest {
    @Test
    fun `有效字数排除空白与零宽字符并按Unicode字符计数`() {
        assertEquals(3, CacheQualityChecker.effectiveCharacterCount("甲 \n\t\u00a0\u3000\u200b\u200d\ufeff乙😀"))
    }

    @Test
    fun `阈值包含六百字且长正文不标为过短`() {
        val checker = CacheQualityChecker(CacheQualitySettings(regexRules = ""))
        assertTrue(checker.inspect("文".repeat(600)).tooShort)
        assertFalse(checker.inspect("文".repeat(601)).suspicious)
        assertTrue(checker.inspect(" \u200b").tooShort)
    }

    @Test
    fun `多条正则保留命中规则与片段且不受字数限制`() {
        val checker = CacheQualityChecker(CacheQualitySettings(10, "(?i)error code: \\d+\n请求失败\n"))
        val result = checker.inspect("正文".repeat(100) + "ERROR CODE: 503，请求失败")
        assertFalse(result.tooShort)
        assertEquals(listOf("ERROR CODE: 503", "请求失败"), result.matches.map { it.text })
        assertTrue(result.suspicious)
    }

    @Test
    fun `默认规则识别获取正文失败而普通长正文不会因提到失败就命中`() {
        val checker = CacheQualityChecker(CacheQualitySettings())
        assertTrue(checker.inspect("获取正文失败\nHTTP 503").matches.isNotEmpty())
        assertTrue(checker.inspect("错误码：403 禁止访问").matches.isNotEmpty())
        assertFalse(checker.inspect("他说这次请求失败了。".repeat(100)).suspicious)
    }

    @Test
    fun `无效正则报告原始行号而空行忽略`() {
        assertEquals(3, CacheQualityChecker.invalidRuleLine("正常\n\n["))
        assertNull(CacheQualityChecker.invalidRuleLine("\n(?i)error\n请求失败"))
    }
}
