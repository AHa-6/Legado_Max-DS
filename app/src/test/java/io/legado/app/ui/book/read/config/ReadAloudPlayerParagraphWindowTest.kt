package io.legado.app.ui.book.read.config

import io.legado.app.service.ReadAloudProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadAloudPlayerParagraphWindowTest {
    @Test
    fun `封面摘要按NG规则归一空白并限制160字`() {
        assertEquals("第一段 第二句", readAloudPlayerPreviewText("  第一段\n\t第二句  "))
        assertEquals("甲".repeat(160), readAloudPlayerPreviewText("甲".repeat(200)))
    }
    @Test
    fun `中间段显示前一段当前段和后一段`() {
        val paragraphs = listOf(
            ReadAloudPlayerParagraph(0, "开篇"),
            ReadAloudPlayerParagraph(1, "上一段内容"),
            ReadAloudPlayerParagraph(2, "正在朗读"),
            ReadAloudPlayerParagraph(3, "下一段内容"),
            ReadAloudPlayerParagraph(4, "后续内容"),
        )

        assertEquals(
            ReadAloudPlayerParagraphWindow("上一段内容", "正在朗读", "下一段内容"),
            readAloudPlayerParagraphWindow(paragraphs, currentParagraph = 2, fallbackText = ""),
        )
    }

    @Test
    fun `章节首尾不虚构缺失的相邻段落`() {
        val paragraphs = listOf(
            ReadAloudPlayerParagraph(0, "首段"),
            ReadAloudPlayerParagraph(1, "尾段"),
        )

        assertEquals(
            ReadAloudPlayerParagraphWindow(null, "首段", "尾段"),
            readAloudPlayerParagraphWindow(paragraphs, currentParagraph = 0, fallbackText = ""),
        )
        assertEquals(
            ReadAloudPlayerParagraphWindow("首段", "尾段", null),
            readAloudPlayerParagraphWindow(paragraphs, currentParagraph = 1, fallbackText = ""),
        )
    }

    @Test
    fun `段落编号不是列表下标时按编号取邻段`() {
        val paragraphs = listOf(
            ReadAloudPlayerParagraph(10, "前文"),
            ReadAloudPlayerParagraph(20, "当前"),
            ReadAloudPlayerParagraph(30, "后文"),
        )
        assertEquals(
            ReadAloudPlayerParagraphWindow("前文", "当前", "后文"),
            readAloudPlayerParagraphWindow(paragraphs, currentParagraph = 20, fallbackText = ""),
        )
        assertEquals(1, readAloudPlayerParagraphListIndex(paragraphs, 20))
    }

    @Test
    fun `相同文本重复出现时以服务段落下标定位`() {
        val paragraphs = listOf(
            ReadAloudPlayerParagraph(10, "重复内容"),
            ReadAloudPlayerParagraph(20, "重复内容"),
        )
        val progress = ReadAloudProgress(3, 1, 2, ReadAloudProgress.Kind.PARAGRAPH)
        assertEquals(20, readAloudPlayerCurrentParagraph(paragraphs, progress, "重复内容"))
        assertEquals(-1, readAloudPlayerCurrentParagraph(paragraphs, null, "重复内容"))
    }

    @Test
    fun `朗读总数不匹配时只接受唯一文本回退`() {
        val paragraphs = listOf(ReadAloudPlayerParagraph(10, "上一段"), ReadAloudPlayerParagraph(20, "当前段内容"))
        val progress = ReadAloudProgress(3, 1, 7, ReadAloudProgress.Kind.PARAGRAPH)
        assertEquals(20, readAloudPlayerCurrentParagraph(paragraphs, progress, "当前段"))
        assertEquals(-1, readAloudPlayerCurrentParagraph(paragraphs, progress, "另一章内容"))
    }

    @Test
    fun `无法定位时不把旧段落当成当前上下文`() {
        val paragraphs = listOf(ReadAloudPlayerParagraph(0, "旧章内容"))
        assertEquals(
            ReadAloudPlayerParagraphWindow(null, "新章服务快照", null),
            readAloudPlayerParagraphWindow(paragraphs, currentParagraph = -1, fallbackText = "新章服务快照"),
        )
    }

    @Test
    fun `正文不可用时仍显示播放器已有当前文本`() {
        assertEquals(
            ReadAloudPlayerParagraphWindow(null, "服务快照文本", null),
            readAloudPlayerParagraphWindow(emptyList(), currentParagraph = -1, fallbackText = "服务快照文本"),
        )
    }
}
