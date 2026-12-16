package io.legado.app.help.tts

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.config.AppConfig
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.Assert.*
import org.junit.Test

/** 先写源再实现；验证真正被播放/预缓存使用的冻结值，不执行脚本或网络。 */
class TtsBookSingleVoiceSnapshotTest {
    private val voices = listOf(TtsVoice("global", "默认"), TtsVoice("book", "本书"), TtsVoice("role", "角色"))
    private val chapter = BookChapter(url = "chapter", index = 2, bookUrl = "book")
    private fun snapshot(default: TtsVoice? = voices[1], kind: TtsCacheParams.Kind = TtsCacheParams.Kind.SCRIPT) =
        TtsSynthesisSnapshot("script:engine:1", kind,
            TtsEngineSetting(id = "engine", script = "captured"), voices.toList(), default,
            speechRate = 15, cacheSpeedKey = "50", cacheVoiceEnabled = true)

    @Test fun `冻结本书脚本声音时请求与缓存使用同一实际id`() {
        val frozen = snapshot()
        assertEquals("book", frozen.voice(null)?.id)
        assertEquals(frozen.voice(null)?.id, frozen.unitKey(chapter, "text", null).voiceKey)
        assertNotEquals(frozen.unitKey(chapter, "text", null), snapshot(voices[0]).unitKey(chapter, "text", null))
    }
    @Test fun `实际冻结工厂在旧开关关闭时只为本书覆盖强制音色键`() {
        val book = Book(bookUrl = "book")
        val engine = TtsEngineSetting(id = "engine", version = "captured", script = "captured")
        var config = TtsCastConfig()
        mockkObject(TtsCacheParams, TtsEngineStore, TtsCastStore, AppConfig)
        try {
            every { TtsCacheParams.kind(book) } returns TtsCacheParams.Kind.SCRIPT
            every { TtsCacheParams.engineSelection(book) } returns "script:engine"
            every { TtsCacheParams.scriptEngine(book) } returns engine
            every { TtsEngineStore.importedVoices(engine, any()) } returns voices
            every { TtsEngineStore.catalogueForEngine(engine, any(), any()) } returns voices
            every { TtsEngineStore.catalogueGeneration } returns 0L
            every { TtsEngineStore.engineForKey("script:engine") } returns engine
            every { TtsEngineStore.selectedVoiceForKey("script:engine") } answers {
                TtsEngineStore.importedSelectedVoiceId(engine.id)
            }
            every { TtsEngineStore.importedSelectedVoiceId(engine.id) } returns "global"
            every { TtsCastStore.voiceSnapshot("book") } answers {
                io.legado.app.help.ai.TtsCastVoiceSnapshot(config, 0L)
            }
            every { TtsCastStore.get("book") } answers { config }
            every { AppConfig.speechRatePlay } returns 10
            every { AppConfig.ttsCacheKeySpeed } returns true
            every { AppConfig.ttsCacheKeyVoice } returns false
            val legacy = TtsCacheParams.freezeSynthesis(book)
            assertFalse(legacy.cacheVoiceEnabled)
            assertNull(legacy.unitKey(chapter, "text", null).voiceKey)
            config = config.withSingleVoice("script:engine", "book")
            val frozen = TtsCacheParams.freezeSynthesis(book)
            assertTrue(frozen.cacheVoiceEnabled)
            assertEquals("script:engine:captured", frozen.engineKey)
            assertEquals("book", frozen.voice(null)?.id)
            assertEquals(frozen.voice(null)?.id, frozen.unitKey(chapter, "text", null).voiceKey)
            every { TtsEngineStore.importedSelectedVoiceId(engine.id) } returns "role"
            config = config.withSingleVoice("script:engine", "role")
            assertEquals("book", frozen.voice(null)?.id)
            assertEquals("role", TtsCacheParams.freezeSynthesis(book).voice(null)?.id)
        } finally {
            unmockkAll()
        }
    }
    @Test fun `旧配置无书覆盖时保留关闭可选音色键的行为`() {
        val frozen = snapshot(voices[0]).copy(cacheVoiceEnabled = false)
        assertNull(frozen.unitKey(chapter, "text", null).voiceKey)
        assertEquals("role", frozen.unitKey(chapter, "text", "role").voiceKey)
    }
    @Test fun `角色覆盖优先且空角色跟随本书声音`() {
        val frozen = snapshot()
        assertEquals("role", frozen.voice("role")?.id)
        assertEquals("book", frozen.voice("")?.id)
        assertEquals("role", frozen.unitKey(chapter, "text", "role").voiceKey)
        assertEquals("book", frozen.unitKey(chapter, "text", "").voiceKey)
    }
    @Test fun `排队后外部默认变化不会改变请求声音与缓存键`() {
        var global = voices[0]
        val frozen = snapshot(global)
        val key = frozen.unitKey(chapter, "text", null)
        global = voices[1]
        assertEquals("global", frozen.voice(null)?.id)
        assertEquals(key, frozen.unitKey(chapter, "text", null))
        assertNotEquals(key, snapshot(global).unitKey(chapter, "text", null))
        assertEquals("50", key.speedKey)
        assertEquals("captured", frozen.engine?.script)
    }
    @Test fun `HTTP不引入单人默认但保留原角色id与可选键语义`() {
        val frozen = snapshot(null, TtsCacheParams.Kind.HTTP).copy(cacheVoiceEnabled = false)
        assertNull(frozen.unitKey(chapter, "text", null).voiceKey)
        assertEquals("role", frozen.unitKey(chapter, "text", "role").voiceKey)
    }
    @Test fun `缺目录的旧角色id仍能按原id传给脚本`() {
        val frozen = snapshot()
        assertEquals("legacy-role", frozen.voice("legacy-role")?.id)
        assertEquals("legacy-role", frozen.unitKey(chapter, "text", "legacy-role").voiceKey)
    }
    @Test fun `角色类型兜底然后本书单人声音且关闭多人不沿用旁白`() {
        val role = TtsCastSpeaker("小林", kind = TtsSpeakerKind.MALE)
        val config = TtsCastConfig(enabled = true, speakers = listOf(role), maleVoiceId = "role")
            .withSingleVoice("script:engine", "book")
        assertEquals("role", snapshot().voice(config.voiceFor(role))?.id)
        assertEquals("book", snapshot().voice(config.copy(maleVoiceId = "").voiceFor(role))?.id)
        assertEquals("global", TtsCacheParams.resolveBookVoice(TtsCastConfig(), "script:engine", voices, voices[0])?.id)
        assertEquals("book", TtsCacheParams.resolveBookVoice(config, "script:engine", voices, voices[0])?.id)
        assertEquals("book", TtsCacheParams.resolveBookVoice(config.copy(enabled = false), "script:engine", voices, voices[0])?.id)
    }
}
