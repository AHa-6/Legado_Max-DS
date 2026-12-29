package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsCastSegment
import io.legado.app.data.entities.ai.TtsSpeakerKind
import org.junit.Assert.*
import org.junit.Test

/** P2b 回归源：人工单句层独立于自动判断并拥有最高优先级。本轮不运行 Kotlin/JUnit。 */
class TtsCastManualAttributionTest {
    private val paragraphs = listOf("“好。”“好。”")
    private val config = TtsCastConfig(
        enabled = true,
        speakers = listOf(TtsCastSpeaker("甲", voiceId = "voice-a"),
            TtsCastSpeaker("乙", kind = TtsSpeakerKind.FEMALE, voiceId = "voice-b")),
        narratorVoiceId = "voice-narrator",
        unknownVoiceId = "voice-unknown",
    )
    private val segments = TtsDialogueSplitter.splitChapter(paragraphs, config)
    private val identity = TtsCastChapterIdentity.create("book", 3, paragraphs, "source", "model-a", config.attributionRevision)
    private val manualIdentity = TtsCastManualChapterIdentity.create("book", 3, paragraphs, "source")

    @Test fun `人工改句优先于AI且只影响精确重复对白`() {
        val automatic = TtsCastChapterAttribution(identity, assignments = segments.mapIndexed { index, segment ->
            TtsCastLineAttribution(TtsCastSegmentKey.of(segment), if (index == 0) "甲" else "乙")
        })
        val manual = TtsCastManualChapterAttribution(manualIdentity, assignments = listOf(
            TtsCastManualLineAttribution(TtsCastSegmentKey.of(segments[1]),
                TtsCastManualOverride(TtsCastManualKind.SPEAKER, "甲")),
        ))
        val assigned = manual.applyTo(automatic.applyTo(segments, config, identity), config, manualIdentity)
        assertEquals(listOf("甲", "甲"), assigned.map { it.speaker?.name })
        assertTrue(assigned.all { it.isDialogue })
    }

    @Test fun `改名后旧名别名仍能解析既有人工纠正`() {
        val renamed = config.copy(speakers = listOf(
            TtsCastSpeaker("甲改名", aliases = listOf("甲"), voiceId = "voice-a"),
            config.speakers.single { it.name == "乙" },
        ))
        val manual = TtsCastManualChapterAttribution(manualIdentity, assignments = listOf(
            TtsCastManualLineAttribution(TtsCastSegmentKey.of(segments.first()),
                TtsCastManualOverride(TtsCastManualKind.SPEAKER, "甲")),
        ))

        val assigned = manual.applyTo(segments, renamed, manualIdentity)

        assertEquals("甲改名", assigned.first().speaker?.name)
    }

    @Test fun `播放规划器采用单句人工声音且保留不同段落的自动声音`() {
        val automatic = TtsCastChapterAttribution(identity, assignments = segments.map { segment ->
            TtsCastLineAttribution(TtsCastSegmentKey.of(segment), "乙")
        })
        val manual = TtsCastManualChapterAttribution(manualIdentity, listOf(
            TtsCastManualLineAttribution(TtsCastSegmentKey.of(segments[1]),
                TtsCastManualOverride(TtsCastManualKind.SPEAKER, "甲")),
        ))
        val units = TtsCastUnitPlanner.planChapter(
            paragraphs, config, attribution = automatic, identity = identity,
            manualAttribution = manual, manualIdentity = manualIdentity, speakFilter = { it },
        )
        assertEquals(listOf("voice-b", "voice-a"), units.map { it.voiceId })
    }

    @Test fun `人工旁白和人工未知是不同的播放语义`() {
        val key = TtsCastSegmentKey.of(segments.first())
        val narrator = TtsCastManualChapterAttribution(manualIdentity, listOf(
            TtsCastManualLineAttribution(key, TtsCastManualOverride(TtsCastManualKind.NARRATOR)),
        )).applyTo(segments, config, manualIdentity).first()
        val unknown = TtsCastManualChapterAttribution(manualIdentity, listOf(
            TtsCastManualLineAttribution(key, TtsCastManualOverride(TtsCastManualKind.UNKNOWN)),
        )).applyTo(segments, config, manualIdentity).first()
        assertFalse(narrator.isDialogue)
        assertNull(narrator.speaker)
        assertTrue(unknown.isDialogue)
        assertNull(unknown.speaker)
    }

    @Test fun `恢复自动判断移除人工层而保留自动结果`() {
        val key = TtsCastSegmentKey.of(segments.first())
        val automatic = TtsCastChapterAttribution(identity, assignments = listOf(TtsCastLineAttribution(key, "乙")))
        val withoutManual = TtsCastManualChapterAttribution(manualIdentity)
        val result = withoutManual.applyTo(automatic.applyTo(segments, config, identity), config, manualIdentity)
        assertEquals("乙", result.first().speaker?.name)
    }

    @Test fun `人工身份不依赖模型但受书章正文和来源约束`() {
        assertTrue(manualIdentity.matches(TtsCastManualChapterIdentity.create("book", 3, paragraphs, "source")))
        assertFalse(manualIdentity.matches(TtsCastManualChapterIdentity.create("book", 3, paragraphs, "other-source")))
        assertFalse(manualIdentity.matches(TtsCastManualChapterIdentity.create("book", 3, paragraphs + "new", "source")))
        assertFalse(manualIdentity.matches(TtsCastManualChapterIdentity.create("book", 4, paragraphs, "source")))
    }
}
