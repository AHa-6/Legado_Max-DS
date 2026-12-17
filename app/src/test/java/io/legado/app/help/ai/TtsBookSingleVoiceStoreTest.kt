package io.legado.app.help.ai

import com.google.gson.Gson
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.domain.model.TtsBookVoicePolicy
import io.legado.app.domain.model.TtsPickerVoiceUndo
import io.legado.app.domain.model.TtsPickerVoiceUndoTarget
import org.junit.Assert.*
import org.junit.Test

/** 先于实现落盘。只写测试源，不运行 JVM；使用真实 Store 的内存持久化边界。 */
class TtsBookSingleVoiceStoreTest {
    private class Fixture {
        val initial = TtsCastConfig(enabled = true, speakers = listOf(
            TtsCastSpeaker("小林", kind = TtsSpeakerKind.MALE, voiceId = "role")),
            narratorVoiceId = "narrator", analyzedChapters = listOf(2))
        val values = mutableMapOf("book" to initial)
        var engine = "builtin"
        var failWrite = false
        val store = TtsCastConfigStore({ values[it] ?: TtsCastConfig() }, { url, config ->
            check(!failWrite)
            values[url] = config
        })
        fun change(voice: String = "book-voice", key: String = engine, url: String = "book") =
            store.changeSingleVoiceWithUndo(url, key, voice) { engine }
        fun undo(change: TtsCastVoiceChange, voice: String = "book-voice") =
            store.restoreSingleVoiceIfCurrent("book", change.snapshot.revision, change.engineKey,
                voice, change.previousVoiceId) { engine }
    }

