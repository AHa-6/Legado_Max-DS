package io.legado.app.help.tts

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 共用目录的刷新、失败恢复与并发回填回归源；本任务不执行 JVM。 */
class TtsVoiceCatalogueCacheTest {
    private val engine = TtsEngineSetting(id = "dynamic", script = "same-definition", version = "1")

    @Test fun `强制刷新同定义后全部读取获得V2且完整定义隔离`() {
        var version = "v1"
        var calls = 0
        val cache = TtsVoiceCatalogueCache { definition, _ ->
            calls++
            listOf(TtsVoice(version, definition.script))
        }
        assertEquals("v1", cache.voices(engine).single().id)
        version = "v2"
        assertEquals("v1", cache.voices(engine).single().id)
        val before = cache.generation
        assertEquals("v2", cache.voices(engine, forceReload = true).single().id)
        assertTrue(cache.generation > before)
        assertEquals("v2", cache.voices(engine).single().id)
        assertEquals("replacement", cache.voices(engine.copy(script = "replacement")).single().name)
        assertEquals(3, calls)
    }

    @Test fun `失败刷新不复用旧目录且恢复能带回extra`() {
        var failure = false
        var version = "v1"
        val cache = TtsVoiceCatalogueCache { _, _ ->
            if (failure) throw IllegalArgumentException("directory unavailable")
            listOf(TtsVoice(version, version, extra = JsonObject().apply { addProperty("token", version) }))
        }
        cache.voices(engine)
        failure = true
        try {
            cache.voices(engine, forceReload = true)
            fail("refresh errors must propagate instead of caching an empty directory")
        } catch (_: IllegalArgumentException) { }
        failure = false
        version = "v2"
        assertEquals("v2", cache.voices(engine).single().extra!!.get("token").asString)
    }

    @Test fun `刷新前启动的慢解析不能覆盖刷新后目录`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val pool = Executors.newSingleThreadExecutor()
        val cache = TtsVoiceCatalogueCache { _, _ ->
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                listOf(TtsVoice("old", "旧目录"))
            } else listOf(TtsVoice("new", "新目录"))
        }
        try {
            val oldRead = pool.submit<List<TtsVoice>> { cache.voices(engine) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals("new", cache.voices(engine, forceReload = true).single().id)
            release.countDown()
            assertEquals("new", oldRead.get(5, TimeUnit.SECONDS).single().id)
            assertEquals("new", cache.voices(engine).single().id)
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun `取消中的旧目录加载在代次失效后不得启动第二次脚本`() {
        val job = Job()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val pool = Executors.newSingleThreadExecutor()
        val cache = TtsVoiceCatalogueCache { _, context ->
            assertSame(job, context[Job])
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
            }
            listOf(TtsVoice("voice", "声音"))
        }
        try {
            val loading = pool.submit<List<TtsVoice>> { cache.voices(engine, context = job) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            job.cancel(CancellationException("request replaced"))
            cache.invalidate(engine.id)
            release.countDown()
            try {
                loading.get(5, TimeUnit.SECONDS)
                fail("cancelled directory load must not retry")
            } catch (error: ExecutionException) {
                assertTrue(error.cause is CancellationException)
            }
            assertEquals("cancellation must be checked before cache retry", 1, calls.get())
        } finally {
            job.cancel()
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun `目录返回值修改不污染其他消费者`() {
        val tags = mutableListOf("original")
        val extra = JsonObject().apply { addProperty("token", "original") }
        val cache = TtsVoiceCatalogueCache { _, _ -> listOf(TtsVoice("v", "声音", tags = tags, extra = extra)) }
        val first = cache.voices(engine).single()
        tags.add("external")
        extra.addProperty("token", "external")
        first.extra!!.addProperty("token", "caller")
        val next = cache.voices(engine).single()
        assertEquals(listOf("original"), next.tags)
        assertEquals("original", next.extra!!.get("token").asString)
    }

    @Test fun `按引擎失效后旧解析不回填且重新加载同定义`() {
        var version = "old"
        val cache = TtsVoiceCatalogueCache { _, _ -> listOf(TtsVoice(version, version)) }
        cache.voices(engine)
        val before = cache.generation
        cache.invalidate(engine.id)
        version = "new"
        assertTrue(cache.generation > before)
        assertEquals("new", cache.voices(engine).single().id)
    }

    @Test fun `Resolver在目录代次改变后重验而非接受旧目录`() {
        var version = "old"
        val cache = TtsVoiceCatalogueCache { _, _ -> listOf(TtsVoice(version, version)) }
        cache.voices(engine)
        var refreshed = false
        val resolver = TtsVoiceCatalogueResolver(generation = { cache.generation }) { definition ->
            val voices = cache.voices(definition)
            if (!refreshed) {
                refreshed = true
                version = "new"
                cache.voices(definition, forceReload = true)
            }
            voices
        }
        val result = resolver.resolve(Any(), capture = { engine }, engine = { it },
            accept = { _, voices -> voices.single().id })
        assertEquals("new", result)
    }
}
