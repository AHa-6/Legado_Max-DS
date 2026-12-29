package io.legado.app.help.ai

import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsCastAiPermission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 使用内存边界验证分批、重试及取消；不访问模型、偏好或 Android。仅交付测试源。 */
class TtsCastAnalyzerTest {
    private val ref = AiModelRef("provider", "model")
    private class Access : TtsCastAnalysisAccess {
        var config = TtsCastConfig(enabled = true, speakers = listOf(TtsCastSpeaker("小林", voiceId = "manual")))
        var permissionCurrent = true
        var revokeDuringRequest = false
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
        var lastRequest = ""
        override fun snapshot(bookUrl: String) = TtsCastAnalysisSnapshot(config, revision)
        override fun isCurrent(bookUrl: String, revision: Long) = permissionCurrent && this.revision == revision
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
            lastRequest = messages.last().content
            if (revokeDuringRequest) permissionCurrent = false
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
    private suspend fun analyze(
        access: Access, count: Int, force: Boolean = false,
        mode: TtsCastAiMode = TtsCastAiMode.MANUAL, automatic: Boolean = false,
        rows: List<String> = List(count) { "“好。”" },
    ) = TtsCastAnalyzer.analyze(
        permission = TtsCastAiPermission(mode, "target", "grant"), automatic = automatic,
        bookUrl = "book", paragraphs = rows, chapterIndex = 3,
        chapterTitle = null, ref = ref, force = force, sourceIdentity = "source",
        modelFingerprint = "model-v1", access = access,
    )

    @Test fun `本书禁用时多人模式和强制重识别均不发请求也不写缓存`() = runTest {
        val access = Access()
        assertNull(analyze(access, 1, mode = TtsCastAiMode.OFF, automatic = true))
        assertNull(analyze(access, 1, force = true, mode = TtsCastAiMode.OFF))
        assertNull(analyze(access, 1, automatic = true))
        assertEquals(0, access.calls)
        assertEquals(0, access.writes)
    }

    @Test fun `自动分析还需开启多人而手动许可不要求先开多人`() = runTest {
        val access = Access()
        access.config = access.config.copy(enabled = false)
        assertNull(analyze(access, 1, mode = TtsCastAiMode.AUTO, automatic = true))
        assertTrue(analyze(access, 1)!!.complete)
        access.config = access.config.copy(enabled = true)
        assertTrue(analyze(access, 2, mode = TtsCastAiMode.AUTO, automatic = true)!!.complete)
        assertEquals(2, access.calls)
    }

    @Test fun `首批发送后撤销不得写回也不发第二批`() = runTest {
        val access = Access().also { it.revokeDuringRequest = true }
        assertTrue(analyze(access, 41, force = true)!!.superseded)
        assertEquals(1, access.calls)
        assertEquals(0, access.writes)
        assertTrue(access.config.analyzedChapters.isEmpty())
        assertEquals("manual", access.config.speakers.single().voiceId)
    }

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
        assertEquals(41, second.assignedLines)
        assertEquals(0, second.unknownLines)
        assertEquals("manual", second.config.speakers.single().voiceId)
        val cached = analyze(access, 41)!!
        assertTrue(cached.complete)
        assertEquals(0, cached.resolvedLines)
        assertTrue(cached.fromCache)
        assertEquals(41, cached.assignedLines)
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
        assertEquals(1, first.unknownLines)
        assertEquals(1, access.cached!!.reviewed.size)
        assertTrue(access.cached!!.assignments.isEmpty())
        access.rowsOverride = null
        val next = analyze(access, 2)!!
        assertTrue(next.complete)
        assertEquals(2, access.calls)
    }

    @Test fun `相同台词按各自前后文提问并写回独立键`() = runTest {
        val access = Access()
        val rows = listOf("小林：嗯？", "“嗯？“他敲门，“嗯？“")
        val result = analyze(access, 3, rows = rows)!!
        assertEquals(3, result.questionCount)
        assertEquals(3, result.assignedLines)
        assertTrue(access.lastRequest.contains("前文："))
        assertTrue(access.lastRequest.contains("后文："))
        val keys = TtsDialogueSplitter.splitChapter(rows, access.config).filter { it.isDialogue }
            .map { TtsCastSegmentKey.of(it) }
        assertEquals(keys, access.cached!!.assignments.map { it.key })
        assertEquals(3, keys.distinct().size)
    }

