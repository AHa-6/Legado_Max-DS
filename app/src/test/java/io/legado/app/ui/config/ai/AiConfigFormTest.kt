package io.legado.app.ui.config.ai

import io.legado.app.domain.model.AiConfigModel
import io.legado.app.domain.model.AiConfigProvider
import io.legado.app.help.ai.AiApiProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 表单公开边界：原始输入 -> 校验结果 -> 可保存配置；不接触 Context 或真实服务。 */
class AiConfigFormTest {
    private val provider = AiConfigProvider(
        id = "local",
        name = "Local gateway",
        baseUrl = "http://127.0.0.1:8080/proxy/custom/v1?route=reading",
        apiType = "openai",
        requestTimeoutSeconds = 90,
        models = listOf(AiConfigModel(id = "stable", modelId = "local-model", streaming = false)),
    )
    private val model = AiConfigModel(
        id = "stable", modelId = "local-model", maxTokens = 1024,
        contextWindow = 8192, temperature = 0.3f, streaming = false,
    )

    @Test
    fun `切换协议保留代理前缀查询与无密钥配置`() {
        val saved = AiProviderDraft.from(provider).copy(protocol = AiApiProtocol.GEMINI).toConfig()
        assertNotNull(saved)
        assertEquals(provider.baseUrl, saved!!.baseUrl)
        assertEquals("gemini", saved.apiType)
        assertEquals("", saved.apiKey)
        assertEquals(90, saved.requestTimeoutSeconds)
        assertEquals(provider.models, saved.models)
    }

    @Test
    fun `地址必须是HTTP且不能夹带用户信息`() {
        for (address in listOf("", "file:///tmp/config", "https://user:pass@example.invalid/v1")) {
            val draft = AiProviderDraft.from(provider).copy(baseUrl = address)
            assertFalse(draft.validate().isValid)
            assertNull(draft.toConfig())
        }
    }

    @Test
    fun `超时保留原始输入并拒绝零负数小数溢出`() {
        for (input in listOf("0", "-1", "1.5", "12s", "3601", "2147483648")) {
            val draft = AiProviderDraft.from(provider).copy(timeoutSeconds = input)
            assertEquals(input, draft.timeoutSeconds)
            assertNotNull(draft.validate().timeoutSeconds)
            assertNull(draft.toConfig())
        }
        assertNull(AiProviderDraft.from(provider).copy(timeoutSeconds = " ").toConfig()!!.requestTimeoutSeconds)
    }

    @Test
    fun `请求头逐行校验而不在错误中回显内容`() {
        val draft = AiProviderDraft.from(provider).copy(headers = "X-Route: reading\n# comment\nAccept: application/json")
        assertTrue(draft.validate().isValid)
        assertNull(draft.copy(headers = "missing colon").toConfig())
        assertNull(draft.copy(headers = "Bad Header: value").toConfig())
        assertNull(draft.copy(apiKey = "line1\nline2").toConfig())
    }

    @Test
    fun `非空整数错误不能静默存为null或过滤为别的数字`() {
        for (input in listOf("0", "-12", "1.2", "10abc", "2147483648")) {
            assertNull(AiModelDraft.from(model).copy(maxTokens = input).toConfig())
            assertNull(AiModelDraft.from(model).copy(contextWindow = input).toConfig())
        }
    }

    @Test
    fun `温度只接受零到二的有限数`() {
        for (input in listOf("NaN", "Infinity", "-0.1", "2.01", "1..2", "1e99")) {
            assertNull(AiModelDraft.from(model).copy(temperature = input).toConfig())
        }
        assertEquals(0f, AiModelDraft.from(model).copy(temperature = "0").toConfig()!!.temperature)
        assertEquals(2f, AiModelDraft.from(model).copy(temperature = "2").toConfig()!!.temperature)
    }

    @Test
    fun `Anthropic温度上限为一并保留草稿输入`() {
        val draft = AiModelDraft.from(model, AiApiProtocol.ANTHROPIC).copy(temperature = "1.1")
        assertEquals("1.1", draft.temperature)
        assertNull(draft.toConfig())
        assertEquals(1f, draft.copy(temperature = "1").toConfig()!!.temperature)
    }

    @Test
    fun `输出预算必须给输入留出空间且包含默认值关系`() {
        assertNull(AiModelDraft.from(model).copy(maxTokens = "8192").toConfig())
        assertNull(AiModelDraft.from(model).copy(maxTokens = "", contextWindow = "2048").toConfig())
        assertNull(AiModelDraft.from(model).copy(maxTokens = "16384", contextWindow = "").toConfig())
        assertNotNull(AiModelDraft.from(model).copy(maxTokens = "2048", contextWindow = "8192").toConfig())
    }

    @Test
    fun `留空使用默认值且保留流式关闭与稳定标识`() {
        val saved = AiModelDraft.from(model).copy(
            maxTokens = "", temperature = "", contextWindow = "", name = "Renamed",
        ).toConfig()!!
        assertEquals("stable", saved.id)
        assertEquals("Renamed", saved.name)
        assertNull(saved.maxTokens)
        assertNull(saved.temperature)
        assertNull(saved.contextWindow)
        assertEquals(false, saved.streaming)
    }

    @Test
    fun `旧配置的nullable流式字段编辑时保持兼容且可明确关闭`() {
        val legacy = model.copy(streaming = null)
        val draft = AiModelDraft.from(legacy)
        assertTrue(draft.streaming)
        assertNull(draft.copy(name = "new name").toConfig()!!.streaming)
        assertEquals(false, draft.copy(streaming = false).toConfig()!!.streaming)
    }
}
