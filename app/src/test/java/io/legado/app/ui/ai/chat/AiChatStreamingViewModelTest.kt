package io.legado.app.ui.ai.chat

import io.legado.app.domain.model.AiChatConfiguration
import io.legado.app.domain.model.AiChatMessage
import io.legado.app.domain.model.AiChatModelOption
import io.legado.app.domain.model.AiChatModelSelection
import io.legado.app.domain.model.AiChatReply
import io.legado.app.domain.model.AiChatSession
import io.legado.app.domain.model.AiChatUpdate
import io.legado.app.domain.gateway.AiChatGateway
import androidx.lifecycle.SavedStateHandle
import io.legado.app.MainDispatcherRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 真实状态机的增量、停止、重试和历史上下文契约；测试源未在本地执行。 */
class AiChatStreamingViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private fun vm(gateway: StreamingGateway) =
        AiChatViewModel(gateway, SavedStateHandle(), { _, _ -> }, main.dispatcher)

    @Test fun `增量立即展示且停止取消流并保留草稿`() = runTest(main.dispatcher) {
        val gateway = StreamingGateway()
        val viewModel = vm(gateway)
        advanceUntilIdle()
        viewModel.updateDraft("question")
        viewModel.send()
        runCurrent()
        gateway.updates.trySend(AiChatUpdate(gateway.current.copy(messages = listOf(
            AiChatMessage("u", "user", "question", 1),
            AiChatMessage("a", "assistant", "partial", 2, incomplete = true, generating = true))), finished = false))
        runCurrent()
        assertEquals("partial", viewModel.uiState.value.session?.messages?.last()?.content)
        assertTrue(viewModel.uiState.value.sending)
        viewModel.stop()
        advanceUntilIdle()
        assertTrue(gateway.cancelled)
        assertFalse(viewModel.uiState.value.sending)
        assertTrue(viewModel.uiState.value.canRetry)
        assertEquals("question", viewModel.uiState.value.draft)
        assertFalse(viewModel.uiState.value.session!!.messages.last().generating)
    }

    @Test fun `首轮尚未调度时停止也会解除发送锁定`() = runTest(main.dispatcher) {
        val gateway = StreamingGateway()
        val viewModel = vm(gateway)
        advanceUntilIdle()
        viewModel.updateDraft("question")
        viewModel.send()
        viewModel.stop()
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.sending)
        assertFalse(viewModel.uiState.value.stopping)
        assertEquals("question", viewModel.uiState.value.draft)
    }

    @Test fun `失败原样重发选择替换回合并捕获上下文开关`() = runTest(main.dispatcher) {
        val gateway = StreamingGateway()
        val viewModel = vm(gateway)
        advanceUntilIdle()
        viewModel.updateDraft("question")
        viewModel.send()
        runCurrent()
        gateway.updates.trySend(AiChatUpdate(gateway.current.copy(messages = listOf(
            AiChatMessage("u", "user", "question", 1),
            AiChatMessage("a", "assistant", "", 2, error = true, incomplete = true))), error = "failed"))
        gateway.updates.close()
        advanceUntilIdle()
        gateway.updates = Channel(Channel.UNLIMITED)
        viewModel.setIncludeContext(false)
        viewModel.retry()
        runCurrent()
        assertEquals(true, gateway.retryLast)
        assertEquals(false, gateway.includeContext)
        viewModel.stop()
        advanceUntilIdle()
    }

    @Test fun `打开历史恢复其上下文新会话清空上下文`() = runTest(main.dispatcher) {
        val gateway = StreamingGateway()
        val viewModel = vm(gateway)
        advanceUntilIdle()
        viewModel.showHistory(true)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.history.size)
        viewModel.openSession("history")
        advanceUntilIdle()
        assertEquals("saved book context", viewModel.uiState.value.context)
        assertFalse(viewModel.uiState.value.includeContext)
        viewModel.newSession()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.context)
    }
    @Test fun `停止等待本地终态回读并保留尚未显示的最新正文`() = runTest(main.dispatcher) {
        val gateway = StreamingGateway().apply { recovery = CompletableDeferred() }
        val viewModel = vm(gateway)
        advanceUntilIdle()
        viewModel.updateDraft("question")
        viewModel.send()
        runCurrent()
        viewModel.stop()
        runCurrent()
        assertTrue(viewModel.uiState.value.stopping)
        assertFalse(viewModel.uiState.value.canSend)
        gateway.recovery!!.complete(gateway.current.copy(messages = listOf(
            AiChatMessage("u", "user", "question", 1),
            AiChatMessage("a", "assistant", "latest saved partial", 2, incomplete = true))))
        advanceUntilIdle()
        assertEquals("latest saved partial", viewModel.uiState.value.session?.messages?.last()?.content)
        assertTrue(viewModel.uiState.value.canRetry)
        assertFalse(viewModel.uiState.value.stopping)
    }

    @Test fun `打开历史失败清空旧会话且重试仍请求目标ID`() = runTest(main.dispatcher) {
        val gateway = StreamingGateway().apply { failHistory = true }
        val viewModel = vm(gateway)
        advanceUntilIdle()
        viewModel.openSession("history")
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.session)
        viewModel.updateDraft("must not send to old session")
        assertFalse(viewModel.uiState.value.canSend)
        gateway.failHistory = false
        viewModel.retryLoadSession()
        advanceUntilIdle()
        assertEquals("history", viewModel.uiState.value.session?.id)
        assertEquals("must not send to old session", viewModel.uiState.value.draft)
    }

    @Test fun `开关关闭在无阅读原文时同样可从SavedState恢复`() = runTest(main.dispatcher) {
        val gateway = StreamingGateway()
        val handle = SavedStateHandle(mapOf(AiChatViewModel.SESSION_ID to "s",
            AiChatViewModel.INCLUDE_CONTEXT to false))
        val viewModel = AiChatViewModel(gateway, handle, { _, _ -> }, main.dispatcher)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.includeContext)
        viewModel.showModelPicker(true)
        viewModel.showHistory(true)
        assertEquals(false, handle.get<Boolean>(AiChatViewModel.PICKER))
        assertEquals(true, handle.get<Boolean>(AiChatViewModel.HISTORY))
    }

    @Test fun `历史加载期间切换上下文仍采用最新选择并保存`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = StreamingGateway().apply { sessionGate = gate }
        val viewModel = vm(gateway)
        runCurrent()
        assertTrue(viewModel.uiState.value.loading)
        viewModel.setIncludeContext(false)
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.includeContext)
        assertEquals(false, viewModel.uiState.value.session?.includeContext)
        assertEquals(false, gateway.savedContext?.includeContext)
    }

    @Test fun `上下文开关经原持久层更新并让失败重试可用`() = runTest(main.dispatcher) {
        val gateway = StreamingGateway()
        val viewModel = vm(gateway)
        advanceUntilIdle()
        viewModel.setIncludeContext(false)
        advanceUntilIdle()
        assertEquals(false, gateway.savedContext?.includeContext)
    }
}

