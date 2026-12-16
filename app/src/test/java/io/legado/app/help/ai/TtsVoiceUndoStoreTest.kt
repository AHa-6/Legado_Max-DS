package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** 验证真实 Store 的锁、修订与字段级恢复；注入内存持久层，不访问 Android。本轮只写源，不运行。 */
class TtsVoiceUndoStoreTest {
    private class Fixture(config: TtsCastConfig = initial()) {
        val values = mutableMapOf("book" to config)
        var failWrite = false
        var engine = "script:first"
        val store = TtsCastConfigStore(
            readConfig = { values[it] ?: TtsCastConfig() },
            writeConfig = { bookUrl, next ->
                check(!failWrite) { "synthetic write failure" }
                values[bookUrl] = next
            },
        )

        fun change(name: String? = "小林", kind: TtsSpeakerKind? = null, voice: String = "new") =
            store.changeVoiceWithUndo("book", name, kind, voice) { engine }

        fun undo(change: TtsCastVoiceChange, name: String? = "小林", kind: TtsSpeakerKind? = null,
            expectedVoice: String = "new", expectedRevision: Long = change.snapshot.revision,
            expectedEngine: String = change.engineKey) = store.restoreVoiceIfCurrent(
                bookUrl = "book",
                expectedRevision = expectedRevision,
                expectedEngineKey = expectedEngine,
                expectedVoiceId = expectedVoice,
                previousVoiceId = change.previousVoiceId,
                speakerName = name,
                kind = kind,
                currentEngineKey = { engine },
            )
    }

    @Test fun `撤销只恢复角色原音色且不改变人工性别别名其他音色与分析进度`() {
        val original = initial()
        val f = Fixture(original)
        val change = f.change()
        assertEquals("old", change.previousVoiceId)
        assertEquals("script:first", change.engineKey)
        assertEquals("new", change.snapshot.config.speaker("小林")!!.voiceId)
        val restored = f.undo(change)!!
        assertEquals(original, restored.config)
        assertTrue(restored.config.speaker("小林")!!.kindManuallySet)
        assertTrue(restored.revision > change.snapshot.revision)
        assertEquals(original, f.values["book"])
    }

    @Test fun `空旧音色合法且撤销后重新跟随兜底`() {
        val config = initial().let { it.copy(speakers = it.speakers.map { speaker ->
            if (speaker.name == "小林") speaker.copy(voiceId = "") else speaker
        }) }
        val f = Fixture(config)
        val change = f.change()
        assertEquals("", change.previousVoiceId)
        val restored = f.undo(change)!!.config
        assertTrue(restored.speaker("小林")!!.usesFallbackVoice)
        assertEquals("male", restored.voiceFor(restored.speaker("小林")))
        assertEquals(config, restored)
    }

    @Test fun `四种兜底都能独立撤销包括空旧值`() {
        TtsSpeakerKind.entries.forEach { kind ->
            val original = initial().copy(unknownVoiceId = "")
            val f = Fixture(original)
            val change = f.change(name = null, kind = kind)
            assertEquals(original.fallbackVoice(kind), change.previousVoiceId)
            val expected = when (kind) {
                TtsSpeakerKind.NARRATOR -> original.copy(narratorVoiceId = "new")
                TtsSpeakerKind.MALE -> original.copy(maleVoiceId = "new")
                TtsSpeakerKind.FEMALE -> original.copy(femaleVoiceId = "new")
                TtsSpeakerKind.UNKNOWN -> original.copy(unknownVoiceId = "new")
            }
            assertEquals(expected, change.snapshot.config)
            assertEquals(original, f.undo(change, name = null, kind = kind)!!.config)
        }
    }

    @Test fun `后来人工换同目标不能被旧撤销覆盖`() {
        val f = Fixture()
        val change = f.change()
        f.store.setSpeakerVoice("book", "小林", "later")
        val later = f.store.voiceSnapshot("book")
        assertNull(f.undo(change))
        assertEquals(later, f.store.voiceSnapshot("book"))
        assertEquals("later", f.values["book"]!!.speaker("小林")!!.voiceId)
    }

    @Test fun `AI合并使旧撤销失效且不误取消同轮后续分析`() {
        val f = Fixture()
        val change = f.change()
        val analysis = f.store.analysisSnapshot("book")
        assertNotNull(f.store.mergeAnalysisSpeakers("book", analysis.revision,
            listOf(TtsCastSpeaker("小林", aliases = listOf("AI别名"), occurrenceCount = 4))))
        assertTrue(f.store.isAnalysisCurrent("book", analysis.revision))
        assertNotNull(f.store.markAnalysisComplete("book", analysis.revision, 8))
        val later = f.store.voiceSnapshot("book")
        assertNull(f.undo(change))
        assertEquals(later, f.store.voiceSnapshot("book"))
        assertTrue("AI别名" in later.config.speaker("小林")!!.aliases)
    }

    @Test fun `同书无关修改保守拒绝而别书修改不失效`() {
        val f = Fixture()
        val change = f.change()
        f.store.setSpeakerVoice("other-book", "不存在", "irrelevant")
        assertNotNull(f.undo(change))
        val next = f.change()
        f.store.setSpeakerVoice("book", "小雨", "later-other-speaker")
        val later = f.store.voiceSnapshot("book")
        assertNull(f.undo(next))
        assertEquals(later, f.store.voiceSnapshot("book"))
    }

