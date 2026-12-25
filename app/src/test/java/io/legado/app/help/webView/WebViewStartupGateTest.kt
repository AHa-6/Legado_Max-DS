package io.legado.app.help.webView

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewStartupGateTest {
    @Test
    fun foldingOneRowDoesNotCancelOtherWaiters() = runTest {
        var starts = 0
        lateinit var ready: (Boolean) -> Unit
        val gate = WebViewStartupGate { starts++; ready = it }
        val first = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitReady() }
        first.cancelAndJoin()
        val second = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitReady() }
        ready(true)
        assertTrue(second.await())
        assertTrue(gate.awaitReady())
        assertEquals(1, starts)
    }

    @Test
    fun missingStartupCallbackFallsBackForSubsequentRows() = runTest {
        var starts = 0
        val gate = WebViewStartupGate(timeoutMillis = 50) { starts++ }
        assertFalse(gate.awaitReady())
        assertFalse(gate.awaitReady())
        assertEquals(1, starts)
    }
}
