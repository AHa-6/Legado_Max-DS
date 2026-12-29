package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import org.junit.Assert.*
import org.junit.Test

/** 本地角色识别与名册合并的针对性回归。 */
class TtsLocalCastAnalyzerTest {
    @Test fun `只收集明确归因且别名归并到现有姓名`() {
        val config = TtsCastConfig(speakers = listOf(TtsCastSpeaker("李明", aliases = listOf("小李"))))
        val found = TtsLocalCastAnalyzer.analyzeChapter(listOf(
            "张三说：“你好。”", "“嗯。”李四答。", "王五：“走吧。”", "小李道：“等等。”", "“继续。”",
        ), config)
        assertEquals(listOf("张三", "李四", "王五", "李明"), found.speakers.map { it.name })
        assertEquals(5, found.dialogueCount)
        assertEquals(4, found.attributedDialogueCount)
    }

    @Test fun `代词旁白短语和空对白不加入名册或明确归因统计`() {
        val found = TtsLocalCastAnalyzer.analyzeChapter(listOf(
            "我说：“甲。”", "你问：“乙？”", "她轻声说：“丙。”", "忽然：“丁。”", "张三说：“  ”",
        ), TtsCastConfig())
        assertTrue(found.speakers.isEmpty())
        assertEquals(4, found.dialogueCount)
        assertEquals(0, found.attributedDialogueCount)
    }

    @Test fun `已配置的数字名和带空格别名仍能识别并用于播放`() {
        val speaker = TtsCastSpeaker("R2", aliases = listOf("R 2"), voiceId = "manual")
        val config = TtsCastConfig(speakers = listOf(speaker))
        val paragraphs = listOf("R2说：“收到。”", "R 2说：“继续。”")
        val found = TtsLocalCastAnalyzer.analyzeChapter(paragraphs, config)
        assertEquals(listOf("R2"), found.speakers.map { it.name })
        assertEquals(2, found.attributedDialogueCount)
        assertEquals(listOf(speaker, speaker), TtsDialogueSplitter.splitChapter(paragraphs, config)
            .filter { it.isDialogue }.map { it.speaker })
    }

    @Test fun `本地名册优先匹配正名再匹配别名`() {
        var config = TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("李明", aliases = listOf("小李")), TtsCastSpeaker("小李"),
        ))
        val store = TtsCastConfigStore({ config }, { _, next -> config = next })
        val merged = store.mergeLocalSpeakers("book", listOf(TtsCastSpeaker("小李", occurrenceCount = 2)))
        assertEquals(0, merged.speaker("李明")!!.occurrenceCount)
        assertEquals(2, merged.speaker("小李")!!.occurrenceCount)
    }

    @Test fun `正名优先且共享别名不自动选择角色`() {
        val exact = TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("李明", aliases = listOf("小李"), voiceId = "alias-owner"),
            TtsCastSpeaker("小李", voiceId = "canonical"),
        ))
        assertEquals("canonical", exact.matchSpeaker("小李")?.voiceId)

        val shared = TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("甲", aliases = listOf("小叶"), voiceId = "voice-a"),
            TtsCastSpeaker("乙", aliases = listOf("小叶"), voiceId = "voice-b"),
        ))
        assertNull(shared.matchSpeaker("小叶"))
        val paragraphs = listOf("甲说：\"第一句。\"", "小叶说：\"第二句。\"")
        val dialogues = TtsDialogueSplitter.splitChapter(paragraphs, shared).filter { it.isDialogue }
        assertEquals(2, dialogues.size)
        assertNull(dialogues.last().speaker)
        assertFalse(dialogues.last().inheritedSpeaker)
        val local = TtsLocalCastAnalyzer.analyzeChapter(paragraphs, shared)
        assertFalse(local.speakers.any { it.name == "小叶" })

        var stored = shared
        val store = TtsCastConfigStore({ stored }, { _, next -> stored = next })
        val merged = store.mergeLocalSpeakers("book", listOf(TtsCastSpeaker("小叶", occurrenceCount = 3)))
        assertEquals(shared, merged)
    }

    @Test fun `AI合并正名优先且共享别名不改固定声音`() {
        val config = TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("李明", aliases = listOf("小李"), voiceId = "alias-owner"),
            TtsCastSpeaker("小李", voiceId = "canonical"),
        ))
        val merged = config.mergeAiSpeakers(listOf(TtsCastSpeaker("小李", occurrenceCount = 2)))
        assertEquals("canonical", merged.speaker("小李")?.voiceId)
        assertEquals(2, merged.speaker("小李")?.occurrenceCount)
        assertEquals(0, merged.speaker("李明")?.occurrenceCount)

        val shared = TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("甲", aliases = listOf("小叶"), voiceId = "voice-a"),
            TtsCastSpeaker("乙", aliases = listOf("小叶"), voiceId = "voice-b"),
        ))
        assertEquals(shared, shared.mergeAiSpeakers(listOf(TtsCastSpeaker("小叶"))))
    }
}
