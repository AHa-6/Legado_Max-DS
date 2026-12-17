package io.legado.app.ui.ai.chat

import io.legado.app.domain.model.AiChatConfiguration
import io.legado.app.domain.model.AiChatMessage
import io.legado.app.domain.model.AiChatModelOption
import io.legado.app.domain.model.AiChatModelSelection
import io.legado.app.domain.model.AiChatReply
import io.legado.app.domain.model.AiChatSession
import io.legado.app.domain.gateway.AiChatGateway
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 只验证会话/草稿/请求契约；不接触网络、SharedPreferences 或 Android 平台日志。 */
class AiChatViewModelTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private fun model(id: String) = AiChatModelSelection("provider", id)
    private fun configuration(id: String) = AiChatConfiguration(model(id),
        listOf(AiChatModelOption(model(id), id, "", configured = true)))

    private fun viewModel(gateway: FakeChatGateway, handle: SavedStateHandle = SavedStateHandle()) =
        AiChatViewModel(gateway, handle, { _, _ -> }, main.dispatcher)

    @Test
    fun `失败回复保留完整草稿与来源上下文并更新错误历史`() = runTest(main.dispatcher) {
        val gateway = FakeChatGateway(configuration("first"))
        val handle = SavedStateHandle(mapOf(AiChatViewModel.CONTEXT to "selected text"))
        val vm = viewModel(gateway, handle)
        advanceUntilIdle()
        vm.updateDraft("  question\n ")
        vm.send()
        runCurrent()
        val failed = gateway.current.copy(messages = listOf(
            AiChatMessage("question-id", "user", "question", 1),
            AiChatMessage("error-id", "assistant", "unavailable", 2, error = true)))
        gateway.reply.complete(AiChatReply(failed, "unavailable"))
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals("  question\n ", state.draft)
            assertEquals("selected text", gateway.requests.single().context)
            assertEquals(failed.messages, state.session?.messages)
            assertNotNull(state.error)
            assertFalse(state.sending)
        }
        assertEquals("  question\n ", handle.get<String>(AiChatViewModel.DRAFT))
        assertEquals(true, gateway.openedSeparateContext)
    }

    @Test
    fun `设置刷新不会更换在途模型且成功后下一请求使用新配置`() = runTest(main.dispatcher) {
        val gateway = FakeChatGateway(configuration("first"))
        val vm = viewModel(gateway)
        advanceUntilIdle()
        vm.updateDraft("question")
        vm.send()
        runCurrent()
        gateway.configuration = configuration("second")
        vm.refreshConfiguration()
        advanceUntilIdle()
        assertEquals(model("first"), gateway.requests.single().selection)
        vm.uiState.test { assertEquals(model("first"), awaitItem().model) }
        gateway.reply.complete(AiChatReply(gateway.current))
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(model("second"), state.model)
            assertEquals("", state.draft)
            assertFalse(state.sending)
        }
    }

    @Test
    fun `恢复指定会话不回退最近历史并恢复草稿与上下文`() = runTest(main.dispatcher) {
        val gateway = FakeChatGateway(configuration("first"))
        val handle = SavedStateHandle(mapOf(AiChatViewModel.SESSION_ID to "restored-session",
            AiChatViewModel.DRAFT to "unsent", AiChatViewModel.CONTEXT to "source"))
        val vm = viewModel(gateway, handle)
        advanceUntilIdle()
        assertEquals("restored-session", gateway.openedSessionId)
        vm.uiState.test {
            val state = awaitItem()
            assertEquals("unsent", state.draft)
            assertEquals("source", state.context)
            assertFalse(state.loading)
        }
    }

    @Test
    fun `取消请求透传且仍保留草稿允许重试`() = runTest(main.dispatcher) {
        val gateway = FakeChatGateway(configuration("first"))
        val vm = viewModel(gateway)
        advanceUntilIdle()
        vm.updateDraft("keep me")
        vm.send()
        runCurrent()
        gateway.reply.completeExceptionally(CancellationException("cancel"))
        advanceUntilIdle()
        assertTrue(gateway.cancelled)
        vm.uiState.test {
            val state = awaitItem()
            assertEquals("keep me", state.draft)
            assertFalse(state.sending)
            assertTrue(state.canSend)
        }
    }

    @Test
    fun `历史读取异常可重试且不覆盖草稿`() = runTest(main.dispatcher) {
        val gateway = FakeChatGateway(configuration("first")).apply { failLoad = true }
        val vm = viewModel(gateway)
        vm.updateDraft("draft")
        advanceUntilIdle()
        vm.uiState.test { assertNotNull(awaitItem().error) }
        gateway.failLoad = false
        vm.retryLoadSession()
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals("draft", state.draft)
            assertNotNull(state.session)
            assertEquals(null, state.error)
        }
    }
}

/** Fake 只模拟边界返回和挂起的生成；真实历史追加/错误落盘语义仍由 ChatEngine 负责。 */
private class FakeChatGateway(var configuration: AiChatConfiguration) : AiChatGateway {
    data class Request(val selection: AiChatModelSelection, val context: String?)
    val current = AiChatSession("session", "", emptyList(), 0, 0)
    val requests = mutableListOf<Request>()
    val reply = CompletableDeferred<AiChatReply>()
    var openedSessionId: String? = null
    var openedSeparateContext = false
    var cancelled = false
    var failLoad = false

    override fun session(sessionId: String?, separateContext: Boolean): Flow<AiChatSession> = flow {
        openedSessionId = sessionId
        openedSeparateContext = separateContext
        if (failLoad) throw IllegalStateException("load failed")
        emit(current.copy(id = sessionId ?: current.id))
    }
    override fun configuration(): Flow<AiChatConfiguration> = flowOf(configuration)
    override suspend fun newSession() = current.copy(id = "new-session")
    override suspend fun bindModel(selection: AiChatModelSelection) {
        configuration = configuration.copy(selected = selection)
    }
    override suspend fun send(session: AiChatSession, text: String,
        selection: AiChatModelSelection, context: String?): AiChatReply {
        requests += Request(selection, context)
        try {
            return reply.await()
        } catch (error: CancellationException) {
            cancelled = true
            throw error
        }
    }
}