private class StreamingGateway : AiChatGateway {
    val current = AiChatSession("s", "", emptyList(), 0, 0)
    private val model = AiChatModelSelection("p", "m")
    var updates = Channel<AiChatUpdate>(Channel.UNLIMITED)
    var cancelled = false
    var retryLast = false
    var includeContext = true
    var failHistory = false
    var sessionGate: CompletableDeferred<Unit>? = null
    var recovery: CompletableDeferred<AiChatSession?>? = null
    var savedContext: AiChatSession? = null
    override fun session(sessionId: String?, separateContext: Boolean) = flow {
        sessionGate?.await()
        if (sessionId == "history" && failHistory) error("history read failed")
        emit(if (sessionId == "history") current.copy(id = "history", context = "saved book context", includeContext = false)
        else current)
    }
    override suspend fun interruptedSession(sessionId: String): AiChatSession? = recovery?.await()
    override suspend fun saveContext(session: AiChatSession) { savedContext = session }
    override fun configuration() = flowOf(AiChatConfiguration(model,
        listOf(AiChatModelOption(model, "model", "", true))))
    override fun history() = flowOf(listOf(current.copy(id = "history")))
    override suspend fun newSession() = current.copy(id = "new")
    override suspend fun bindModel(selection: AiChatModelSelection) = Unit
    override suspend fun send(session: AiChatSession, text: String, selection: AiChatModelSelection,
        context: String?) = AiChatReply(current)
    override fun stream(session: AiChatSession, text: String, selection: AiChatModelSelection,
        context: String?, includeContext: Boolean, retryLast: Boolean): Flow<AiChatUpdate> = flow {
        this@StreamingGateway.includeContext = includeContext
        this@StreamingGateway.retryLast = retryLast
        try { for (update in updates) emit(update) }
        catch (error: CancellationException) { cancelled = true; throw error }
    }
}