package io.legado.app.ui.book.read.config

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.domain.model.ReadAloudParagraph
import io.legado.app.service.ReadAloudProgress
import io.legado.app.help.ai.TtsCastChapterIdentity
import io.legado.app.help.ai.TtsCastFingerprint
import io.legado.app.help.ai.TtsCastManualChapterIdentity
import io.legado.app.help.ai.TtsCastSegmentKey
import org.junit.Assert.*
import org.junit.Test

/** 当前行高亮只按朗读服务发布的真实字符坐标计算，不按时长或列表顺序估算。 */
class ReadAloudPlayerAttributionTest {
    private fun segment(index: Int, start: Int, text: String) = ReadAloudPlayerTextSegment(
        key = TtsCastSegmentKey(index, index, start, TtsCastFingerprint.text(text)),
        text = text,
        isDialogue = true,
        speakerName = if (index == 0) "甲" else "乙",
        source = ReadAloudPlayerAttributionSource.LOCAL,
        voiceId = "voice-$index",
    )

    @Test fun `段内实际进度定位同段中的具体重复对白`() {
        val paragraph = ReadAloudPlayerParagraph(
            id = 0,
            text = "“好。”“好。”",
            chapterPosition = 100,
            segments = listOf(segment(0, 1, "好。"), segment(1, 5, "好。")),
        )
        val progress = ReadAloudProgress(8, 0, 1, ReadAloudProgress.Kind.PARAGRAPH,
            characterPosition = 107, characterTotal = 300)
        assertEquals(paragraph.segments[1].key,
            readAloudPlayerCurrentSegment(listOf(paragraph), progress, displayedChapterIndex = 8))
    }

    @Test fun `缺少专属音色时正文显示当前解析的本书默认声音`() {
        val text = "“好。”"
        val config = TtsCastConfig(enabled = true)
        val paragraphs = listOf(ReadAloudParagraph(0, text, 100))
        val automaticIdentity = TtsCastChapterIdentity.create(
            "book", 8, listOf(text), "source", "model", config.attributionRevision,
        )
        val manualIdentity = TtsCastManualChapterIdentity.create("book", 8, listOf(text), "source")
        val transcript = readAloudPlayerTranscript(
            paragraphs, config, null, automaticIdentity, null, manualIdentity, "本书当前声音",
        )
        assertEquals("本书当前声音", transcript.single().segments.single().voiceId)
    }

    @Test fun `不把别章音频时间进度或标点空隙伪装成当前对白`() {
        val paragraph = ReadAloudPlayerParagraph(0, "“好。”", chapterPosition = 100,
            segments = listOf(segment(0, 1, "好。")))
        val textProgress = ReadAloudProgress(8, 0, 1, ReadAloudProgress.Kind.PARAGRAPH,
            characterPosition = 100)
        val timeProgress = ReadAloudProgress(8, 0, 6000, ReadAloudProgress.Kind.TIME, characterPosition = 102)
        val otherChapter = textProgress.copy(chapterIndex = 9, characterPosition = 102)
        assertNull(readAloudPlayerCurrentSegment(listOf(paragraph), textProgress, 8))
        assertNull(readAloudPlayerCurrentSegment(listOf(paragraph), timeProgress, 8))
        assertNull(readAloudPlayerCurrentSegment(listOf(paragraph), otherChapter, 8))
    }
}
