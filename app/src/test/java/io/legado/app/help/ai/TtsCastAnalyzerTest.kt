package io.legado.app.help.ai

import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 使用内存边界验证分批、重试及取消；不访问模型、偏好或 Android。仅交付测试源。 */
class TtsCastAnalyzerTest {
    private val ref = AiModelRef("provider", "model")
    private class Access : TtsCastAnalysisAccess {
        var config = TtsCastConfig(enabled = true, speakers = listOf(TtsCastSpeaker("小林", voiceId = "manual")))
        var revision = 0L
        var cached: TtsCastChapterAttribution? = null
        var calls = 0
        var writes = 0
        var failAt = -1
        var cancellation: CancellationException? = null
        var manualEditDuringRequest = false
        var modelChangedDuringRequest = false
        var modelCurrent = true
        var manualEditDuringRead = false
        var modelChangedDuringRead = false
        var rowsOverride: String? = null
        override fun snapshot(bookUrl: String) = TtsCastAnalysisSnapshot(config, revision)
        override fun isCurrent(bookUrl: String, revision: Long) = this.revision == revision
        override fun isModelCurrent(ref: AiModelRef, fingerprint: String) = modelCurrent
        override fun mergeSpeakers(bookUrl: String, revision: Long, speakers: List<TtsCastSpeaker>): TtsCastConfig? {
            if (!isCurrent(bookUrl, revision)) return null
            config = config.mergeAiSpeakers(speakers)
            return config
        }
        override suspend fun read(identity: TtsCastChapterIdentity): TtsCastChapterAttribution? {
            if (manualEditDuringRead) { revision++; config = config.copy(unknownVoiceId = "new-manual") }
            if (modelChangedDuringRead) modelCurrent = false
            return cached?.takeIf { it.matches(identity) }
        }
        override suspend fun write(attribution: TtsCastChapterAttribution): Boolean {
            cached = attribution
            writes++
            return true
        }
        override suspend fun generate(ref: AiModelRef, messages: List<AiMessage>): AiResult {
            calls++
            if (modelChangedDuringRequest) modelCurrent = false
            rowsOverride?.let { return AiResult(it, "fake-model") }
            cancellation?.let { throw it }
            if (manualEditDuringRequest) { revision++; config = config.copy(unknownVoiceId = "new-manual") }
            if (calls == failAt) throw java.io.IOException("synthetic failure")
            val ids = Regex("(?m)^\\[(\\d+)]").findAll(messages.last().content).map { it.groupValues[1].toInt() }.toList()
            return AiResult("{\"speakers\":[],\"lines\":[" + ids.joinToString(",") {
                "{\"i\":$it,\"speaker\":\"小林\"}"
            } + "]}", "fake-model")
        }
    }
    private suspend fun analyze(access: Access, count: Int, force: Boolean = false) = TtsCastAnalyzer.analyze(
        bookUrl = "book", paragraphs = List(count) { "“好。”" }, chapterIndex = 3,
        chapterTitle = null, ref = ref, force = force, sourceIdentity = "source",
        modelFingerprint = "model-v1", access = access,
    )

    @Test fun `一批失败不标整章完成且下次只补失败片段`() = runTest {
        val access = Access().also { it.failAt = 2 }
        val first = analyze(access, 41)!!
        assertEquals(1, first.failedChunks)
        assertFalse(first.complete)
        assertFalse(access.cached!!.complete)
        assertEquals(40, access.cached!!.assignments.size)
        access.failAt = -1
        val second = analyze(access, 41)!!
        assertTrue(second.complete)
        assertEquals(3, access.calls)
        assertEquals(1, second.resolvedLines)
        assertEquals("manual", second.config.speakers.single().voiceId)
        val cached = analyze(access, 41)!!
        assertTrue(cached.complete)
        assertEquals(0, cached.resolvedLines)
        assertEquals(0, cached.failedChunks)
        assertEquals(0, cached.remainingLines)
        assertEquals(3, access.calls)
    }

