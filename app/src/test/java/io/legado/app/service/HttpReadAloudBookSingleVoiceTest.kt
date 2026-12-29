package io.legado.app.service

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.help.ai.TtsCastChapterIdentity
import io.legado.app.help.ai.TtsCastManualChapterIdentity
import io.legado.app.help.ai.TtsCastPlayPlan
import io.legado.app.help.tts.*
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test

/** 调用服务实际使用的准备结果适配器；不创建Android Service/播放器，不运行JVM。 */
class HttpReadAloudBookSingleVoiceTest {
    private val voices = listOf(TtsVoice("global", "默认"), TtsVoice("local", "本书"))
    private fun prepared(config: TtsCastConfig, key: String = "script:test") = HttpReadAloudCastPreparation(
        request = HttpReadAloudCastRequest(Book(bookUrl = "book"), mockk<TextChapter>(), listOf("text"), "source", null, false, null),
        modelRef = AiModelRef.NONE,
        identity = TtsCastChapterIdentity.create("book", 0, listOf("text"), "source", "model", "rev"),
        manualIdentity = TtsCastManualChapterIdentity.create("book", 0, listOf("text"), "source"),
        config = config, manualRevision = 0, attribution = null, manualAttribution = null,
        plan = TtsCastPlayPlan.EMPTY,
        engineKey = "fingerprint", engineKind = TtsCacheParams.Kind.SCRIPT,
        engine = TtsEngineSetting(id = "test", version = "1"), voices = voices, defaultVoice = voices.first(),
        speechRate = 15, playbackSpeed = 1f, streamAudio = false,
        cacheEngineKey = "$key:1", cacheSpeedKey = "50", cacheVoiceEnabled = false,
    )
    @Test fun `服务准备冻结本书默认且同一实际id用于缓存和请求`() {
        val config = TtsCastConfig().withSingleVoice("script:test", "local")
        val frozen = prepared(config).withBookVoice("script:test")
        val chapter = BookChapter(url = "c", index = 0, bookUrl = "book")
        assertEquals("local", frozen.voice(null)?.id)
        assertEquals("local", frozen.cacheUnitKey(chapter, "text", null).voiceKey)
        assertEquals(frozen.cacheUnitKey(chapter, "text", null), frozen.frozenSynthesis().unitKey(chapter, "text", null))
        assertEquals(frozen.voice(null), frozen.frozenSynthesis().voice(null))
        assertEquals("role", frozen.voice("role")?.id)
        assertEquals("role", frozen.cacheUnitKey(chapter, "text", "role").voiceKey)
        assertTrue(frozen.cacheVoiceEnabled)
        assertNotEquals(prepared(config).engineKey, frozen.engineKey)
    }
    @Test fun `自动许可只改变分析资格不改变播放输入`() {
        val off = prepared(TtsCastConfig(enabled = true))
        val auto = off.copy(aiPermission = io.legado.app.domain.model.TtsCastAiPermission(
            io.legado.app.domain.model.TtsCastAiMode.AUTO, "target", "grant"))
        assertTrue(auto.analysisReady)
        assertFalse(off.analysisReady)
        assertTrue(off.hasSameInputs(auto))
        assertFalse(auto.isAnalysisCompatible(off))
    }
    @Test fun `旧配置保持原默认另一本引擎覆盖不能串用`() {
        val config = TtsCastConfig().withSingleVoice("script:other", "local")
        assertEquals("global", prepared(config).withBookVoice("script:test").voice(null)?.id)
        assertEquals("global", prepared(TtsCastConfig()).withBookVoice("script:test").voice(null)?.id)
    }
    @Test fun `服务缓存版本来自捕获脚本而非后来路由且适配可重复`() {
        val base = prepared(TtsCastConfig()).copy(
            engine = TtsEngineSetting(id = "test", version = "captured"),
            cacheEngineKey = "script:test:later",
        )
        val frozen = base.withBookVoice()
        assertEquals("script:test:captured", frozen.cacheEngineKey)
        assertNotEquals(base.engineKey, frozen.engineKey)
        assertEquals(frozen, frozen.withBookVoice())
        assertEquals(base.defaultVoice, frozen.defaultVoice)
    }
    @Test fun `书声音变化使输入签名不同但不改变章坐标或已有角色配置`() {
        val one = prepared(TtsCastConfig()).withBookVoice("script:test")
        val two = one.copy(config = one.config.withSingleVoice("script:test", "local")).withBookVoice("script:test")
        assertFalse(one.hasSameInputs(two))
        assertEquals(one.identity, two.identity)
        assertEquals(one.plan, two.plan)
        assertEquals(one.manualRevision, two.manualRevision)
    }
}