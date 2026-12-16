package io.legado.app.help.ai

import com.google.gson.Gson
import io.legado.app.data.entities.ai.AiModelConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 旧供应商 JSON 必须先经过落盘边界，才能作为非空配置供 copy 和页面读取。 */
class AiProviderConfigCodecTest {
    private val gson = Gson()

    @Test
    fun legacyProviderAndModelsCanBeEditedWithoutChangingStableIds() {
        val json = """[{"id":"p","name":"Legacy","baseUrl":"https://example.invalid/v1","apiKey":"","headers":"","models":[{"id":"stable-m","name":"Model","modelId":"remote-m","maxTokens":512}]}]"""
        val provider = AiProviderConfigCodec.decode(json, gson).single()
        val edited = provider.copy(models = provider.models.map { it.copy(name = "Edited") })
        assertEquals("p", edited.id)
        assertEquals("stable-m", edited.models.single().id)
        assertEquals("remote-m", edited.models.single().modelId)
        assertEquals(AiApiProtocol.OPENAI, edited.protocol)
        assertEquals(120, edited.effectiveTimeoutSeconds)
        assertTrue(edited.models.single().usesStreaming)
    }

    @Test
    fun missingAndExplicitNullFieldsProduceCopySafeConfigurations() {
        val provider = AiProviderConfigCodec.decode("""[{"id":"p","name":null,"apiType":null,"models":[{"id":"m","name":null,"modelId":null,"streaming":null}]}]""", gson).single()
        val edited = provider.copy(requestTimeoutSeconds = 0)
        assertEquals("", edited.displayName)
        assertEquals("", edited.apiKey)
        assertEquals("", edited.headers)
        assertEquals(AiApiProtocol.OPENAI, edited.protocol)
        assertEquals(120, edited.effectiveTimeoutSeconds)
        assertEquals("", edited.models.single().copy().displayName)
        assertTrue(edited.models.single().usesStreaming)
        assertEquals(emptyList<AiModelConfig>(), AiProviderConfigCodec.decode("""[{"id":"empty","models":null}]""", gson).single().copy().models)
    }

    @Test
    fun nativeProtocolAndExplicitStreamingChoiceSurviveRoundTrip() {
        val source = """[{"id":"p","apiType":"gemini","requestTimeoutSeconds":9,"models":[{"id":"m","modelId":"model","streaming":false,"supportsReasoning":true}]}]"""
        val provider = AiProviderConfigCodec.decode(source, gson).single()
        val restored = AiProviderConfigCodec.decode(gson.toJson(listOf(provider)), gson).single()
        assertEquals(provider, restored)
        assertEquals(AiApiProtocol.GEMINI, restored.protocol)
        assertEquals(9, restored.effectiveTimeoutSeconds)
        assertFalse(restored.models.single().usesStreaming)
        assertTrue(restored.models.single().supportsReasoning)
    }

    @Test
    fun recordsWithoutStableIdsAreIgnoredWithoutCreatingNewReferences() {
        val providers = AiProviderConfigCodec.decode("""[null,{}, {"id":"p","models":[null,{}, {"id":"m","modelId":"model"}]}]""", gson)
        assertEquals(listOf("p"), providers.map { it.id })
        assertEquals(listOf("m"), providers.single().models.map { it.id })
    }
}
