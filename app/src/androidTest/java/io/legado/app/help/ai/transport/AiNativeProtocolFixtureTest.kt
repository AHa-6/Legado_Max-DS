package io.legado.app.help.ai.transport

import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.help.ai.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** org.json 使用 Android 实现；仅交付测试源，本轮不执行仪器测试。 */
class AiNativeProtocolFixtureTest {
    private val model = AiModelConfig("m", modelId = "text-model")
    private val messages = listOf(AiMessage(AiMessage.Role.SYSTEM, "rule"), AiMessage(AiMessage.Role.USER, "question"), AiMessage(AiMessage.Role.ASSISTANT, "answer"))

    @Test fun anthropicSeparatesSystemAndRequiresOutputBudget() {
        val payload = AiProtocolCodec.payload(AiApiProtocol.ANTHROPIC, model, messages, null, null, true)
        assertEquals("rule", payload.getString("system"))
        assertEquals("user", payload.getJSONArray("messages").getJSONObject(0).getString("role"))
        assertEquals(4096, payload.getInt("max_tokens"))
        assertTrue(payload.getBoolean("stream"))
    }

    @Test fun geminiMapsAssistantRoleAndSystemInstruction() {
        val payload = AiProtocolCodec.payload(AiApiProtocol.GEMINI, model, messages, 80, 0.5f, true)
        assertFalse(payload.has("stream"))
        assertEquals("model", payload.getJSONArray("contents").getJSONObject(1).getString("role"))
        assertEquals("rule", payload.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals(80, payload.getJSONObject("generationConfig").getInt("maxOutputTokens"))
    }

    @Test fun parsesThreeNativeResponsesWithoutThinkingAndWithUsage() {
        val openai = AiProtocolCodec.result(AiApiProtocol.OPENAI, """{"model":"returned","choices":[{"finish_reason":"stop","message":{"content":"<think>private</think>正文"}}],"usage":{"prompt_tokens":7,"completion_tokens":9}}""", "fallback")
        assertEquals("正文", openai.content)
        assertEquals(7, openai.inputTokens)
        val anthropic = AiProtocolCodec.result(AiApiProtocol.ANTHROPIC, """{"type":"message","content":[{"type":"thinking","thinking":"private"},{"type":"text","text":"正文"}],"stop_reason":"end_turn","usage":{"input_tokens":3,"cache_read_input_tokens":2,"output_tokens":4}}""", "fallback")
        assertEquals("正文", anthropic.content)
        assertEquals(5, anthropic.inputTokens)
        val gemini = AiProtocolCodec.result(AiApiProtocol.GEMINI, """{"candidates":[{"content":{"parts":[{"thought":true,"text":"private"},{"text":"正文"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":6}}""", "fallback")
        assertEquals("正文", gemini.content)
        assertEquals(6, gemini.outputTokens)
    }

    @Test fun truncationNeverBecomesACompletePurificationOrCastingResult() {
        for ((protocol, response) in listOf(
            AiApiProtocol.OPENAI to """{"choices":[{"finish_reason":"length","message":{"content":"partial"}}]}""",
            AiApiProtocol.ANTHROPIC to """{"content":[{"type":"text","text":"partial"}],"stop_reason":"max_tokens"}""",
            AiApiProtocol.GEMINI to """{"candidates":[{"content":{"parts":[{"text":"partial"}]},"finishReason":"MAX_TOKENS"}]}"""
        )) {
            val error = runCatching { AiProtocolCodec.result(protocol, response, "m") }.exceptionOrNull()
            assertTrue(error is AiProtocolException)
            assertEquals(AiResponseFailure.TRUNCATED, (error as AiProtocolException).reason)
        }
    }

    @Test fun missingFinishAndToolOrBlockedResponsesFailClosed() {
        for (body in listOf(
            """{"choices":[{"message":{"content":"partial"}}]}""",
            """{"choices":[{"finish_reason":"tool_calls","message":{"content":"partial"}}]}""",
            """{"choices":[{"finish_reason":"content_filter","message":{"content":"partial"}}]}"""
        )) assertTrue(runCatching { AiProtocolCodec.result(AiApiProtocol.OPENAI, body, "m") }.exceptionOrNull() is AiProtocolException)
    }

    @Test fun errorPayloadIsNotIncludedInException() {
        val marker = "PRIVATE_RESPONSE_MUST_NOT_ESCAPE"
        val failure = runCatching { AiProtocolCodec.result(AiApiProtocol.GEMINI, JSONObject().put("error", marker).toString(), "m") }.exceptionOrNull()!!
        assertFalse(failure.toString().contains(marker))
        assertNull(failure.cause)
    }
}
