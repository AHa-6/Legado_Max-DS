package io.legado.app.ui.book.explore

import org.junit.Assert.assertEquals
import org.junit.Test

class ExplorePageRequestTest {
    @Test
    fun webOpenPreservesStartPageAndRequestOptions() {
        val rule = "https://example.org/list?kind=hot&page=7&size=20, {\"body\":\"a&page=42\"}"
        val request = ExplorePageRequest.fromWebOpen(rule)
        assertEquals(7, request.initialPage)
        assertEquals(rule.replace("page=7", "page={{page}}"), request.url)
    }

    @Test
    fun onlyNumericPageInTheQueryIsRewritten() {
        listOf(
            "https://example.org/?page={{page}}",
            "https://example.org/?page=3x",
            "https://example.org/#s?page=4",
            "https://example.org/, {\"body\":\"?page=7&sort=a\"}",
        ).forEach { rule ->
            assertEquals(ExplorePageRequest(rule, 1), ExplorePageRequest.fromWebOpen(rule))
        }
        assertEquals(ExplorePageRequest(null, 1), ExplorePageRequest.fromWebOpen(null))
        assertEquals(ExplorePageRequest("/list?Page={{page}}#top", 1), ExplorePageRequest.fromWebOpen("/list?Page=0#top"))
    }
}
