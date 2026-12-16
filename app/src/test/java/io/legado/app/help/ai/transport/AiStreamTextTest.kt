package io.legado.app.help.ai.transport

import io.legado.app.help.ai.AiChatService
import io.legado.app.help.ai.AiIncrementalTextFilter
import io.legado.app.help.ai.AiSseLines
import kotlinx.coroutines.test.runTest
import okio.Buffer
import io.legado.app.help.ai.AiSseDecoder
import org.junit.Assert.*
import org.junit.Test

class AiStreamTextTest {
    @Test fun reasoningNeverEscapesAtAnyChunkBoundary() {
        val text = "前文<ThInK>秘密</ThInK>正文<analysis>隐藏</analysis>结尾"
        for (boundary in 0..text.length) {
            val filter = AiIncrementalTextFilter()
            val first = filter.push(text.substring(0, boundary))
            val second = filter.push(text.substring(boundary))
            assertFalse(first.contains("秘密"))
            assertEquals("前文正文结尾", first + second + filter.finish())
        }
    }

    @Test fun singleCharacterChunksHideNestedAndUnclosedReasoning() {
        val filter = AiIncrementalTextFilter()
        val result = buildString {
            "<think>a<analysis>b</analysis>c</think>text<reasoning>private".forEach { append(filter.push(it.toString())) }
            append(filter.finish())
        }
        assertEquals("text", result)
    }

    @Test fun normalAngleBracketsArePreserved() {
        val filter = AiIncrementalTextFilter()
        assertEquals("a < b <tree>c</tree>", filter.push("a < b <tree>c</tree>") + filter.finish())
    }

    @Test fun completeResultsAlsoHideNestedReasoningAndKeepFenceCompatibility() {
        assertEquals("body", AiChatService.stripReasoningBlocks("<think>a<think>b</think>c</think>body"))
        assertEquals("body", AiChatService.stripReasoningBlocks("```text\nbody\n```"))
    }

    @Test fun sseUtf8LinesSupportCrLfAndLoneCr() = runTest {
        val lines = AiSseLines(Buffer().writeUtf8("data: 正文\r\ndata: 二\r\r"))
        assertEquals("data: 正文", lines.next())
        assertEquals("data: 二", lines.next())
        assertEquals("", lines.next())
        assertNull(lines.next())
    }

    @Test fun sseCombinesDataLinesAndIgnoresComments() {
        val decoder = AiSseDecoder()
        assertNull(decoder.acceptLine("\uFEFF: heartbeat"))
        assertNull(decoder.acceptLine("event: message"))
        assertNull(decoder.acceptLine("data: first"))
        assertNull(decoder.acceptLine("data: second"))
        val event = decoder.acceptLine("")!!
        assertEquals("message", event.event)
        assertEquals("first\nsecond", event.data)
        decoder.endOfInput()
    }
}