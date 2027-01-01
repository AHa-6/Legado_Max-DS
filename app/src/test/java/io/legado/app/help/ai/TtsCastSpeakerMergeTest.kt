package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import org.junit.Assert.*
import org.junit.Test

/** 同书角色合并的数据层契约。 */
class TtsCastSpeakerMergeTest {
    @Test fun `合并后旧正名和别名继续指向目标且人工纠正可回放`() {
        val initial = TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("乙", aliases = listOf("小乙"), occurrenceCount = 4),
            TtsCastSpeaker("甲", aliases = listOf("小甲"), kind = TtsSpeakerKind.FEMALE,
                voiceId = "voice-a", occurrenceCount = 3, kindManuallySet = true),
        ))
        var stored = initial
        val store = TtsCastConfigStore({ stored }, { _, next -> stored = next })

        val merged = store.mergeSpeaker("book", "甲", "乙")
        val target = merged.speaker("乙")!!

        assertNull(merged.speaker("甲"))
        assertEquals(listOf("小乙", "甲", "小甲"), target.aliases)
        assertEquals("voice-a", target.voiceId)
        assertEquals(TtsSpeakerKind.FEMALE, target.kind)
        assertTrue(target.kindManuallySet)
        assertEquals(7, target.occurrenceCount)
        assertEquals("乙", merged.matchSpeaker("甲")?.name)
        assertEquals("乙", merged.matchSpeaker("小甲")?.name)

        val paragraphs = listOf("“好。”")
        val segments = TtsDialogueSplitter.splitChapter(paragraphs, initial)
        val identity = TtsCastManualChapterIdentity.create("book", 0, paragraphs, "source")
        val manual = TtsCastManualChapterAttribution(identity, listOf(
            TtsCastManualLineAttribution(TtsCastSegmentKey.of(segments.single()),
                TtsCastManualOverride(TtsCastManualKind.SPEAKER, "甲")),
        ))
        assertEquals("乙", manual.applyTo(segments, merged, identity).single().speaker?.name)
        assertEquals(merged, stored)
    }

    @Test fun `合并凭据可撤销并恢复完整角色信息和原顺序`() {
        val initial = TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("丙", occurrenceCount = 2),
            TtsCastSpeaker("甲", aliases = listOf("小甲"), kind = TtsSpeakerKind.FEMALE,
                voiceId = "voice-a", occurrenceCount = 3, kindManuallySet = true),
            TtsCastSpeaker("乙", aliases = listOf("小乙"), occurrenceCount = 4),
            TtsCastSpeaker("丁", occurrenceCount = 1),
        ))
        var stored = initial
        val store = TtsCastConfigStore({ stored }, { _, next -> stored = next })

        val merged = store.mergeSpeakerWithUndo("book", "甲", "乙")
        assertEquals(listOf("丙", "乙", "丁"), merged.config.speakers.map { it.name })
        val restored = store.restoreSpeakerMergeIfCurrent("book", merged.undo)

        assertEquals(initial, restored)
        assertEquals(initial, stored)
    }

    @Test fun `分析保留原称呼且重复完成标记不阻断合并撤销`() {
        val initial = TtsCastConfig(enabled = true, analyzedChapters = listOf(3),
            speakers = listOf(TtsCastSpeaker("甲"), TtsCastSpeaker("乙")))
        var stored = initial
        val store = TtsCastConfigStore({ stored }, { _, next -> stored = next })
        val change = store.mergeSpeakerWithUndo("book", "甲", "乙")
        val rows = listOf("“好。”")
        val split = TtsDialogueSplitter.splitChapter(rows, stored)
        val question = TtsCastQuestion(0, TtsCastSegmentKey.of(split.single()), "好。", "")
        val parsed = TtsCastAnalysisParser.parse("""{"speakers":[],"lines":[{"i":0,"speaker":"甲"}]}""",
            stored, listOf(question))
        assertEquals("甲", parsed.assignments.single().speakerName)
        val id = TtsCastChapterIdentity.create("book", 3, rows, "source", "model", "")
        val cache = TtsCastChapterAttribution(id, parsed.assignments, parsed.reviewed, complete = true)
        assertEquals("乙", cache.applyTo(split, stored, id).single().speaker?.name)
        store.markChapterAnalyzed("book", 3)
        assertEquals(initial, store.restoreSpeakerMergeIfCurrent("book", change.undo))
        assertEquals("甲", cache.applyTo(split, stored, id).single().speaker?.name)
        val later = store.mergeSpeakerWithUndo("book", "甲", "乙")
        store.markChapterAnalyzed("book", 4)
        assertNull(store.restoreSpeakerMergeIfCurrent("book", later.undo))
    }

    @Test fun `合并后配置再变化时拒绝旧撤销而不覆盖新值`() {
        var stored = TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("甲"), TtsCastSpeaker("乙"),
        ))
        val store = TtsCastConfigStore({ stored }, { _, next -> stored = next })
        val merged = store.mergeSpeakerWithUndo("book", "甲", "乙")
        val invalidOrder = merged.undo.copy(sourceIndex = Int.MAX_VALUE)
        assertNull(store.restoreSpeakerMergeIfCurrent("book", invalidOrder))
        assertEquals(merged.config, stored)

        store.setSpeakerVoice("book", "乙", "voice-new")
        val beforeUndo = stored

        assertNull(store.restoreSpeakerMergeIfCurrent("book", merged.undo))
        assertEquals(beforeUndo, stored)
    }

    @Test fun `冲突音色或手动类型时不写入`() {
        assertRejected(TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("甲", voiceId = "voice-a"), TtsCastSpeaker("乙", voiceId = "voice-b"),
        )))
        assertRejected(TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("甲", kind = TtsSpeakerKind.MALE, kindManuallySet = true),
            TtsCastSpeaker("乙", kind = TtsSpeakerKind.FEMALE, kindManuallySet = true),
        )))
    }

    @Test fun `来源正名已被其他角色共享为别名时拒绝合并`() {
        assertRejected(TtsCastConfig(speakers = listOf(
            TtsCastSpeaker("甲"), TtsCastSpeaker("乙"), TtsCastSpeaker("丙", aliases = listOf("甲")),
        )))
    }

    private fun assertRejected(initial: TtsCastConfig) {
        var stored = initial
        var writes = 0
        val store = TtsCastConfigStore({ stored }, { _, next ->
            writes++
            stored = next
        })
        try {
            store.mergeSpeaker("book", "甲", "乙")
            fail("Expected a merge conflict")
        } catch (_: IllegalArgumentException) {
            // Conflict must be reported before the config write.
        }
        assertEquals(initial, stored)
        assertEquals(0, writes)
    }
}