    @Test fun `完整缓存读取期间手工编辑不得返回成功`() = runTest {
        val access = Access()
        assertTrue(analyze(access, 1)!!.complete)
        access.manualEditDuringRead = true
        val result = analyze(access, 1)!!
        assertTrue(result.superseded)
        assertFalse(result.complete)
        assertEquals(1, access.calls)
        assertEquals("new-manual", access.config.unknownVoiceId)
    }

    @Test fun `完整缓存读取期间模型改变不得返回成功`() = runTest {
        val access = Access()
        assertTrue(analyze(access, 1)!!.complete)
        access.modelChangedDuringRead = true
        val result = analyze(access, 1)!!
        assertTrue(result.superseded)
        assertFalse(result.complete)
        assertEquals(1, access.calls)
    }

    @Test fun `超过单次上限仍可继续分析而非假标完成`() = runTest {
        val access = Access()
        val first = analyze(access, 121)!!
        assertFalse(first.complete)
        assertEquals(1, first.remainingLines)
        assertEquals(3, access.calls)
        val next = analyze(access, 121)!!
        assertTrue(next.complete)
        assertEquals(4, access.calls)
    }

    @Test fun `取消原异常透传且不写完成状态`() = runTest {
        val access = Access()
        val cancellation = CancellationException("stop")
        access.cancellation = cancellation
        try {
            analyze(access, 1)
            fail("CancellationException must escape")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
        assertTrue(access.cached?.complete != true)
    }

    @Test fun `分析期间人工编辑使在途结果过期且不覆盖配置`() = runTest {
        val access = Access().also { it.manualEditDuringRequest = true }
        val result = analyze(access, 1)!!
        assertTrue(result.superseded)
        assertFalse(result.complete)
        assertEquals("new-manual", access.config.unknownVoiceId)
        assertTrue(access.cached?.complete != true)
    }

    @Test fun `重复越界行号丢弃不能冒充已解决`() {
        val config = Access().config
        val segments = TtsDialogueSplitter.splitChapter(listOf("“好。”“好。”"), config)
        val questions = segments.mapIndexed { index, s -> TtsCastQuestion(index, TtsCastSegmentKey.of(s), s.text, s.text) }
        val parsed = TtsCastAnalysisParser.parse(
            """{"speakers":[],"lines":[{"i":0,"speaker":"小林"},{"i":0,"speaker":"小林"},{"i":999,"speaker":"小林"},{"i":1,"speaker":null}]}""",
            config, questions,
        )
        assertTrue(parsed.assignments.isEmpty())
        assertEquals(listOf(questions[1].key), parsed.reviewed)
    }

    @Test fun `模型配置变化使在途结果过期且不写缓存`() = runTest {
        val access = Access().also { it.modelChangedDuringRequest = true }
        val result = analyze(access, 1)!!
        assertTrue(result.superseded)
        assertFalse(result.complete)
        assertEquals(0, access.writes)
    }

    @Test fun `遗漏行继续待补而显式null完成检查并用未知音色`() = runTest {
        val access = Access().also { it.rowsOverride = """{"speakers":[],"lines":[{"i":0,"speaker":null}]}""" }
        val first = analyze(access, 2)!!
        assertFalse(first.complete)
        assertEquals(1, first.remainingLines)
        assertEquals(1, access.cached!!.reviewed.size)
        assertTrue(access.cached!!.assignments.isEmpty())
        access.rowsOverride = null
        val next = analyze(access, 2)!!
        assertTrue(next.complete)
        assertEquals(2, access.calls)
    }

    @Test fun `AI合并保持手动类型音色别名并识别人工改名`() {
        val manual = TtsCastSpeaker("新名", aliases = listOf("旧名"), kind = TtsSpeakerKind.FEMALE,
            voiceId = "voice", kindManuallySet = true)
        val merged = TtsCastConfig(speakers = listOf(manual)).mergeAiSpeakers(
            listOf(TtsCastSpeaker("旧名", kind = TtsSpeakerKind.MALE, voiceId = "ai-voice")))
        assertEquals(1, merged.speakers.size)
        assertEquals("新名", merged.speakers.single().name)
        assertEquals("voice", merged.speakers.single().voiceId)
        assertEquals(TtsSpeakerKind.FEMALE, merged.speakers.single().kind)
    }
}