    @Test fun `后来的同音色重写仍算新修改不得ABA覆盖`() {
        val f = Fixture()
        val change = f.change()
        f.store.setSpeakerVoice("book", "小林", "middle")
        f.store.setSpeakerVoice("book", "小林", "new")
        assertNull(f.undo(change))
        assertEquals("new", f.store.get("book").speaker("小林")!!.voiceId)
    }

    @Test fun `当前voice不匹配时即使修订相同也拒绝`() {
        val f = Fixture()
        val change = f.change()
        assertNull(f.undo(change, expectedVoice = "not-the-saved-voice"))
        assertEquals(change.snapshot, f.store.voiceSnapshot("book"))
    }

    @Test fun `当前引擎不匹配时拒绝且校验在Store锁内`() {
        val f = Fixture()
        val change = f.change()
        f.engine = "script:second"
        var heldMonitor = false
        assertNull(f.store.restoreVoiceIfCurrent("book", change.snapshot.revision,
            change.engineKey, "new", change.previousVoiceId, "小林", null) {
                heldMonitor = Thread.holdsLock(f.store)
                f.engine
            })
        assertTrue(heldMonitor)
        assertEquals(change.snapshot, f.store.voiceSnapshot("book"))
    }

    @Test fun `切换引擎再切回仍失效且全局切换覆盖已观察书籍`() {
        val f = Fixture()
        val change = f.change()
        synchronized(f.store) {
            f.store.invalidateVoiceUndo("book")
            f.engine = "script:second"
            f.store.invalidateVoiceUndo("book")
            f.engine = "script:first"
        }
        assertNull(f.undo(change))
        val next = f.change()
        f.store.invalidateVoiceUndo(null)
        assertNull(f.undo(next))
    }

    @Test fun `改名删除清空与备份恢复都不能用旧撤销复活角色`() {
        val edits: List<(TtsCastConfigStore) -> Unit> = listOf(
            { it.editSpeaker("book", "小林", "林某", listOf("新别名")) },
            { it.removeSpeaker("book", "小林") },
            { it.clear("book") },
            { it.invalidate() },
            { it.save("book", initial().copy(enabled = false)) },
        )
        edits.forEach { edit ->
            val f = Fixture()
            val change = f.change()
            edit(f.store)
            val later = f.store.voiceSnapshot("book")
            assertNull(f.undo(change))
            assertEquals(later, f.store.voiceSnapshot("book"))
        }
    }

    @Test fun `缺少角色或目标歧义在写入前失败`() {
        val f = Fixture()
        val before = f.store.voiceSnapshot("book")
        val invalid: List<() -> Unit> = listOf(
            { f.change(name = "不存在") },
            { f.change(name = null) },
            { f.change(kind = TtsSpeakerKind.MALE) },
        )
        invalid.forEach { call ->
            try { call(); fail("invalid target must fail") }
            catch (_: IllegalArgumentException) { }
            assertEquals(before, f.store.voiceSnapshot("book"))
        }
    }

    @Test fun `保存失败不更新内存修订或返回成功凭据`() {
        val f = Fixture()
        val before = f.store.voiceSnapshot("book")
        f.failWrite = true
        try { f.change(); fail("write failure must escape") }
        catch (_: IllegalStateException) { }
        assertEquals(before, f.store.voiceSnapshot("book"))
        assertEquals(before.config, f.values["book"])
    }

    @Test fun `恢复持久化失败不返回成功且原凭据仍可重试`() {
        val f = Fixture()
        val change = f.change()
        f.failWrite = true
        try {
            f.undo(change)
            fail("restore write failure must escape")
        } catch (_: IllegalStateException) { }
        assertEquals("new", f.store.get("book").speaker("小林")!!.voiceId)
        f.failWrite = false
        assertEquals(initial(), f.undo(change)!!.config)
    }

    @Test fun `同一凭据只允许一次撤销且并发竞争只有一个成功`() {
        val f = Fixture()
        val change = f.change()
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val tasks = List(2) { pool.submit(Callable {
                check(start.await(5, TimeUnit.SECONDS))
                f.undo(change) != null
            }) }
            start.countDown()
            assertEquals(1, tasks.count { it.get(5, TimeUnit.SECONDS) })
            assertNull(f.undo(change))
            assertEquals(initial(), f.store.get("book"))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun `修订检查与恢复共用锁且晚于人工修改的撤销被拒绝`() {
        val f = Fixture()
        val change = f.change()
        val pool = Executors.newFixedThreadPool(2)
        val edited = CountDownLatch(1)
        try {
            val writer = pool.submit {
                synchronized(f.store) {
                    f.store.setSpeakerVoice("book", "小林", "later")
                    edited.countDown()
                }
            }
            val undo = pool.submit(Callable {
                check(edited.await(5, TimeUnit.SECONDS))
                f.undo(change)
            })
            writer.get(5, TimeUnit.SECONDS)
            assertNull(undo.get(5, TimeUnit.SECONDS))
            assertEquals("later", f.store.get("book").speaker("小林")!!.voiceId)
        } finally {
            pool.shutdownNow()
        }
    }

    private companion object {
        fun initial() = TtsCastConfig(
            enabled = true,
            speakers = listOf(
                TtsCastSpeaker("小林", listOf("林哥"), TtsSpeakerKind.MALE, "old", 12, true),
                TtsCastSpeaker("小雨", listOf("雨"), TtsSpeakerKind.FEMALE, "other", 7),
            ),
            narratorVoiceId = "narrator", maleVoiceId = "male", femaleVoiceId = "female",
            unknownVoiceId = "unknown", analyzedChapters = listOf(1, 3), attributionRevision = "stable",
        )
    }
}
