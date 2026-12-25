package io.legado.app.ui.book.searchContent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentSearchMatcherTest {

    @Test
    fun `literal search returns non-overlapping positions`() = runTest {
        assertEquals(listOf(0, 4), ContentSearchMatcher.findPositions("abxxab", "ab", false))
    }

    @Test
    fun `empty query returns no positions`() = runTest {
        assertEquals(emptyList<Int>(), ContentSearchMatcher.findPositions("text", "", false))
    }

    @Test
    fun `cancellation is propagated before regex matching even without a hit`() = runTest {
        var observed = false
        val search = launch {
            currentCoroutineContext().cancel()
            try {
                ContentSearchMatcher.findPositions("text", "no-match", true)
            } catch (cancelled: CancellationException) {
                observed = true
                throw cancelled
            }
        }
        search.join()
        assertTrue(observed)
    }

    @Test
    fun `invalid regular expression returns no positions`() = runTest {
        assertEquals(emptyList<Int>(), ContentSearchMatcher.findPositions("text", "[", true))
    }
}
