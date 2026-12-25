package io.legado.app.help.http

import org.junit.Assert.assertEquals
import org.junit.Test

class RequestMethodTest {

    @Test
    fun `maps supported method names case insensitively`() {
        assertEquals(RequestMethod.GET, RequestMethod.fromValue("get"))
        assertEquals(RequestMethod.POST, RequestMethod.fromValue("POST"))
        assertEquals(RequestMethod.PUT, RequestMethod.fromValue("put"))
        assertEquals(RequestMethod.HEAD, RequestMethod.fromValue("Head"))
    }

    @Test
    fun `put helpers preserve encoded forms and JSON bodies`() {
        fun checkBody(text: String, mediaType: String, form: Boolean) {
            val request = okhttp3.Request.Builder().url("https://example.org/progress").apply {
                if (form) putForm(text) else putJson(text)
            }.build()
            val body = requireNotNull(request.body)
            val buffer = okio.Buffer()
            body.writeTo(buffer)
            assertEquals("PUT", request.method)
            assertEquals(mediaType, body.contentType().toString().substringBefore(';'))
            assertEquals(text, buffer.readUtf8())
        }
        checkBody("page=a%2Bb", "application/x-www-form-urlencoded", true)
        checkBody("{\"page\":1}", "application/json", false)
    }

    @Test
    fun `empty PUT response must not reload the URL in WebView`() {
        assertEquals(false, RequestMethod.PUT.shouldRenderResponse(null))
        assertEquals(false, RequestMethod.PUT.shouldRenderResponse(""))
        assertEquals(true, RequestMethod.PUT.shouldRenderResponse("<p>ok</p>"))
        assertEquals(true, RequestMethod.POST.shouldRenderResponse(""))
    }

    @Test
    fun `unknown method keeps get fallback`() {
        assertEquals(RequestMethod.GET, RequestMethod.fromValue("PATCH"))
        assertEquals(RequestMethod.GET, RequestMethod.fromValue(null))
    }
}
