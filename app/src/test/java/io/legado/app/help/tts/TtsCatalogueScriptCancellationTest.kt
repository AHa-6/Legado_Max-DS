package io.legado.app.help.tts

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.rhinoContext
import com.script.rhino.runScriptWithContext
import io.legado.app.model.SharedJsScope
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 使用真实 BaseSource/Rhino，只有共享库边界为替身；本任务只写回归源，不执行 JVM。 */
class TtsCatalogueScriptCancellationTest {
    private val engine = TtsEngineSetting(id = "cancel-test", script = "")
    // If Rhino stops observing its Job, completion must fail the assertion, not hang the JVM.
    private val slowScript = """
        entered.countDown();
        var deadline = Date.now() + 3500;
        for (var i = 0; i < 50000000 && Date.now() < deadline; i++) {}
    """.trimIndent()

    private fun scriptExecutor() = Executors.newSingleThreadExecutor { task ->
        Thread(task, "tts-catalogue-cancellation").apply { isDaemon = true }
    }

    @Before fun setUp() {
        mockkObject(SharedJsScope)
        every { SharedJsScope.getScope(any(), any(), any(), any(), any()) } answers {
            RhinoScriptEngine.getRuntimeScope(ScriptBindings())
        }
    }

    @After fun tearDown() { unmockkAll() }

    @Test fun `共享库初始化接到目录请求的同一Job`() {
        val job = Job()
        var received: Job? = null
        every { SharedJsScope.getScope(any(), any(), any(), any(), any()) } answers {
            received = secondArg<kotlin.coroutines.CoroutineContext?>()?.get(Job)
            RhinoScriptEngine.getRuntimeScope(ScriptBindings())
        }
        try {
            assertEquals("voice", engine.evalJS("marker", job) { put("marker", "voice") })
            assertSame(job, received)
        } finally {
            job.cancel()
        }
    }

    @Test fun `CryptoJS兜底初始化也接到同一Job`() {
        val job = Job()
        var received: Job? = null
        every { SharedJsScope.getScope(any(), any(), any(), any(), any()) } returns null
        every { SharedJsScope.getCryptoScope(any(), any(), any(), any()) } answers {
            received = secondArg<kotlin.coroutines.CoroutineContext?>()?.get(Job)
            RhinoScriptEngine.getRuntimeScope(ScriptBindings())
        }
        try {
            assertEquals("voice", engine.evalJS("'voice'", job))
            assertSame(job, received)
        } finally {
            job.cancel()
        }
    }

    @Test fun `已取消请求在绑定和共享库初始化前退出`() {
        val job = Job().apply { cancel(CancellationException("replaced")) }
        var initialized = false
        var configured = false
        every { SharedJsScope.getScope(any(), any(), any(), any(), any()) } answers {
            initialized = true
            RhinoScriptEngine.getRuntimeScope(ScriptBindings())
        }
        try {
            engine.evalJS("'unexpected'", job) { configured = true }
            fail("cancelled request must not initialize script bindings or libraries")
        } catch (_: CancellationException) { }
        assertFalse(initialized)
        assertFalse(configured)
    }

    @Test fun `慢目录在Rhino指令点取消且向外还原CancellationException`() {
        val job = Job()
        val entered = CountDownLatch(1)
        val pool = scriptExecutor()
        try {
            val loading = pool.submit<Any?> {
                engine.evalJS(slowScript, job) {
                    put("entered", entered)
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            job.cancel(CancellationException("request closed"))
            try {
                loading.get(5, TimeUnit.SECONDS)
                fail("running catalogue must observe cancellation")
            } catch (error: ExecutionException) {
                assertTrue(error.cause is CancellationException)
            }
        } finally {
            job.cancel()
            pool.shutdownNow()
        }
    }

    @Test fun `嵌套正常求值恢复外层Rhino上下文`() {
        val outer = Job()
        val inner = Job()
        try {
            runScriptWithContext(outer) {
                val previous = rhinoContext.coroutineContext
                assertEquals("voice", engine.evalJS("'voice'", inner))
                assertSame(previous, rhinoContext.coroutineContext)
                assertSame(outer, rhinoContext.coroutineContext?.get(Job))
            }
        } finally {
            inner.cancel()
            outer.cancel()
        }
    }

    @Test fun `嵌套脚本执行中取消经finally恢复外层Rhino上下文`() {
        val outer = Job()
        val inner = Job()
        val entered = CountDownLatch(1)
        val pool = scriptExecutor()
        try {
            val loading = pool.submit<Boolean> {
                runScriptWithContext(outer) {
                    val previous = rhinoContext.coroutineContext
                    try {
                        engine.evalJS(slowScript, inner) {
                            put("entered", entered)
                        }
                        fail("running inner script must be cancelled")
                    } catch (_: CancellationException) { }
                    assertSame(previous, rhinoContext.coroutineContext)
                    assertSame(outer, rhinoContext.coroutineContext?.get(Job))
                    true
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            inner.cancel(CancellationException("during nested script"))
            assertTrue(loading.get(5, TimeUnit.SECONDS))
        } finally {
            inner.cancel()
            outer.cancel()
            pool.shutdownNow()
        }
    }
}
