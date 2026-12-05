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

    // 与真 Gateway 同步：按 URL 访问配置、写返回最新配置，分析可延迟；不复制分配算法。
    private class FakeCastGateway : TtsPickerCastGateway {
        var changeFailures = 0
        var analyzeGate: CompletableDeferred<Unit>? = null
        var analyzedTarget: Pair<String, Int>? = null
        var analysis = TtsPickerAnalysis(TtsPickerCast(enabled = true), TtsPickerAnalysisResult(1, 1))
        private var cast = TtsPickerCast()

        override fun observeCast(bookUrl: String): Flow<TtsPickerCastSnapshot> =
            flowOf(TtsPickerCastSnapshot(cast = cast, modelConfigured = true))

        override suspend fun changeCast(bookUrl: String, change: TtsPickerCastChange): TtsPickerCast {
            if (changeFailures-- > 0) throw IOException("cast write failed")
            if (change is TtsPickerCastChange.Enabled) cast = cast.copy(enabled = change.value)
            return cast
        }

        override suspend fun useBuiltin(bookUrl: String): TtsPickerCast =
            cast.copy(enabled = true).also { cast = it }

        override suspend fun analyzeChapter(bookUrl: String, chapterIndex: Int, force: Boolean): TtsPickerAnalysis {
            analyzedTarget = bookUrl to chapterIndex
            analyzeGate?.let { withContext(NonCancellable) { it.await() } }
            return analysis
        }
    }
}
