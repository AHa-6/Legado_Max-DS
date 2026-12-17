package io.legado.app.help.ai

import app.cash.turbine.test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 直接收集真实编排器；存储和传输使用内存边界，无 Android、凭据或网络。测试源未运行。 */
class ChatEngineLifecycleTest {
    private fun updates(source: kotlinx.coroutines.flow.Flow<AiGenerationEvent>, saved: MutableList<ChatSession>) =
        ChatEngine.streamTurn(ChatSession("s", ""), "question", "system", "book", false, true,
            request = { ChatEngine.Request(4096, 128) { source } },
            persist = { saved += it }, failureMessage = { "failed" })

    @Test fun `停止透传取消并把最新正文落为中止回合`() = runTest {
        val saved = mutableListOf<ChatSession>()
        val cancelled = CompletableDeferred<Unit>()
        val source = flow {
            try {
                emit(AiGenerationEvent.Delta("partial"))
                awaitCancellation()
            } catch (error: CancellationException) {
                cancelled.complete(Unit)
                throw error
            }
        }
        updates(source, saved).test {
            assertTrue(awaitItem().session.messages.last().incomplete)
            assertEquals("partial", awaitItem().session.messages.last().content)
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(cancelled.isCompleted)
        assertEquals(ChatMessage.STATE_INTERRUPTED, saved.last().messages.last().state)
        assertEquals("partial", saved.last().messages.last().content)
        assertEquals(1, saved.last().messages.count { it.role == "user" })
    }

    @Test fun `首帧收集者停止同样留下可重试回合`() = runTest {
        val saved = mutableListOf<ChatSession>()
        updates(flow { awaitCancellation() }, saved).test {
            awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(ChatMessage.STATE_INTERRUPTED, saved.last().messages.last().state)
    }

    @Test fun `Complete为终态且不再接受迟到正文或失败`() = runTest {
        val saved = mutableListOf<ChatSession>()
        val source = flow {
            emit(AiGenerationEvent.Delta("draft"))
            emit(AiGenerationEvent.Complete(AiResult("clean answer", "model")))
            error("late failure must never be collected")
        }
        updates(source, saved).test {
            awaitItem()
            awaitItem()
            val done = awaitItem()
            assertTrue(done.finished)
            assertNull(done.error)
            assertEquals("clean answer", done.session.messages.last().content)
            awaitComplete()
        }
        assertEquals(ChatMessage.STATE_COMPLETE, saved.last().messages.last().state)
    }

    @Test fun `没有Complete的断流保存部分失败但不假报成功`() = runTest {
        val saved = mutableListOf<ChatSession>()
        updates(flowOf(AiGenerationEvent.Delta("partial")), saved).test {
            awaitItem()
            awaitItem()
            assertEquals("failed", awaitItem().error)
            awaitComplete()
        }
        assertEquals(ChatMessage.STATE_FAILED, saved.last().messages.last().state)
        assertEquals("partial", saved.last().messages.last().content)
    }
}
