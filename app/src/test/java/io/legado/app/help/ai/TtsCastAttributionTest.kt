package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSegment
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import org.junit.Assert.*
import org.junit.Test

/** 仅测试源；覆盖坐标与播放语义，本轮禁止运行 JVM/JUnit。 */
class TtsCastAttributionTest {
    private val paragraphs = listOf("“好。”“好。”", "“好。”")
    private val alice = TtsCastSpeaker("甲", voiceId = "manual-a")
    private val bob = TtsCastSpeaker("乙", kind = TtsSpeakerKind.FEMALE, voiceId = "manual-b")
    private val config = TtsCastConfig(enabled = true, speakers = listOf(alice, bob), unknownVoiceId = "unknown")
    private fun identity(text: List<String> = paragraphs, source: String = "source-a", model: String = "model-a") =
        TtsCastChapterIdentity.create("book-a", 7, text, source, model, config.attributionRevision)
    private fun record() = TtsCastChapterAttribution(
        identity = identity(),
        assignments = TtsDialogueSplitter.splitChapter(paragraphs, config).mapIndexed { i, s ->
            TtsCastLineAttribution(TtsCastSegmentKey.of(s), if (i == 1) "乙" else "甲")
        },
    )

    @Test fun `无引号发言与姓名分开且名册变化不改变原文键`() {
        val text = "  小青：  嗯？！等一下。  "
        val empty = TtsDialogueSplitter.split(text, TtsCastConfig())
        val known = config.copy(speakers = listOf(alice.copy(aliases = listOf("小青"))))
        val split = TtsDialogueSplitter.split(text, known)
        assertEquals(listOf("小青", "嗯？！等一下。"), split.map { it.text })
        assertEquals(listOf(-1, 0), split.map { it.dialogueIndex })
        assertEquals(text.indexOf('嗯'), split.last().charStartInParagraph)
        assertFalse(split.first().isDialogue)
        assertTrue(empty.last().isDialogue)
        assertNull(empty.last().speaker)
        assertEquals("甲", split.last().speaker?.name)
        assertEquals(TtsCastSegmentKey.of(empty.last()), TtsCastSegmentKey.of(split.last()))
        for (line in listOf("系统提示：啊！升级了。", "标题：嗯？", "属性：哦！", "甲和乙：哎！", "小青：晴天。")) {
            assertTrue(TtsDialogueSplitter.split(line, known).none { it.isDialogue })
        }
    }

    @Test fun `同向引号拆出独立对白和中间旁白且人工只覆盖命中句`() {
        val row = "“等等， “小船🚣靠岸，“上来吧！“"
        val rows = listOf("甲说：“好。”", row)
        val split = TtsDialogueSplitter.splitChapter(rows, config).filter { it.paragraphIndex == 1 }
        assertEquals(listOf("等等，", "小船🚣靠岸", "上来吧！"), split.map { it.text })
        assertEquals(listOf(0, -1, 1), split.map { it.dialogueIndex })
        assertTrue(split.all { it.speaker == null && !it.inheritedSpeaker })
        assertEquals(row.indexOf("上来"), split.last().charStartInParagraph)
        val id = identity(rows)
        val auto = TtsCastChapterAttribution(id, split.filter { it.isDialogue }.map {
            TtsCastLineAttribution(TtsCastSegmentKey.of(it), "甲")
        })
        val mid = TtsCastManualChapterIdentity.create("book-a", 7, rows, "source-a")
        val manual = TtsCastManualChapterAttribution(mid, listOf(TtsCastManualLineAttribution(
            TtsCastSegmentKey.of(split.last()), TtsCastManualOverride(TtsCastManualKind.SPEAKER, "乙"))))
        val units = TtsCastUnitPlanner.planChapter(rows, config.copy(narratorVoiceId = "narrator"),
            attribution = auto, identity = id, manualAttribution = manual, manualIdentity = mid,
            speakFilter = { it }).filter { it.paragraphIndex == 1 }
        assertEquals(listOf("manual-a", "narrator", "manual-b"), units.map { it.voiceId })
        assertEquals(split.map { it.charStartInParagraph }, units.map { it.charStartInParagraph })
        for (line in listOf("“甲。“乙“", "“甲“文字“乙。“", "“甲。“文字“乙。”")) {
            assertEquals(1, TtsDialogueSplitter.split(line, config).count { it.isDialogue })
        }
    }

    @Test fun `相同对白按精确坐标分配而非全局文本匹配`() {
        val split = TtsDialogueSplitter.splitChapter(paragraphs, config)
        assertEquals(listOf(1, 5, 1), split.map { it.charStartInParagraph })
        assertEquals(3, split.map { TtsCastSegmentKey.of(it) }.distinct().size)
        val assigned = record().applyTo(split, config, identity())
        assertEquals(listOf("甲", "乙", "甲"), assigned.map { it.speaker?.name })
    }

