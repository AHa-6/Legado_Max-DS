package io.legado.app.help.ai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 人工纠正缓存必须独立持久化，且撤销不能覆盖后续手动编辑。本轮不运行 Kotlin/JUnit。 */
class TtsCastManualAttributionStoreTest {
    private class Memory : TtsCastAttributionPreferences {
        val values = mutableMapOf<String, String>()
        override fun read(key: String) = values[key]
        override fun write(changes: Map<String, String?>) {
            changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        }
    }

    private val paragraph = "前文。“好。”后文"
    private fun automaticIdentity(model: String = "model-a") =
        TtsCastChapterIdentity.create("book", 5, listOf(paragraph), "source", model, "revision")
    private fun manualIdentity(source: String = "source") =
        TtsCastManualChapterIdentity.create("book", 5, listOf(paragraph), source)
    private val key = TtsCastSegmentKey(0, 0, 4, TtsCastFingerprint.text("好。"))

    @Test fun `AI分析写入不能覆盖单句人工纠正且换模型后仍可读取`() = runTest {
        val memory = Memory()
        val cache = TtsCastAttributionCache(memory)
        val manual = TtsCastManualOverride(TtsCastManualKind.SPEAKER, "甲")
        assertNotNull(cache.updateManual(manualIdentity(), key, manual))
        assertTrue(cache.write(TtsCastChapterAttribution(automaticIdentity(),
            assignments = listOf(TtsCastLineAttribution(key, "乙")), reviewed = listOf(key))))
        assertTrue(cache.write(TtsCastChapterAttribution(automaticIdentity(model = "model-b"),
            assignments = listOf(TtsCastLineAttribution(key, "丙")), reviewed = listOf(key))))
        assertEquals(manual, cache.readManual(manualIdentity())?.assignments?.single()?.override)
        assertNull(cache.readManual(manualIdentity(source = "changed-source")))
        assertFalse(memory.values.values.any { it.contains("前文") || it.contains("好。") })
        assertNotNull(TtsCastAttributionCache(memory).readManual(manualIdentity()))
        assertEquals("丙", TtsCastAttributionCache(memory).read(automaticIdentity(model = "model-b"))
            ?.assignments?.single()?.speakerName)
    }

    @Test fun `正文或来源变化保留旧人工记录并隔离新记录`() = runTest {
        val cache = TtsCastAttributionCache(Memory())
        val oldIdentity = manualIdentity()
        val changedSource = manualIdentity(source = "new-source")
        val changedContent = TtsCastManualChapterIdentity.create("book", 5, listOf(paragraph + "新字"), "source")
        val first = TtsCastManualOverride(TtsCastManualKind.SPEAKER, "甲")
        val second = TtsCastManualOverride(TtsCastManualKind.NARRATOR)
        val third = TtsCastManualOverride(TtsCastManualKind.UNKNOWN)

        assertNotNull(cache.updateManual(oldIdentity, key, first))
        assertNotNull(cache.updateManual(changedSource, key, second))
        val changedKey = key.copy(charStart = key.charStart + paragraph.length,
            textFingerprint = TtsCastFingerprint.text("新句"))
        assertNotNull(cache.updateManual(changedContent, changedKey, third))

        assertEquals(first, cache.readManual(oldIdentity)?.assignments?.single()?.override)
        assertEquals(second, cache.readManual(changedSource)?.assignments?.single()?.override)
        assertEquals(third, cache.readManual(changedContent)?.assignments?.single()?.override)
        assertNotEquals(TtsCastAttributionCache.manualPreferenceKey(oldIdentity),
            TtsCastAttributionCache.manualPreferenceKey(changedSource))
        assertNotEquals(TtsCastAttributionCache.manualPreferenceKey(oldIdentity),
            TtsCastAttributionCache.manualPreferenceKey(changedContent))
    }

    @Test fun `撤销只在该章没有后续人工编辑时恢复原值`() = runTest {
        val cache = TtsCastAttributionCache(Memory())
        val first = TtsCastManualOverride(TtsCastManualKind.SPEAKER, "甲")
        val second = TtsCastManualOverride(TtsCastManualKind.UNKNOWN)
        val old = cache.updateManual(manualIdentity(), key, first)!!
        assertTrue(cache.undoManual(old))
        assertNull(cache.readManual(manualIdentity())?.assignments?.singleOrNull())
        val receipt = cache.updateManual(manualIdentity(), key, first)!!
        cache.updateManual(manualIdentity(), key, second)
        assertFalse(cache.undoManual(receipt))
        assertEquals(second, cache.readManual(manualIdentity())?.assignments?.single()?.override)
    }

    @Test fun `恢复自动判断删除目标覆盖但不删除同章其他句`() = runTest {
        val cache = TtsCastAttributionCache(Memory())
        val other = key.copy(dialogueIndex = 1, charStart = 10, textFingerprint = TtsCastFingerprint.text("别句"))
        val a = TtsCastManualOverride(TtsCastManualKind.SPEAKER, "甲")
        val b = TtsCastManualOverride(TtsCastManualKind.NARRATOR)
        cache.updateManual(manualIdentity(), key, a)
        cache.updateManual(manualIdentity(), other, b)
        val receipt = cache.updateManual(manualIdentity(), key, null)!!
        assertTrue(cache.undoManual(receipt))
        val lines = cache.readManual(manualIdentity())!!.assignments.associate { it.key to it.override }
        assertEquals(a, lines[key])
        assertEquals(b, lines[other])
    }
}
