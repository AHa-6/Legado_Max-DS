package io.legado.app.help.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheQualityCheckerTest {
    @Test
    fun `异常提示只加在阅读排版副本中且空正文也能显示`() {
        val original = BookContent(false, listOf("原始内容"), null)
        val hint = "本次正文不计入缓存。"
        assertEquals(listOf(hint, "原始内容"), original.withCacheNotice(hint).textList)
        assertEquals(listOf("原始内容"), original.textList)
        assertTrue(original === original.withCacheNotice(null))
        val blank = original.copy(textList = emptyList())
        assertEquals(listOf(hint), blank.withCacheNotice(hint).textList)
    }

    @Test
    fun `默认手动且自动只清理空正文和启用规则的有效命中`() {
        val manual = CacheQualitySettings()
        assertFalse(manual.autoClear)
        val auto = manual.copy(autoClear = true)
        fun eligible(settings: CacheQualitySettings, text: String): Boolean {
            val result = CacheQualityChecker(settings).inspect(text)
            return settings.shouldAutoClear(CacheQualityIssue(
                effectiveCharacterCount = result.effectiveCharacterCount,
                tooShort = result.tooShort,
                matches = result.matches,
            ))
        }
        assertFalse(eligible(manual, "获取正文失败"))
        assertFalse(eligible(manual, ""))
        assertTrue(eligible(auto, " \n\u200b"))
        assertTrue(eligible(auto, "错误码：503"))
        assertFalse(eligible(auto, "本章完。"))
        assertFalse(eligible(auto, "字".repeat(600)))
        val custom = CacheQualitySettings(0, listOf(
            CacheQualityRule(1, "已停用", enabled = false),
            CacheQualityRule(2, "请稍后再试"),
            CacheQualityRule(3, "^"),
        ), autoClear = true)
        assertTrue(eligible(custom, "请稍后再试"))
        assertFalse(eligible(custom, "已停用"))
        assertFalse(eligible(custom, "合法正文"))
    }

    @Test
    fun `下载写入前与已缓存正文采用同一自动清理条件`() {
        val manual = CacheQualitySettings(600, listOf(
            CacheQualityRule(1, "错误提示"),
            CacheQualityRule(2, "停用", enabled = false),
            CacheQualityRule(3, "^\\s*"),
        ))
        val auto = manual.copy(autoClear = true)
        assertFalse(manual.shouldDiscardDownload("错误提示"))
        assertTrue(auto.shouldDiscardDownload(" \u200B"))
        assertTrue(auto.shouldDiscardDownload("正文".repeat(400) + "错误提示"))
        assertFalse(auto.shouldDiscardDownload("  短章"))
        assertFalse(auto.shouldDiscardDownload("停用"))
    }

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
    fun `旧配置按非空行转成独立规则并能保留相同表达式`() {
        val rules = CacheQualitySettings(0, "  [甲乙] \r\n\n[甲乙]\n失败").rules
        assertEquals(listOf("[甲乙]", "[甲乙]", "失败"), rules.map { it.pattern })
        assertEquals(3, rules.map { it.id }.distinct().size)
        assertTrue(rules.all { it.enabled })
        assertTrue(CacheQualitySettings(0, "").rules.isEmpty())
    }

    @Test
    fun `保存后逐条恢复名称与开关且仅启用项进入报告`() {
        val rules = listOf(
            CacheQualityRule(1, "错误码：\\d+", "错误码"),
            CacheQualityRule(2, "请求失败", "已停用", enabled = false),
            CacheQualityRule(3, "请重试", "重试提示"),
        )
        val saved = CacheQualitySettings(0, rules)
        val restored = CacheQualitySettings(0, saved.regexRules)
        assertEquals(rules, restored.rules)
        val checker = CacheQualityChecker(restored)
        val matches = checker.inspect("请求失败，错误码：403，请重试").matches
        assertEquals(listOf("错误码", "重试提示"), matches.map { it.name })
        assertEquals(listOf("错误码：403", "请重试"), matches.map { it.text })
        assertEquals(rules.first().pattern, matches.first().rule)
        assertFalse(checker.inspect("请求失败").suspicious)
        val empty = CacheQualitySettings(2, emptyList())
        assertTrue(CacheQualitySettings(2, empty.regexRules).rules.isEmpty())
        assertTrue(CacheQualityChecker(empty).inspect("正文").tooShort)
        assertFalse(CacheQualityChecker(empty).inspect("获取正文失败").suspicious)
    }

    @Test
    fun `首个空匹配不遮住后续非空命中且只有空匹配仍不自动清理`() {
        val settings = CacheQualitySettings(0, listOf(
            CacheQualityRule(1, "^|错误提示"),
        ), autoClear = true)
        val content = "说明：错误提示"
        val result = CacheQualityChecker(settings).inspect(content)
        assertEquals("错误提示", result.matches.single().text)
        assertTrue(settings.shouldDiscardDownload(content))
        assertTrue(settings.shouldAutoClear(CacheQualityIssue(
            effectiveCharacterCount = result.effectiveCharacterCount,
            matches = result.matches,
        )))
        val emptyOnly = CacheQualitySettings(0, listOf(
            CacheQualityRule(1, "^"),
        ), autoClear = true)
        assertFalse(emptyOnly.shouldDiscardDownload("正常短章"))
        assertFalse(settings.copy(autoClear = false).shouldDiscardDownload("错误提示"))
    }

    @Test
    fun `长空白前缀不会让有效命中在报告截断后被当作空白`() {
        val settings = CacheQualitySettings(0, listOf(
            CacheQualityRule(1, "[\\s\\S]*错误提示"),
        ), autoClear = true)
        val content = " \n".repeat(100) + "错误提示"
        val result = CacheQualityChecker(settings).inspect(content)
        assertEquals("错误提示", result.matches.single().text)
        assertTrue(settings.shouldDiscardDownload(content))
        assertTrue(settings.shouldAutoClear(CacheQualityIssue(
            effectiveCharacterCount = result.effectiveCharacterCount,
            matches = result.matches,
        )))
        val whitespaceOnly = CacheQualitySettings(0, listOf(
            CacheQualityRule(1, "[ \\n]+"),
        ), autoClear = true)
        assertFalse(whitespaceOnly.shouldDiscardDownload(content))
    }
}