    @Test fun `播放单元及续读真正采用AI角色和最新人工音色`() {
        val latest = config.copy(speakers = listOf(alice.copy(voiceId = "changed-a"), bob))
        val units = TtsCastUnitPlanner.planChapter(paragraphs, latest,
            attribution = record(), identity = identity(), speakFilter = { it })
        assertEquals(listOf("changed-a", "manual-b", "changed-a"), units.map { it.voiceId })
        val plan = TtsCastPlaybackPlanner.plan(paragraphs, latest, startOffset = 5,
            attribution = record(), identity = identity(), speakFilter = { it })
        assertEquals("乙", plan.units.first().speakerName)
        assertEquals(5, plan.units.first().charStartInParagraph)
        assertTrue(plan.units.first().paragraphEnd)
    }

    @Test fun `旁白与对白都保留原文段落坐标`() {
        val text = "前旁白。“好。”后旁白"
        val segments = TtsDialogueSplitter.split(text, config)
        assertEquals(listOf("前旁白", "好。", "后旁白"), segments.map { it.text })
        assertEquals(listOf(0, 5, 8), segments.map { it.charStartInParagraph })

        val units = TtsCastUnitPlanner.planParagraph(text, config, 0, speakFilter = { it })
        assertEquals(listOf(0, 5, 8), units.map { it.charStartInParagraph })
        assertEquals(listOf("前旁白", "好。", "后旁白"), units.map { it.text })
    }

    @Test fun `正文改动分段改动换源模型提示及书章变化均失效`() {
        val original = identity()
        val alternatives = listOf(identity(paragraphs + "新增"), identity(listOf("“好。”“好。”“好。”")),
            identity(source = "source-b"), identity(model = "model-b"),
            original.copy(promptVersion = original.promptVersion + 1),
            original.copy(splitterVersion = original.splitterVersion + 1),
            original.copy(chapterIndex = 8), original.copy(bookFingerprint = "different"),
            original.copy(castRevision = "manual-reset"))
        for (other in alternatives) {
            assertFalse(record().matches(other))
            assertTrue(record().applyTo(TtsDialogueSplitter.splitChapter(paragraphs, config), config, other)
                .all { it.speaker == null })
        }
    }

    @Test fun `篡改偏移或片段指纹不能套用归属且不覆盖旁白`() {
        val split = TtsDialogueSplitter.splitChapter(listOf("旁白。“好。”"), config)
        val id = identity(listOf("旁白。“好。”"))
        val narration = split.first()
        val dialogue = split.last()
        val bad = TtsCastChapterAttribution(id, assignments = listOf(
            TtsCastLineAttribution(TtsCastSegmentKey.of(narration), "甲"),
            TtsCastLineAttribution(TtsCastSegmentKey.of(dialogue).copy(charStart = 0), "乙")))
        assertTrue(bad.applyTo(split, config, id).all { it.speaker == null })
    }

    @Test fun `删除角色后的缓存不复活角色且单人模式不携带AI音色`() {
        val missing = config.copy(speakers = emptyList())
        val units = TtsCastUnitPlanner.planChapter(paragraphs, missing,
            attribution = record(), identity = identity(), speakFilter = { it })
        assertTrue(units.all { it.voiceId == "unknown" })
        val single = TtsCastUnitPlanner.planChapter(paragraphs, config.copy(enabled = false),
            attribution = record(), identity = identity(), speakFilter = { it })
        assertTrue(single.all { it.voiceId.isEmpty() && it.speaker == null })
    }

    @Test fun `容量内未检查完的对白不算整章完成`() {
        val keys = TtsDialogueSplitter.splitChapter(paragraphs, config).map { TtsCastSegmentKey.of(it) }
        val partial = TtsCastChapterAttribution(identity(), reviewed = keys.take(1))
        assertFalse(partial.covers(keys))
        assertTrue(partial.copy(reviewed = keys).covers(keys))
    }

    @Test fun `过滤朗读副本不改变原文坐标`() {
        val filter: (String) -> String = { it.replace("。", "") }
        val units = TtsCastUnitPlanner.planChapter(paragraphs, config,
            attribution = record(), identity = identity(), speakFilter = filter)
        assertEquals(listOf(1, 5, 1), units.map { it.charStartInParagraph })
        assertEquals(listOf("好", "好", "好"), units.map { it.speakText })

        val plan = TtsCastPlaybackPlanner.plan(paragraphs, config,
            attribution = record(), identity = identity(), speakFilter = filter)
        assertEquals(listOf(2, 2, 2), plan.units.map { it.textLength })
        assertEquals(listOf("好", "好", "好"), plan.units.map { it.speakText })
    }

    @Test fun `片段无可靠原文坐标时回退整段不伪造游标`() {
        val malformed = listOf(TtsCastSegment(
            text = "不存在", speaker = alice, paragraphIndex = 0, isDialogue = true,
            charStartInParagraph = 5, dialogueIndex = 0,
        ))
        val units = TtsCastUnitPlanner.expandSegments("原文", malformed, config, 0, 0) { it }
        assertEquals(1, units.size)
        assertEquals("原文", units.single().text)
        assertEquals(0, units.single().charStartInParagraph)
        assertNull(units.single().speaker)
    }
}
