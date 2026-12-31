package io.legado.app.help.ai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 缓存容量、并发、损坏与恢复验证源；不访问 Android Preferences。本轮不运行。 */
class TtsCastAttributionStoreTest {
    private class Memory : TtsCastAttributionPreferences {
        val values = mutableMapOf<String, String>()
        override fun read(key: String) = values[key]
        override fun write(changes: Map<String, String?>) {
            changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        }
    }
    private fun identity(chapter: Int = 1) = TtsCastChapterIdentity.create(
        "book", chapter, listOf("“对白秘密。”"), "source", "model", "revision")

    @Test fun `缓存不持正文且重启后仍校验完整身份`() = runTest {
        val memory = Memory()
        val cache = TtsCastAttributionCache(memory)
        val id = identity()
        val key = TtsCastSegmentKey(0, 0, 1, TtsCastFingerprint.text("对白秘密。"))
        assertTrue(cache.write(TtsCastChapterAttribution(id, listOf(TtsCastLineAttribution(key, "甲")), listOf(key))))
        assertFalse(memory.values.values.any { it.contains("对白秘密") || it.contains("\"source\"") })
        val restored = TtsCastAttributionCache(memory)
        assertEquals("甲", restored.read(id)!!.assignments.single().speakerName)
        assertNull(restored.read(id.copy(contentFingerprint = "changed")))
    }

    @Test fun `章节与全局容量有界且损坏JSON回退`() = runTest {
        val memory = Memory()
        val cache = TtsCastAttributionCache(memory)
        for (chapter in 0..TtsCastAttributionCache.MAX_CHAPTERS) {
            assertTrue(cache.write(TtsCastChapterAttribution(identity(chapter))))
        }
        assertTrue(memory.values.size <= TtsCastAttributionCache.MAX_CHAPTERS + 1)
        assertNull(cache.read(identity(0)))
        assertNotNull(cache.read(identity(TtsCastAttributionCache.MAX_CHAPTERS)))
        memory.values.keys.toList().forEach { memory.values[it] = "corrupt" }
        assertNull(cache.read(identity()))
    }

    @Test fun `落盘前权限失效不写归属或索引`() = runTest {
        val memory = Memory()
        val cache = TtsCastAttributionCache(memory)
        assertFalse(cache.write(TtsCastChapterAttribution(identity())) { false })
        assertTrue(memory.values.isEmpty())
    }

    @Test fun `同章新正文替换旧条目且不影响别章`() = runTest {
        val memory = Memory()
        val cache = TtsCastAttributionCache(memory)
        val old = identity()
        assertTrue(cache.write(TtsCastChapterAttribution(old)))
        assertTrue(cache.write(TtsCastChapterAttribution(identity(2))))
        val fresh = old.copy(contentFingerprint = TtsCastFingerprint.text("new"))
        assertTrue(cache.write(TtsCastChapterAttribution(fresh)))
        assertNull(cache.read(old))
        assertNotNull(cache.read(fresh))
        assertNotNull(cache.read(identity(2)))
    }
}
