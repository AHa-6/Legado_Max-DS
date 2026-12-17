package io.legado.app.ui.book.read.config

import app.cash.turbine.test
import androidx.lifecycle.ViewModelStore
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.model.TtsPickerAnalysis
import io.legado.app.domain.model.TtsPickerAnalysisResult
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngineKind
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
    fun `完整缓存可启用多人且只发送一次真实模式变更`() = runTest(main.dispatcher) {
        val gateway = voicedGateway(TtsPickerAnalysisResult(0, 0, complete = true))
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

    private fun voicedGateway(result: TtsPickerAnalysisResult?) = FakeCastGateway().apply {
        kind = TtsPickerEngineKind.BUILTIN
        voices = listOf(TtsPickerVoice("voice", "Voice"))
        cast = TtsPickerCast(speakers = listOf(TtsPickerSpeaker("Alice", voiceId = "manual")))
        analysis = TtsPickerAnalysis(cast, result)
    }

    // 与真 Gateway 同步：按 URL 访问配置、写返回最新配置，分析可延迟；不复制分配算法。
    private class FakeCastGateway : TtsPickerCastGateway {
        var changeFailures = 0
        var changeGate: CompletableDeferred<Unit>? = null
        var analyzeGate: CompletableDeferred<Unit>? = null
        var analyzedTarget: Pair<String, Int>? = null
        var analysis: TtsPickerAnalysis? = TtsPickerAnalysis(TtsPickerCast(enabled = true), TtsPickerAnalysisResult(1, 1))
        var cast = TtsPickerCast()
        var kind = TtsPickerEngineKind.SYSTEM
        var voices = emptyList<TtsPickerVoice>()
        val changes = mutableListOf<TtsPickerCastChange>()

        override fun observeCast(bookUrl: String): Flow<TtsPickerCastSnapshot> =
            flowOf(TtsPickerCastSnapshot(cast = cast, kind = kind, voices = voices, modelConfigured = true,
                engineKey = if (kind == TtsPickerEngineKind.BUILTIN) "builtin" else "system"))

        override suspend fun changeCast(bookUrl: String, change: TtsPickerCastChange): TtsPickerCast {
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

        override suspend fun analyzeChapter(bookUrl: String, chapterIndex: Int, force: Boolean): TtsPickerAnalysis? {
            analyzedTarget = bookUrl to chapterIndex
            analyzeGate?.let { withContext(NonCancellable) { it.await() } }
            analysis?.let { cast = it.cast }
            return analysis
        }
    }
}
