package io.legado.app.help.ai.transport

import io.legado.app.help.ai.*
import org.junit.Assert.*
import org.junit.Test

/** 在无网络的 SSE 事件边界校验真实协议 JSON。使用 Android org.json，不执行生成请求。 */
class AiStreamProtocolFixtureTest {
    private fun event(data: String, name: String = "") = AiSseEvent(name, data)

    @Test fun openAiRequiresDoneAndFinishAndUsesTailUsage() {
        val state = AiStreamState(AiApiProtocol.OPENAI, "m")
        assertEquals("正文", state.accept(event("""{"choices":[{"index":0,"delta":{"content":"正文","reasoning_content":"private"},"finish_reason":null}]}""")))
        state.accept(event("""{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}"""))
        state.accept(event("""{"choices":[],"usage":{"prompt_tokens":2,"completion_tokens":3}}"""))
        assertTrue(runCatching { state.finish() }.exceptionOrNull() is AiProtocolException)
        state.accept(event("[DONE]"))
        assertEquals(AiResult("正文", "m", 2, 3), state.finish())
    }

    @Test fun anthropicThinkingAndTextBlocksRemainSeparateAndMustClose() {
        val state = AiStreamState(AiApiProtocol.ANTHROPIC, "m")
        state.accept(event("""{"type":"message_start","message":{"model":"claude","usage":{"input_tokens":5,"output_tokens":0}}}"""))
        state.accept(event("""{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}"""))
        assertEquals("", state.accept(event("""{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"private"}}""")))
        state.accept(event("""{"type":"content_block_stop","index":0}"""))
        state.accept(event("""{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}"""))
        assertEquals("正文", state.accept(event("""{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"正文"}}""")))
        state.accept(event("""{"type":"content_block_stop","index":1}"""))
        state.accept(event("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":7}}"""))
        assertTrue(runCatching { state.finish() }.exceptionOrNull() is AiProtocolException)
        state.accept(event("""{"type":"message_stop"}"""))
        assertEquals(AiResult("正文", "claude", 5, 7), state.finish())
    }

    @Test fun geminiThoughtIsHiddenAndStopIsRequired() {
        val state = AiStreamState(AiApiProtocol.GEMINI, "m")
        assertEquals("正文", state.accept(event("""{"candidates":[{"content":{"parts":[{"thought":true,"text":"private"},{"text":"正文"}]}}]}""")))
        assertTrue(runCatching { state.finish() }.exceptionOrNull() is AiProtocolException)
        state.accept(event("""{"candidates":[{"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":4,"candidatesTokenCount":6}}"""))
        assertEquals(AiResult("正文", "m", 4, 6), state.finish())
    }

    @Test fun nativeErrorsTruncationAndUnterminatedFramesAreNotSuccess() {
        val gemini = AiStreamState(AiApiProtocol.GEMINI, "m")
        val truncated = runCatching { gemini.accept(event("""{"candidates":[{"finishReason":"MAX_TOKENS"}]}""")) }.exceptionOrNull()
        assertEquals(AiResponseFailure.TRUNCATED, (truncated as AiProtocolException).reason)
        val anthropic = AiStreamState(AiApiProtocol.ANTHROPIC, "m")
        val failed = runCatching { anthropic.accept(event("""{"type":"error","error":{"message":"PRIVATE"}}""", "error")) }.exceptionOrNull()!!
        assertFalse(failed.toString().contains("PRIVATE"))
        val decoder = AiSseDecoder()
        decoder.acceptLine("data: {\"partial\":true}")
        assertTrue(runCatching { decoder.endOfInput() }.exceptionOrNull() is AiProtocolException)
    }
}