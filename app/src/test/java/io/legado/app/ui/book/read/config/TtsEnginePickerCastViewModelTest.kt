package io.legado.app.ui.book.read.config

import app.cash.turbine.test
import androidx.lifecycle.ViewModelStore
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.model.TtsCastAiPermission
import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsPickerAnalysis
import io.legado.app.domain.model.TtsPickerAnalysisResult
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerLocalAnalysis
import io.legado.app.domain.model.TtsPickerLocalAnalysisResult
import io.legado.app.domain.model.TtsPickerSpeaker
import io.legado.app.domain.model.TtsPickerVoice
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TtsEnginePickerCastViewModelTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())
    private val store = ViewModelStore()

    @After
    fun clearViewModels() = store.clear()

    private fun create(gateway: FakeCastGateway) = TtsEnginePickerCastViewModel(gateway).also {
        store.put("cast", it)
    }

    @Test
    fun `角色写入失败可恢复且切内置引擎仅成功后发送事件`() = runTest(main.dispatcher) {
        val gateway = FakeCastGateway().apply { changeFailures = 1 }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            vm.setEnabled(true)
            runCurrent()
            val failed = expectMostRecentItem()
            assertNotNull(failed.error)
            assertFalse(failed.busy)
            vm.engineChanges.test { expectNoEvents() }
            vm.switchToBuiltin()
            runCurrent()
            val saved = expectMostRecentItem()
            assertEquals(TtsPickerEngineKind.BUILTIN, saved.kind)
            assertEquals(true, saved.cast.enabled)
            assertFalse(saved.busy)
            vm.engineChanges.test { assertEquals(Unit, awaitItem()) }
        }
    }

    @Test
    fun `配置模型不代表本书授权且不妨碍本地识别`() = runTest(main.dispatcher) {
        val gateway = FakeCastGateway().apply { permission = TtsCastAiPermission(targetId = "target") }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            vm.analyze(true)
            runCurrent()
            vm.analyzeLocal()
            runCurrent()
            assertEquals(null, gateway.analyzedTarget)
            assertEquals(listOf("book-a" to 3), gateway.localTargets)
            val shown = expectMostRecentItem().aiPermission
            vm.setAiMode("other", TtsCastAiMode.MANUAL, shown)
            vm.setAiMode("book-a", TtsCastAiMode.MANUAL, shown)
            runCurrent()
            val pending = expectMostRecentItem().aiConfirmation
            assertNotNull(pending)
            assertTrue(gateway.permissions.isEmpty())
            vm.confirmAiMode(pending)
            runCurrent()
            assertEquals(TtsCastAiMode.MANUAL, expectMostRecentItem().aiPermission.mode)
            assertEquals(listOf("book-a" to TtsCastAiMode.MANUAL), gateway.permissions)
            assertTrue(gateway.changes.isEmpty())
            assertEquals(null, gateway.analyzedTarget)
            vm.analyze(false)
            runCurrent()
            assertEquals("book-a" to 3, gateway.analyzedTarget)
            assertEquals(TtsCastAiMode.MANUAL, gateway.permission.mode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `从手动扩大到自动必须重新确认且取消或换书后旧确认失效`() = runTest(main.dispatcher) {
        val gateway = FakeCastGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            vm.setAiMode("book-a", TtsCastAiMode.AUTO, expectMostRecentItem().aiPermission)
            runCurrent()
            val pending = requireNotNull(expectMostRecentItem().aiConfirmation)
            assertTrue(gateway.permissions.isEmpty())
            vm.confirmAiMode(null)
            vm.confirmAiMode(pending)
            runCurrent()
            assertEquals(null, expectMostRecentItem().aiConfirmation)
            vm.setAiMode("book-a", TtsCastAiMode.AUTO, gateway.permission)
            runCurrent()
            val old = requireNotNull(expectMostRecentItem().aiConfirmation)
            vm.bind("book-b", 3)
            runCurrent()
            vm.confirmAiMode(old)
            runCurrent()
            assertTrue(gateway.permissions.isEmpty())
            assertEquals(null, expectMostRecentItem().aiConfirmation)
        }
    }

    @Test
    fun `手动分析中可关闭本书AI且迟到结果不再配声或开启多人`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = voicedGateway(TtsPickerAnalysisResult(1, 1)).apply { analyzeGate = gate }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            vm.analyze(true)
            runCurrent()
            val running = expectMostRecentItem()
            assertTrue(running.analyzing)
            vm.setAiMode("book-a", TtsCastAiMode.OFF, running.aiPermission)
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            val off = expectMostRecentItem()
            assertEquals(TtsCastAiMode.OFF, off.aiPermission.mode)
            assertFalse(off.analyzing || off.busy || off.cast.enabled)
            assertEquals(null, off.result)
            assertEquals(listOf("book-a" to TtsCastAiMode.OFF), gateway.permissions)
            assertTrue(gateway.changes.isEmpty())
            vm.castChanges.test { expectNoEvents() }
        }
    }

    @Test
    fun `分析固定书和章节且过期结果不覆盖新书`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = FakeCastGateway().apply { analyzeGate = gate }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("old-book", 7)
            runCurrent()
            vm.analyze(false)
            runCurrent()
            vm.bind("new-book", 12)
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals("old-book" to 7, gateway.analyzedTarget)
            assertEquals(TtsEnginePickerCastFeedback.NONE, state.feedback)
            assertFalse(state.cast.enabled)
            assertFalse(state.analyzing)
        }
    }

    @Test
    fun `没有进展的分析失败保留失败反馈并解除忙态`() = runTest(main.dispatcher) {
        val gateway = FakeCastGateway().apply {
            analysis = TtsPickerAnalysis(TtsPickerCast(), TtsPickerAnalysisResult(0, 0, 2))
        }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 5)
            runCurrent()
            vm.analyze(true)
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals(TtsEnginePickerCastFeedback.FAILED, state.feedback)
            assertFalse(state.analyzing)
        }
    }

    @Test
    fun `已有角色但本次全部失败不分配音色不开多人且不通知播放器`() = runTest(main.dispatcher) {
        val gateway = voicedGateway(TtsPickerAnalysisResult(0, 0, 2, complete = false))
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 5)
            runCurrent()
            vm.analyze(true)
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals(TtsEnginePickerCastFeedback.FAILED, state.feedback)
            assertFalse(state.cast.enabled)
            assertTrue(gateway.changes.isEmpty())
            vm.castChanges.test { expectNoEvents() }
        }
    }

    @Test
    fun `没有结果或结果已过期均不自动修改已有角色配置`() = runTest(main.dispatcher) {
        for (result in listOf(null, TtsPickerAnalysisResult(0, 0, superseded = true))) {
            val gateway = voicedGateway(result)
            val vm = create(gateway)
            vm.state.test {
                vm.bind("book-a", 5)
                runCurrent()
                vm.analyze(true)
                runCurrent()
                assertFalse(expectMostRecentItem().cast.enabled)
                assertTrue(gateway.changes.isEmpty())
                vm.castChanges.test { expectNoEvents() }
            }
        }
    }

    @Test
    fun `全部未定或没有对白时不因已有名册补声开多人`() = runTest(main.dispatcher) {
        for (unassigned in listOf(0, 2)) {
            val result = TtsPickerAnalysisResult(0, 0, unknownLines = unassigned)
            val gateway = voicedGateway(result)
            val vm = create(gateway)
            vm.state.test {
                vm.bind("book-a", 5)
                runCurrent()
                vm.analyze(false)
                runCurrent()
                val state = expectMostRecentItem()
                assertFalse(state.cast.enabled)
                assertTrue(gateway.changes.isEmpty())
                assertEquals(if (unassigned == 0) TtsEnginePickerCastFeedback.NOTHING
                    else TtsEnginePickerCastFeedback.ANALYZED, state.feedback)
                vm.castChanges.test { expectNoEvents() }
            }
        }
    }

    @Test
    fun `完整缓存可启用多人且只发送一次真实模式变更`() = runTest(main.dispatcher) {
        val gateway = voicedGateway(TtsPickerAnalysisResult(0, 0, complete = true, assignedLines = 1, fromCache = true))
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 5)
            runCurrent()
            vm.analyze(false)
            runCurrent()
            assertTrue(expectMostRecentItem().cast.enabled)
            assertEquals(listOf(TtsPickerCastChange.AssignVoices, TtsPickerCastChange.Enabled(true)), gateway.changes)
            vm.castChanges.test {
                assertEquals(TtsEnginePickerCastApplied("book-a", true), awaitItem())
                expectNoEvents()
            }
        }
    }

    @Test
    fun `多人已开启时补归属不重发模式事件`() = runTest(main.dispatcher) {
        val gateway = voicedGateway(TtsPickerAnalysisResult(0, 3, complete = false, remainingLines = 2)).apply {
            cast = cast.copy(enabled = true)
            analysis = TtsPickerAnalysis(cast, analysis?.result)
        }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 5)
            runCurrent()
            vm.analyze(false)
            runCurrent()
            assertTrue(expectMostRecentItem().cast.enabled)
            assertEquals(listOf(TtsPickerCastChange.AssignVoices), gateway.changes)
            vm.castChanges.test { expectNoEvents() }
        }
    }

    @Test
    fun `部分批次成功可应用已保存进展并开启多人`() = runTest(main.dispatcher) {
        val gateway = voicedGateway(TtsPickerAnalysisResult(0, 2, 1, complete = false, remainingLines = 4))
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 5)
            runCurrent()
            vm.analyze(false)
            runCurrent()
            val state = expectMostRecentItem()
            assertTrue(state.cast.enabled)
            assertEquals(TtsEnginePickerCastFeedback.ANALYZED, state.feedback)
            vm.castChanges.test { assertEquals(TtsEnginePickerCastApplied("book-a", true), awaitItem()) }
        }
    }

    @Test
    fun `换声写入失败保留选声目标并可在原页重试`() = runTest(main.dispatcher) {
        val gateway = FakeCastGateway().apply { changeFailures = 1 }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            val target = TtsEnginePickerVoiceTarget(speaker = "Alice")
            vm.selectVoice(target)
            runCurrent()
            vm.saveVoice("voice-new")
            runCurrent()
            val failed = expectMostRecentItem()
            assertEquals(target, failed.voiceTarget)
            assertNotNull(failed.error)
            assertFalse(failed.busy)
            vm.saveVoice("voice-new")
            runCurrent()
            val saved = expectMostRecentItem()
            assertEquals(null, saved.voiceTarget)
            assertEquals(TtsEnginePickerCastFeedback.SAVED, saved.feedback)
        }
    }

    @Test
    fun `换声保存完成前保留面板且重复点击不再写入`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = FakeCastGateway().apply { changeGate = gate }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            val target = TtsEnginePickerVoiceTarget(kind = io.legado.app.domain.model.TtsPickerSpeakerKind.NARRATOR)
            vm.selectVoice(target)
            vm.saveVoice("narrator-new")
            runCurrent()
            assertEquals(target, expectMostRecentItem().voiceTarget)
            vm.saveVoice("duplicate")
            vm.selectVoice(null)
            runCurrent()
            assertEquals(target, expectMostRecentItem().voiceTarget)
            assertEquals(1, gateway.changes.size)
            gate.complete(Unit)
            runCurrent()
            assertEquals(null, expectMostRecentItem().voiceTarget)
        }
    }

    @Test
    fun `换书后过期换声结果不关闭新书选声页`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = FakeCastGateway().apply { changeGate = gate }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("old-book", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("old-voice")
            runCurrent()
            vm.bind("new-book", 2)
            runCurrent()
            val newTarget = TtsEnginePickerVoiceTarget(speaker = "Bob")
            vm.selectVoice(newTarget)
            gate.complete(Unit)
            runCurrent()
            val latest = expectMostRecentItem()
            assertEquals(newTarget, latest.voiceTarget)
            assertEquals(TtsEnginePickerCastFeedback.NONE, latest.feedback)
        }
    }

    @Test
    fun `未配置模型仍可本地识别且不调用AI或自动分配音色`() = runTest(main.dispatcher) {
        val gateway = FakeCastGateway().apply { modelConfigured = false }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            vm.analyzeLocal()
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals(listOf("book-a" to 3), gateway.localTargets)
            assertEquals(null, gateway.analyzedTarget)
            assertEquals(TtsEnginePickerLocalCastFeedback.ANALYZED, state.localFeedback)
            assertEquals(1, state.localResult?.addedSpeakers)
            assertEquals(listOf("Alice"), state.cast.speakers.map { it.name })
            assertFalse(state.cast.enabled)
            assertFalse(state.localAnalyzing)
            assertFalse(state.analyzing)
            assertEquals(null, state.result)
            assertTrue(gateway.changes.isEmpty())
            vm.castChanges.test { expectNoEvents() }
        }
    }

    @Test
    fun `本地识别使用独立忙态且拦截重复识别和并发AI`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = FakeCastGateway().apply { localGate = gate }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            vm.analyzeLocal()
            runCurrent()
            val running = expectMostRecentItem()
            assertTrue(running.localAnalyzing)
            assertFalse(running.analyzing)
            assertFalse(running.busy)
            vm.analyzeLocal()
            vm.analyze(false)
            runCurrent()
            assertEquals(1, gateway.localTargets.size)
            assertEquals(null, gateway.analyzedTarget)
            gate.complete(Unit)
            runCurrent()
            assertFalse(expectMostRecentItem().localAnalyzing)
            vm.analyze(false)
            runCurrent()
            val analyzed = expectMostRecentItem()
            assertNotNull(analyzed.result)
            assertNotNull(analyzed.localResult)
            assertEquals("book-a" to 3, gateway.analyzedTarget)
        }
    }

    @Test
    fun `同书换章立即取消本地识别并拒绝迟到结果`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = FakeCastGateway().apply { localGate = gate }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            vm.analyzeLocal()
            runCurrent()
            vm.bind("book-a", 4)
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            val state = expectMostRecentItem()
            assertFalse(state.localAnalyzing)
            assertEquals(TtsEnginePickerLocalCastFeedback.NONE, state.localFeedback)
            assertEquals(null, state.localResult)
            assertTrue(state.cast.speakers.isEmpty())
            gateway.localGate = null
            vm.analyzeLocal()
            runCurrent()
            assertEquals(listOf("book-a" to 3, "book-a" to 4), gateway.localTargets)
        }
    }

    @Test
    fun `本地失败保留AI结果且可独立重试`() = runTest(main.dispatcher) {
        val gateway = FakeCastGateway().apply { localFailures = 1 }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 3)
            runCurrent()
            vm.analyze(false)
            runCurrent()
            val aiResult = expectMostRecentItem().result
            vm.analyzeLocal()
            runCurrent()
            val failed = expectMostRecentItem()
            assertEquals(TtsEnginePickerLocalCastFeedback.FAILED, failed.localFeedback)
            assertNotNull(failed.localError)
            assertEquals(null, failed.error)
            assertEquals(aiResult, failed.result)
            assertEquals(TtsEnginePickerCastFeedback.ANALYZED, failed.feedback)
            assertFalse(failed.localAnalyzing)
            vm.analyzeLocal()
            runCurrent()
            val retried = expectMostRecentItem()
            assertEquals(TtsEnginePickerLocalCastFeedback.ANALYZED, retried.localFeedback)
            assertEquals(null, retried.localError)
            assertEquals(aiResult, retried.result)
        }
    }

    private fun voicedGateway(result: TtsPickerAnalysisResult?) = FakeCastGateway().apply {
        kind = TtsPickerEngineKind.BUILTIN
        voices = listOf(TtsPickerVoice("voice", "Voice"))
        cast = TtsPickerCast(speakers = listOf(TtsPickerSpeaker("Alice", voiceId = "manual")))
        analysis = TtsPickerAnalysis(cast, result)
    }

    // 与真 Gateway 同步：按 URL 访问配置、写返回最新配置，分析可延迟；不复制分配算法。
    private class FakeCastGateway : TtsPickerCastGateway {
        var changeFailures = 0
        val permissions = mutableListOf<Pair<String, TtsCastAiMode>>()
        var permission = TtsCastAiPermission(TtsCastAiMode.MANUAL, "target", "grant")
        var modelConfigured = true
        var localFailures = 0
        var localGate: CompletableDeferred<Unit>? = null
        val localTargets = mutableListOf<Pair<String, Int>>()
        var changeGate: CompletableDeferred<Unit>? = null
        var analyzeGate: CompletableDeferred<Unit>? = null
        var analyzedTarget: Pair<String, Int>? = null
        var analysis: TtsPickerAnalysis? = TtsPickerAnalysis(TtsPickerCast(enabled = true), TtsPickerAnalysisResult(1, 1))
        var cast = TtsPickerCast()
        var kind = TtsPickerEngineKind.SYSTEM
        var voices = emptyList<TtsPickerVoice>()
        val changes = mutableListOf<TtsPickerCastChange>()

        override fun observeCast(bookUrl: String): Flow<TtsPickerCastSnapshot> =
            flowOf(TtsPickerCastSnapshot(cast = cast, kind = kind, voices = voices, modelConfigured = modelConfigured,
                aiPermission = permission,
                engineKey = if (kind == TtsPickerEngineKind.BUILTIN) "builtin" else "system"))

        override suspend fun setCastAiMode(
            bookUrl: String, mode: TtsCastAiMode, shown: TtsCastAiPermission,
        ): TtsCastAiPermission {
            permissions += bookUrl to mode
            permission = shown.copy(mode = mode, grantId = if (mode == TtsCastAiMode.OFF) "" else "new")
            return permission
        }

        override suspend fun changeCast(
            bookUrl: String, change: TtsPickerCastChange, permission: TtsCastAiPermission?,
        ): TtsPickerCast {
            if (permission != null) assertEquals(this.permission, permission)
            changes += change
            changeGate?.let { withContext(NonCancellable) { it.await() } }
            if (changeFailures-- > 0) throw IOException("cast write failed")
            if (change is TtsPickerCastChange.Enabled) cast = cast.copy(enabled = change.value)
            return cast
        }

        override suspend fun useBuiltin(bookUrl: String): TtsPickerCast {
            kind = TtsPickerEngineKind.BUILTIN
            cast = cast.copy(enabled = true)
            return cast
        }

        override suspend fun discoverLocalChapter(bookUrl: String, chapterIndex: Int): TtsPickerLocalAnalysis {
            localTargets += bookUrl to chapterIndex
            localGate?.let { withContext(NonCancellable) { it.await() } }
            if (localFailures-- > 0) throw IOException("local discovery failed")
            return TtsPickerLocalAnalysis(
                cast.copy(speakers = listOf(TtsPickerSpeaker("Alice"))),
                TtsPickerLocalAnalysisResult(1, 1, 2, 1),
            )
        }

        override suspend fun analyzeChapter(
            bookUrl: String, chapterIndex: Int, force: Boolean, permission: TtsCastAiPermission,
        ): TtsPickerAnalysis? {
            analyzedTarget = bookUrl to chapterIndex
            analyzeGate?.let { withContext(NonCancellable) { it.await() } }
            analysis?.let { cast = it.cast }
            return analysis
        }
    }
}
