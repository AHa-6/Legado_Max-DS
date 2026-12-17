package io.legado.app.help.ai.transport

import io.legado.app.help.ai.AiHttpTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.*
import okio.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** 只替换 HTTP Call/Source 系统边界，不发网络请求。测试源交付后尚未执行。 */
@OptIn(ExperimentalCoroutinesApi::class)
class AiHttpCancellationTest {
    @Test fun cancelBeforeResponseCancelsCall() = runTest {
        val call = FakeCall()
        val request = launch { AiHttpTransport.readCall(call) { fail("Unexpected response") } }
        runCurrent()
        request.cancelAndJoin()
        assertTrue(call.cancelled.get())
    }

    @Test fun cancelWhileBodyBlocksReleasesReaderAndClosesBody() = runTest {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = AtomicBoolean()
        val input = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                entered.countDown()
                check(release.await(3, TimeUnit.SECONDS)) { "Cancellation did not release reader" }
                throw IOException("Synthetic private response")
            }
            override fun timeout() = Timeout.NONE
            override fun close() { closed.set(true); release.countDown() }
        }.buffer()
        val body = object : ResponseBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength() = -1L
            override fun source() = input
        }
        val call = FakeCall(body) { release.countDown() }
        val request = launch(Dispatchers.IO) {
            AiHttpTransport.readCall(call) { it.body.source().readByte() }
        }
        try {
            assertTrue(withContext(Dispatchers.IO) { entered.await(2, TimeUnit.SECONDS) })
            request.cancelAndJoin()
            assertTrue(call.cancelled.get())
            assertTrue(closed.get())
        } finally {
            release.countDown()
            request.cancelAndJoin()
        }
    }

    private class FakeCall(private val body: ResponseBody? = null, private val onCancel: () -> Unit = {}) : Call {
        val cancelled = AtomicBoolean()
        private val started = AtomicBoolean()
        override fun request() = Request.Builder().url("https://example.invalid/").build()
        override fun enqueue(responseCallback: Callback) {
            started.set(true)
            if (body != null) responseCallback.onResponse(this, Response.Builder().request(request())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build())
        }
        override fun execute(): Response = error("Synchronous Call is forbidden")
        override fun cancel() { cancelled.set(true); onCancel() }
        override fun isExecuted() = started.get()
        override fun isCanceled() = cancelled.get()
        override fun timeout() = Timeout()
        override fun clone(): Call = FakeCall(body, onCancel)
    }
}