    @Test fun `缺新字段或显式null的旧备份仍跟随默认且Gson不崩溃`() {
        val gson = Gson()
        listOf("{}", "{\"singleVoiceIds\":null}", "{\"singleVoiceIds\":{\"builtin\":null}}")
            .forEach { json ->
                val config = gson.fromJson(json, TtsCastConfig::class.java)
                assertEquals("", config.singleVoiceId("builtin"))
                assertEquals("default", TtsBookVoicePolicy.effectiveId(config.singleVoiceId("builtin"), "default"))
                assertEquals("voice", config.withSingleVoice("builtin", "voice").singleVoiceId("builtin"))
            }
    }
    @Test fun `两个引擎的覆盖在同书分开保存`() {
        val f = Fixture()
        f.change("first")
        f.engine = "script:second"
        f.change("second")
        assertEquals("first", f.store.get("book").singleVoiceId("builtin"))
        assertEquals("second", f.store.get("book").singleVoiceId("script:second"))
        assertEquals("", f.store.get("other-book").singleVoiceId("builtin"))
        assertEquals("role", f.store.get("book").speakers.single().voiceId)
        assertEquals("narrator", f.store.get("book").narratorVoiceId)
    }
    @Test fun `清除只移除本书当前引擎覆盖且能原子撤销`() {
        val f = Fixture()
        f.change("old")
        val cleared = f.change("")
        assertEquals("old", cleared.previousVoiceId)
        assertEquals("", f.store.get("book").singleVoiceId("builtin"))
        assertEquals("old", f.undo(cleared, "")!!.config.singleVoiceId("builtin"))
    }
    @Test fun `空旧值撤销恢复跟随且不回写旧人物快照`() {
        val f = Fixture()
        val change = f.change()
        assertEquals("", change.previousVoiceId)
        assertEquals(f.initial, f.undo(change)!!.config)
        assertNull(f.undo(change))
    }
    @Test fun `旧页面保存当前实际引擎不符时拒绝且在同一锁检查`() {
        val f = Fixture()
        f.engine = "script:current"
        val before = f.store.voiceSnapshot("book")
        var locked = false
        try {
            f.store.changeSingleVoiceWithUndo("book", "builtin", "stale") {
                locked = Thread.holdsLock(f.store)
                f.engine
            }
            fail("stale engine must fail")
        } catch (_: IllegalStateException) { }
        assertTrue(locked)
        assertEquals(before, f.store.voiceSnapshot("book"))
    }
    @Test fun `系统HTTP不能伪装已支持的单人声音`() {
        val f = Fixture()
        listOf("system", "system:pkg", "http:1", "script:").forEach { key ->
            assertFalse(TtsBookVoicePolicy.supportsEngine(key))
            f.engine = key
            try { f.change(key = key); fail("unsupported engine") }
            catch (_: IllegalArgumentException) { }
        }
        assertEquals(f.initial, f.store.get("book"))
    }
    @Test fun `同书之后任何保存均拒绝旧撤销`() {
        val f = Fixture()
        val change = f.change()
        f.store.setSpeakerVoice("book", "小林", "later-role")
        assertNull(f.undo(change))
        assertEquals("book-voice", f.store.get("book").singleVoiceId("builtin"))
        assertEquals("later-role", f.store.get("book").speakers.single().voiceId)
    }
    @Test fun `其他书保存不失效本书凭据`() {
        val f = Fixture()
        val change = f.change()
        f.change("other", url = "other-book")
        assertNotNull(f.undo(change))
        assertEquals("other", f.store.get("other-book").singleVoiceId("builtin"))
    }
    @Test fun `引擎切走再切回的旧撤销也失效`() {
        val f = Fixture()
        val change = f.change()
        f.store.invalidateVoiceUndo("book")
        f.engine = "script:other"
        f.store.invalidateVoiceUndo("book")
        f.engine = "builtin"
        assertNull(f.undo(change))
    }
    @Test fun `撤销同时校验修订引擎和已保存声音`() {
        val f = Fixture()
        val change = f.change()
        assertNull(f.undo(change, "not-saved"))
        f.engine = "script:other"
        assertNull(f.undo(change))
        f.engine = "builtin"
        assertNotNull(f.undo(change))
    }
    @Test fun `保存失败不发修订撤销失败仍能重试`() {
        val f = Fixture()
        val before = f.store.voiceSnapshot("book")
        f.failWrite = true
        try { f.change(); fail("write failure") } catch (_: IllegalStateException) { }
        assertEquals(before, f.store.voiceSnapshot("book"))
        f.failWrite = false
        val change = f.change()
        f.failWrite = true
        try { f.undo(change); fail("undo failure") } catch (_: IllegalStateException) { }
        assertEquals(change.snapshot, f.store.voiceSnapshot("book"))
        f.failWrite = false
        assertNotNull(f.undo(change))
    }
    @Test fun `AI合并和清空人物保留独立单人声音`() {
        val f = Fixture()
        f.change()
        f.store.mergeSpeakers("book", listOf(TtsCastSpeaker("小雨")))
        f.store.markChapterAnalyzed("book", 4)
        assertEquals("book-voice", f.store.get("book").singleVoiceId("builtin"))
        f.store.clear("book")
        assertEquals("book-voice", f.store.get("book").singleVoiceId("builtin"))
        assertTrue(f.store.get("book").speakers.isEmpty())
    }
    @Test fun `单人receipt不能混进角色目标且旧构造默认CAST`() {
        val single = TtsPickerVoiceUndo("book", 1, "builtin", "new", "",
            target = TtsPickerVoiceUndoTarget.SINGLE)
        assertNull(single.kind)
        assertEquals(TtsPickerVoiceUndoTarget.CAST,
            TtsPickerVoiceUndo("book", 1, "builtin", "new", "", speakerName = "小林").target)
    }
    @Test fun `目录校验也在Store锁内且失败不保存`() {
        val f = Fixture()
        val before = f.store.voiceSnapshot("book")
        var held = false
        try {
            f.store.changeSingleVoiceWithUndo("book", "builtin", "foreign", { f.engine }) { key, voice ->
                held = Thread.holdsLock(f.store)
                TtsBookVoicePolicy.requireAvailable(key, voice, listOf("valid"))
            }
            fail("foreign voice")
        } catch (_: IllegalArgumentException) { }
        assertTrue(held)
        assertEquals(before, f.store.voiceSnapshot("book"))
    }
    @Test fun `有效id优先书覆盖然后全局默认并允许空目录回落`() {
        assertEquals("book", TtsBookVoicePolicy.effectiveId("book", "global"))
        assertEquals("global", TtsBookVoicePolicy.effectiveId("", "global"))
        assertEquals("first", TtsBookVoicePolicy.effectiveId(null, "", "first"))
        assertEquals("", TtsBookVoicePolicy.effectiveId(null, null))
    }
}
