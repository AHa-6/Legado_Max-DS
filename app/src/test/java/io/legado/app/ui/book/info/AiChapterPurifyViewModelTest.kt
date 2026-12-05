package io.legado.app.ui.book.info

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 净化任务的状态测试，不执行真实服务、规则持久化、处理器或 HTTP。 */
class AiChapterPurifyViewModelTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private fun viewModel(gateway: FakePurifyGateway, handle: SavedStateHandle = SavedStateHandle()) =
        AiChapterPurifyViewModel(gateway, handle, "book-id", 4, { _, _ -> }, main.dispatcher)

    @Test
    fun `停止透传取消并刷新部分规则后解除运行态`() = runTest(main.dispatcher) {
        val gateway = FakePurifyGateway()
        val vm = viewModel(gateway)
        advanceUntilIdle()
        vm.start()
        runCurrent()
        gateway.progress?.invoke(AiPurifyProgress.ChunkFinished(1, 2, 3))
        runCurrent()
        vm.stop()
        advanceUntilIdle()
        assertTrue(gateway.cancelled)
        assertEquals(1, gateway.refreshes)
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.running)
            assertFalse(state.stopping)
            assertEquals(AiPurifyStatus.CANCELLED, state.status)
            assertNull(state.progress)
            assertTrue(state.canStart)
        }
    }

    @Test
    fun `开始后立即停止也能完成收尾并允许重试`() = runTest(main.dispatcher) {
        val gateway = FakePurifyGateway()
        val vm = viewModel(gateway)
        advanceUntilIdle()
        vm.start()
        vm.stop()
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.running)
            assertFalse(state.stopping)
            assertEquals(AiPurifyStatus.CANCELLED, state.status)
            assertTrue(state.canStart)
        }
    }

    @Test
    fun `最后进度不会覆盖终态且部分失败保留选项允许重试`() = runTest(main.dispatcher) {
        val gateway = FakePurifyGateway()
        val vm = viewModel(gateway)
        advanceUntilIdle()
        vm.setChapterCount(5f)
        vm.setType(AiPurifyType.NOISE, false)
        vm.start()
        runCurrent()
        gateway.progress?.invoke(AiPurifyProgress.ChapterFinished(5, 5, 2))
        val partial = AiPurifyResult(5, 0, 0, 2, 1, "HTTP 429: retry later")
        gateway.result.complete(partial)
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(partial, state.result)
            assertTrue(state.failed)
            assertEquals(partial.failureMessage, state.error)
            assertNull(state.progress)
            assertEquals(AiPurifyStatus.IDLE, state.status)
            assertTrue(state.canStart)
        }
        gateway.result = CompletableDeferred()
        vm.start()
        runCurrent()
        assertEquals(2, gateway.requests.size)
        assertEquals(5, gateway.requests.last().chapterCount)
        assertEquals(listOf(AiPurifyType.AD, AiPurifyType.TYPO), gateway.requests.last().types)
        gateway.result.complete(AiPurifyResult(1, 4, 0, 1, 0))
        advanceUntilIdle()
        assertEquals(2, gateway.refreshes)
    }

    @Test
    fun `每轮固定模型与范围设置刷新只作用下一轮`() = runTest(main.dispatcher) {
        val gateway = FakePurifyGateway()
        val vm = viewModel(gateway)
        advanceUntilIdle()
        vm.start()
        runCurrent()
        gateway.model = AiPurifyModel("provider", "second", true)
        vm.refreshConfiguration()
        vm.setChapterCount(20f)
        advanceUntilIdle()
        assertEquals("first", gateway.requests.single().model.modelId)
        assertEquals(2, gateway.requests.single().chapterCount)
        gateway.result.complete(AiPurifyResult(2, 0, 0, 1, 0))
        advanceUntilIdle()
        gateway.result = CompletableDeferred()
        vm.start()
        runCurrent()
        assertEquals("second", gateway.requests.last().model.modelId)
        assertEquals(2, gateway.requests.last().chapterCount)
        gateway.result.complete(AiPurifyResult(2, 0, 0, 1, 0))
        advanceUntilIdle()
    }

    @Test
    fun `进程恢复保留选项但不自动重复净化请求`() = runTest(main.dispatcher) {
        val gateway = FakePurifyGateway()
        val handle = SavedStateHandle()
        val first = viewModel(gateway, handle)
        advanceUntilIdle()
        first.setChapterCount(7f)
        first.setType(AiPurifyType.AD, false)
        first.start()
        runCurrent()
        val restoredHandle = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
        first.stop()
        advanceUntilIdle()
        val restored = viewModel(gateway, restoredHandle)
        advanceUntilIdle()
        restored.uiState.test {
            val state = awaitItem()
            assertEquals(7, state.chapterCount)
            assertFalse(state.enableAd)
            assertFalse(state.running)
            assertEquals(AiPurifyStatus.CANCELLED, state.status)
        }
        assertEquals(1, gateway.requests.size)
    }

    @Test
    fun `处理或刷新失败均解除忙碌并保留可重试错误`() = runTest(main.dispatcher) {
        val gateway = FakePurifyGateway().apply { failRefresh = true }
        val vm = viewModel(gateway)
        advanceUntilIdle()
        vm.start()
        runCurrent()
        gateway.result.completeExceptionally(IllegalStateException("process failed"))
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.running)
            assertTrue(state.failed)
            assertTrue(state.refreshFailed)
            assertEquals("process failed", state.error)
            assertTrue(state.canStart)
        }
    }
}

/** Fake 负责挂起/结果/取消反馈；部分失败章的持久化和重试去重仍属于既有服务契约。 */
private class FakePurifyGateway : AiChapterPurifyGateway {
    var model = AiPurifyModel("provider", "first", true)
    var result = CompletableDeferred<AiPurifyResult>()
    var progress: ((AiPurifyProgress) -> Unit)? = null
    val requests = mutableListOf<AiPurifyRequest>()
    var refreshes = 0
    var cancelled = false
    var failRefresh = false

    override fun configuration(): Flow<AiPurifyModel> = flowOf(model)
    override suspend fun processRange(request: AiPurifyRequest,
        onProgress: (AiPurifyProgress) -> Unit): AiPurifyResult {
        requests += request
        progress = onProgress
        try {
            return result.await()
        } catch (error: CancellationException) {
            cancelled = true
            throw error
        }
    }
    override suspend fun refreshContent() {
        refreshes++
        if (failRefresh) throw IllegalStateException("refresh failed")
    }
}