    @Test fun `明确姓名与模型互换时不强配也不把未定当待补`() = runTest {
        val access = Access()
        access.config = access.config.copy(speakers = access.config.speakers + TtsCastSpeaker("小吴"))
        val rows = listOf("小林：嗯？", "小吴说：“走。”", "“好。”小林答。", "“谁？”", "小乔：嗯？")
        access.rowsOverride = """{"speakers":[],"lines":[
            {"i":0,"speaker":"小吴"},{"i":1,"speaker":"小林"},{"i":2,"speaker":"小吴"},
            {"i":3,"speaker":null},{"i":4,"speaker":"小林"}]}"""
        val result = analyze(access, rows.size, rows = rows)!!
        assertTrue(result.complete)
        assertEquals(0, result.remainingLines)
        assertEquals(rows.size, result.unknownLines)
        assertEquals(0, result.assignedLines)
        val cache = access.cached!!
        val split = TtsDialogueSplitter.splitChapter(rows, access.config)
        assertTrue(cache.applyTo(split, access.config, cache.identity).filter { it.isDialogue }.all { it.speaker == null })
        assertEquals(rows.size, analyze(access, rows.size, rows = rows)!!.unknownLines)
        assertEquals(1, access.calls)
    }

    @Test fun `同段接话只核对本句前后的归因并保护下一句的标签`() = runTest {
        val access = Access()
        access.config = access.config.copy(speakers = access.config.speakers + TtsCastSpeaker("小吴"))
        val rows = listOf("雨停了。小林说：“走。”小吴笑道：“好。”“慢点。”小林答。小吴问：“什么？”")
        access.rowsOverride = """{"speakers":[],"lines":[
            {"i":0,"speaker":"小林"},{"i":1,"speaker":"小林"},
            {"i":2,"speaker":"小吴"},{"i":3,"speaker":"小吴"}]}"""
        val result = analyze(access, 4, rows = rows)!!
        assertTrue(result.complete)
        assertEquals(2, result.unknownLines)
        assertEquals(listOf(0, 3), access.cached!!.assignments.map { it.key.dialogueIndex })
        assertEquals(listOf("小林", "小吴"), access.cached!!.assignments.map { it.speakerName })
    }

    @Test fun `代词引出的听者不能当说话人但不强猜代词指代`() = runTest {
        val access = Access()
        access.config = access.config.copy(speakers = access.config.speakers +
            TtsCastSpeaker("吴江", aliases = listOf("小吴")))
        val rows = listOf("走廊灯亮了，他跟小吴说道：“早。”", "她对小吴说：“晚安。”",
            "小林上前扯住小吴道：“慢着。”", "小吴慌了道：“等一下！”")
        access.rowsOverride = """{"speakers":[],"lines":[
            {"i":0,"speaker":"吴江"},{"i":1,"speaker":"小林"},
            {"i":2,"speaker":"小吴"},{"i":3,"speaker":"小林"}]}"""
        val result = analyze(access, 4, rows = rows)!!
        assertEquals(1, result.assignedLines)
        assertEquals(3, result.unknownLines)
        assertEquals(1, access.cached!!.assignments.single().key.paragraphIndex)
        assertEquals(0, result.remainingLines)
    }

    @Test fun `同批新正名不被较早的别名声明吞掉且不受返回顺序影响`() = runTest {
        val first = """{"name":"小周","aliases":["小吴"]}"""
        val second = """{"name":"小吴"}"""
        for (order in listOf("$first,$second", "$second,$first")) {
            val access = Access()
            access.rowsOverride = """{"speakers":[$order],"lines":[
                {"i":0,"speaker":"小周"},{"i":1,"speaker":"小吴"}]}"""
            val rows = listOf("小周说：“走。”小吴说：“好。”")
            val result = analyze(access, 2, rows = rows)!!
            assertEquals(2, result.addedSpeakers)
            assertEquals(2, result.assignedLines)
            assertEquals("小吴", result.config.matchSpeaker("小吴")?.name)
            assertTrue(result.config.speaker("小周")!!.aliases.isEmpty())
        }
    }

    @Test fun `旧别名不被抢占且同批争用的别名不写入名册`() = runTest {
        val access = Access()
        val original = TtsCastSpeaker("林川", aliases = listOf("小林"), voiceId = "fixed")
        access.config = access.config.copy(speakers = listOf(original))
        val rows = listOf("小林说：“阿青，问问小吴和小周，阿吴来了吗？”")
        access.rowsOverride = """{"speakers":[
            {"name":"小吴","aliases":["小林","阿青","阿吴"]},
            {"name":"小周","aliases":["阿青"]}],"lines":[{"i":0,"speaker":"小林"}]}"""
        val result = analyze(access, 1, rows = rows)!!
        assertEquals(original, result.config.matchSpeaker("小林"))
        assertEquals(listOf("阿吴"), result.config.speaker("小吴")!!.aliases)
        assertTrue(result.config.speaker("小周")!!.aliases.isEmpty())
        assertEquals("小林", access.cached!!.assignments.single().speakerName)
    }

    @Test fun `完整缓存按当前名册重新统计失效的称呼`() = runTest {
        val access = Access()
        assertEquals(1, analyze(access, 1)!!.assignedLines)
        access.config = access.config.copy(speakers = emptyList())
        val cached = analyze(access, 1)!!
        assertTrue(cached.fromCache)
        assertEquals(0, cached.assignedLines)
        assertEquals(1, cached.unknownLines)
        assertEquals(1, access.calls)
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
