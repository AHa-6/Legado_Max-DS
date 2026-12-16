package io.legado.app.help.ai.transport

import com.google.gson.Gson
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.help.ai.AiApiProtocol
import io.legado.app.help.ai.AiChatService
import io.legado.app.help.ai.AiHttpTransport
import io.legado.app.help.ai.AiProtocolCodec
import io.legado.app.help.ai.AiProviderConfigCodec
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

/** 公开配置及协议线缆边界；假域名/假密钥，不访问外部服务。 */
class AiTransportConfigTest {
    @Test fun oldJsonKeepsOpenAiTimeoutAndStreamingDefaults() {
        val provider = AiProviderConfigCodec.decode("""[{"id":"p","baseUrl":"https://example.invalid/proxy/v1"}]""", Gson()).single()
        val model = Gson().fromJson("""{"id":"m","modelId":"text-model"}""", AiModelConfig::class.java)
        assertEquals(AiApiProtocol.OPENAI, provider.protocol)
        assertEquals(120, provider.effectiveTimeoutSeconds)
        assertTrue(model.usesStreaming)
        assertEquals(AiApiProtocol.OPENAI, AiApiProtocol.fromId(null))
        assertEquals(AiApiProtocol.OPENAI, AiApiProtocol.fromId("future"))
    }

    @Test fun nullLegacyFieldsAlsoHaveSafeDefaults() {
        val provider = AiProviderConfigCodec.decode("""[{"id":"p","apiType":null,"requestTimeoutSeconds":null}]""", Gson()).single()
        val model = Gson().fromJson("""{"id":"m","streaming":null}""", AiModelConfig::class.java)
        assertEquals(AiApiProtocol.OPENAI, provider.protocol)
        assertEquals(120, provider.effectiveTimeoutSeconds)
        assertTrue(model.usesStreaming)
        assertEquals(120, provider.copy(requestTimeoutSeconds = 0).effectiveTimeoutSeconds)
    }

    @Test fun explicitFalseDisablesStreamingAndKnownProtocolIsCaseInsensitive() {
        assertFalse(AiModelConfig("m", streaming = false).usesStreaming)
        assertEquals(AiApiProtocol.GEMINI, AiApiProtocol.fromId("GeMiNi"))
    }

    @Test fun oldCompleteUrlRetainsProxyPrefixAndQuery() {
        assertEquals("https://example.invalid/proxy/v1/models?tenant=demo", AiChatService.buildUrl("https://example.invalid/proxy/v1/chat/completions?tenant=demo#discard", "/models"))
    }

    @Test fun nativeUrlsRetainPrefixAndGeminiNeverSendsQueryKey() {
        val anthropic = AiProviderConfig("p", baseUrl = "https://example.invalid/proxy/v1/messages?tenant=demo", apiType = "anthropic")
        assertEquals("https://example.invalid/proxy/v1/models?tenant=demo", AiProtocolCodec.modelsUrl(anthropic))
        val gemini = AiProviderConfig("g", baseUrl = "https://example.invalid/proxy/v1beta/models/old:generateContent?tenant=demo&key=obsolete", apiType = "gemini")
        val url = AiProtocolCodec.generationUrl(gemini, "models/new-model", true)
        assertEquals("https://example.invalid/proxy/v1beta/models/new-model:streamGenerateContent?tenant=demo&alt=sse", url)
        assertFalse(url.contains("obsolete"))
    }

    @Test fun isolatedTransportDisablesSharedRecordingAndAppliesProviderTimeout() {
        val base = OkHttpClient.Builder().addInterceptor { it.proceed(it.request()) }
            .addNetworkInterceptor { it.proceed(it.request()) }.build()
        val isolated = AiHttpTransport.isolatedClient(base)
        val client = AiHttpTransport.clientFor(AiProviderConfig("p", requestTimeoutSeconds = 7), isolated)
        assertTrue(client.interceptors.isEmpty())
        assertTrue(client.networkInterceptors.isEmpty())
        assertSame(CookieJar.NO_COOKIES, client.cookieJar)
        assertNull(client.cache)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertFalse(client.retryOnConnectionFailure)
        assertEquals(7000, client.callTimeoutMillis)
        assertEquals(7000, client.readTimeoutMillis)
        assertEquals(7000, client.writeTimeoutMillis)
        assertEquals(7000, client.connectTimeoutMillis)
        assertTrue(AiHttpTransport.generationBody("{}").isOneShot())
    }

    @Test fun customHeadersReplaceDefaultAuthenticationWithoutDuplicateCase() {
        val provider = AiProviderConfig("p", apiKey = "fake", apiType = "anthropic", headers = "X-API-KEY: custom\nanthropic-VERSION: 2023-06-01")
        val headers = AiChatService.buildHeaders(provider)
        assertEquals(1, headers.keys.count { it.equals("x-api-key", true) })
        assertEquals("custom", headers.entries.single { it.key.equals("x-api-key", true) }.value)
        assertFalse(headers.keys.any { it.equals("authorization", true) })
        val google = AiChatService.buildHeaders(provider.copy(apiType = "gemini", headers = ""))
        assertEquals("fake", google.entries.single { it.key.equals("x-goog-api-key", true) }.value)
    }
}
