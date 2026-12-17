package io.legado.app.help.tts

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.HttpTTSDao
import io.legado.app.data.repository.TtsPickerRepository
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.TtsCastConfigStore
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.config.AppConfig
import androidx.room.RoomDatabase
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 锁外目录解析、快照重验和真实调用链的回归源；本任务只写源，不运行。 */
class TtsVoiceCatalogueResolverTest {
    private data class State(
        val route: String = "script:engine",
        val revision: Long = 0,
        val engine: TtsEngineSetting = TtsEngineSetting(id = "engine", script = "old", version = "1"),
    )

    @Test fun `目录纯解析只把明确无目录当空且坏JSON抛出`() {
        assertTrue(TtsVoiceCatalogueResolver.parseVoices(null).isEmpty())
        assertTrue(TtsVoiceCatalogueResolver.parseVoices("null").isEmpty())
        assertTrue(TtsVoiceCatalogueResolver.parseVoices("[]").isEmpty())
        assertEquals("v", TtsVoiceCatalogueResolver.parseVoices("[{\"id\":\"v\",\"name\":\"声音\"}]").single().id)
        listOf("", "not-json", "{}", "[null]", "[{\"name\":\"missing-id\"}]").forEach { raw ->
            try {
                TtsVoiceCatalogueResolver.parseVoices(raw)
                fail("malformed catalogue must throw: $raw")
            } catch (_: Exception) { }
        }
    }

    @Test fun `慢目录不占用Store monitor且同步get可以完成`() {
        val values = mutableMapOf<String, TtsCastConfig>()
        val store = TtsCastConfigStore({ values[it] ?: TtsCastConfig() }, { url, config -> values[url] = config })
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val resolver = TtsVoiceCatalogueResolver {
            assertFalse(Thread.holdsLock(store))
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
            listOf(TtsVoice("voice", "声音"))
        }
        try {
            val load = pool.submit<String> {
                resolver.resolve(store, capture = { State(revision = store.voiceSnapshot("book").revision) },
                    engine = { it.engine }, accept = { state, voices -> state.route + "/" + voices.single().id })
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val read = pool.submit<TtsCastConfig> { store.get("book") }
            assertEquals(TtsCastConfig(), read.get(1, TimeUnit.SECONDS))
            release.countDown()
            assertEquals("script:engine/voice", load.get(5, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun `实际路由改变会丢弃旧目录再捕获`() {
        val monitor = Any()
        var state = State()
        var calls = 0
        val resolver = TtsVoiceCatalogueResolver { engine ->
            assertFalse(Thread.holdsLock(monitor))
            calls++
            if (calls == 1) synchronized(monitor) {
                state = state.copy(route = "script:next", engine = engine.copy(id = "next", script = "next"))
            }
            listOf(TtsVoice(engine.id, engine.id))
        }
        val result = resolver.resolve(monitor, capture = { state }, engine = { it.engine },
            accept = { accepted, voices ->
                assertTrue(Thread.holdsLock(monitor))
                accepted.route to voices.single().id
            })
        assertEquals("script:next" to "next", result)
        assertEquals(2, calls)
    }

    @Test fun `同名版本不变但脚本替换不能混用旧目录`() {
        val monitor = Any()
        var state = State()
        var calls = 0
        val resolver = TtsVoiceCatalogueResolver { engine ->
            calls++
            if (calls == 1) synchronized(monitor) { state = state.copy(engine = engine.copy(script = "new")) }
            listOf(TtsVoice(engine.script, engine.script))
        }
        val result = resolver.resolve(monitor, capture = { state }, engine = { it.engine },
            accept = { accepted, voices -> accepted.engine.script to voices.single().id })
        assertEquals("new" to "new", result)
        assertEquals(2, calls)
    }

    @Test fun `书级修订覆盖A到B到A且持续修改有界失败`() {
        val monitor = Any()
        var state = State()
        var captures = 0
        var commits = 0
        val resolver = TtsVoiceCatalogueResolver { listOf(TtsVoice("v", "v")) }
        try {
            resolver.resolve(monitor, capture = {
                captures++
                state = state.copy(revision = state.revision + 2)
                state
            }, engine = { it.engine }, accept = { _, _ -> commits++; "unexpected" })
            fail("changing revision must not publish")
        } catch (_: IllegalStateException) { }
        assertEquals(6, captures)
        assertEquals(0, commits)
    }

    @Test fun `同脚本只变修订时可复用目录但必须使用新配置快照`() {
        val monitor = Any()
        var state = State()
        var calls = 0
        val resolver = TtsVoiceCatalogueResolver {
            calls++
            synchronized(monitor) { state = state.copy(revision = 2) }
            emptyList()
        }
        val result = resolver.resolve(monitor, capture = { state }, engine = { it.engine },
            accept = { accepted, voices -> accepted.revision to voices.size })
        assertEquals(2L to 0, result)
        assertEquals(1, calls)
    }

    @Test fun `目录取消或普通失败均不提交且不无限重试`() {
        listOf(CancellationException("cancel"), IllegalArgumentException("catalogue")).forEach { failure ->
            var commits = 0
            var calls = 0
            val resolver = TtsVoiceCatalogueResolver { calls++; throw failure }
            try {
                resolver.resolve(Any(), capture = { State() }, engine = { it.engine },
                    accept = { _, _ -> commits++; "unexpected" })
                fail("parser failure must propagate")
            } catch (actual: Exception) { assertSame(failure, actual) }
            assertEquals(1, calls)
            assertEquals(0, commits)
        }
    }

    @Test fun `Resolver把调用方Job传入目录且取消后不提交或再次解析`() {
        val job = Job()
        var calls = 0
        var commits = 0
        val resolver = TtsVoiceCatalogueResolver(
            parseVoicesWithContext = { _, context ->
                calls++
                assertSame(job, context[Job])
                job.cancel(CancellationException("replaced"))
                listOf(TtsVoice("voice", "声音"))
            },
        ) { error("context-aware parser must be used") }
        try {
            resolver.resolve(Any(), capture = { State() }, engine = { it.engine }, context = job,
                accept = { _, _ -> commits++; "unexpected" })
            fail("cancelled resolver must not commit")
        } catch (_: CancellationException) { }
        assertEquals(1, calls)
        assertEquals(0, commits)
    }

    @Test fun `目录返回后取消必须在进入提交前抛出`() {
        var checks = 0
        var commits = 0
        val resolver = TtsVoiceCatalogueResolver { emptyList() }
        try {
            resolver.resolve(Any(), capture = { State() }, engine = { it.engine }, checkActive = {
                if (++checks == 2) throw CancellationException("cancel after catalogue")
            }, accept = { _, _ -> commits++; "unexpected" })
            fail("cancelled operation must not commit")
        } catch (_: CancellationException) { }
        assertEquals(0, commits)
    }
}

/** 用真实 Repository 分发和冻结工厂接线；脚本、DAO、偏好为假边界。 */
class TtsVoiceCatalogueCallSiteLockTest {
    private val book = Book(bookUrl = "book", name = "书")
    private val books = mockk<BookDao>()
    private val store = TtsCastConfigStore({ TtsCastConfig() }, { _, _ -> })
    private val repository = TtsPickerRepository(books, mockk<BookChapterDao>(relaxed = true),
        mockk<HttpTTSDao>(relaxed = true), mockk<RoomDatabase>(relaxed = true),
        loadVoiceCatalogue = { parse(it) })
    private var route = "script:lock-fix"
    private var definition = TtsEngineSetting(id = "lock-fix", script = "lock-fix-initial", version = "1")
    private var selected = "global"
    private var rate = 10
    private var onParse: (TtsEngineSetting) -> List<TtsVoice> = {
        listOf(TtsVoice("global", "默认"), TtsVoice("local", "本书"))
    }
    private var storeSawLock = false
    private var parseCalls = 0

    private fun parse(engine: TtsEngineSetting): List<TtsVoice> {
        assertFalse("script must execute outside the global Store monitor", Thread.holdsLock(TtsCastStore))
        parseCalls++
        return onParse(engine)
    }

    @Before fun setUp() {
        mockkObject(TtsCacheParams, TtsCastStore, TtsEngineStore, TtsScriptEngineClient, AiConfigStore, AppConfig)
        definition = definition.copy(script = "lock-fix-${java.util.UUID.randomUUID()}")
        every { books.getBook("book") } returns book
        every { TtsCacheParams.kind(book) } returns TtsCacheParams.Kind.SCRIPT
        every { TtsCacheParams.selectionKey(book) } answers { route }
        every { TtsEngineStore.engineForKey(any()) } answers { definition }
        every { TtsEngineStore.selectedVoiceForKey(any()) } answers { selected }
        every { TtsCastStore.get(any()) } answers { store.get(firstArg()) }
        every { TtsCastStore.voiceSnapshot(any()) } answers { store.voiceSnapshot(firstArg()) }
        every { TtsCastStore.changeSingleVoiceWithUndo(any(), any(), any(), any(), any()) } answers {
            storeSawLock = Thread.holdsLock(TtsCastStore)
            store.changeSingleVoiceWithUndo(firstArg(), secondArg(), thirdArg(), arg(3), arg(4))
        }
        every { TtsEngineStore.catalogueGeneration } returns 0L
        every { TtsEngineStore.invalidateVoiceCatalogue(any()) } returns Unit
        every { TtsEngineStore.catalogueForEngine(any(), any(), any()) } answers { parse(firstArg()) }
        every { TtsScriptEngineClient.fetchVoices(any(), any()) } answers { parse(firstArg()) }
        every { AiConfigStore.castingModel() } returns AiModelRef.NONE
        every { AiConfigStore.isConfigured(any()) } returns false
        every { AppConfig.speechRatePlay } answers { rate }
        every { AppConfig.ttsCacheKeySpeed } returns true
        every { AppConfig.ttsCacheKeyVoice } returns false
        every { AppConfig.ttsFlowSys } returns false
    }
    @After fun tearDown() { unmockkAll() }

    @Test fun `observeCast慢解析不持全局锁且修订变化返回最新书声音`() = runTest {
        onParse = {
            synchronized(TtsCastStore) { store.save("book", store.get("book").withSingleVoice(route, "local")) }
            listOf(TtsVoice("global", "默认"), TtsVoice("local", "本书"))
        }
        val result = repository.observeCast("book").first()
        assertEquals("local", result.singleVoiceId)
        assertEquals("local", result.effectiveSingleVoiceId)
        assertEquals(store.voiceSnapshot("book").revision, result.cast.revision)
        assertEquals(1, parseCalls)
    }

    @Test fun `SingleVoice先在锁外解析最终写入仍在全局锁内且保留凭据`() = runTest {
        val result = repository.changeCast("book", TtsPickerCastChange.SingleVoice(route, "local"))
        assertTrue(storeSawLock)
        assertEquals("local", result.singleVoiceId)
        assertEquals("", result.voiceUndo!!.previousVoiceId)
        assertEquals(store.voiceSnapshot("book").revision, result.voiceUndo!!.expectedRevision)
        assertEquals(1, parseCalls)
    }

    @Test fun `目录加载期间切路由拒绝旧SingleVoice命令且不保存`() = runTest {
        onParse = { engine ->
            synchronized(TtsCastStore) {
                route = "script:other"
                definition = engine.copy(id = "other", script = "other")
                store.invalidateVoiceUndo("book")
            }
            listOf(TtsVoice("local", "本书"))
        }
        try {
            repository.changeCast("book", TtsPickerCastChange.SingleVoice(route, "local"))
            fail("old engine command must fail")
        } catch (_: IllegalStateException) { }
        assertEquals("", store.get("book").singleVoiceId("script:lock-fix"))
    }

    @Test fun `observeCast目录异常和取消透传且不会输出空列表`() = runTest {
        listOf(IllegalArgumentException("catalogue failed"), CancellationException("cancelled")).forEach { failure ->
            definition = definition.copy(script = "failure-${java.util.UUID.randomUUID()}")
            onParse = { throw failure }
            try {
                repository.observeCast("book").first()
                fail("catalogue failure must reach the flow consumer")
            } catch (actual: Exception) { assertSame(failure, actual) }
        }
    }

    @Test fun `freezeSynthesis重验脚本默认声音语速使缓存与请求同一快照`() {
        onParse = { engine ->
            if (engine.version == "1") synchronized(TtsCastStore) {
                definition = engine.copy(script = "replacement", version = "2")
                selected = "new"
                rate = 15
                store.save("book", store.get("book").withSingleVoice(route, "new"))
            }
            listOf(TtsVoice(if (engine.version == "1") "old" else "new", "声音"))
        }
        val result = TtsCacheParams.freezeSynthesis(book)
        assertEquals("script:lock-fix:2", result.engineKey)
        assertEquals("replacement", result.engine!!.script)
        assertEquals("new", result.voices.single().id)
        assertEquals("new", result.defaultVoice!!.id)
        assertEquals(20, result.speechRate)
        assertEquals("100", result.cacheSpeedKey)
        assertTrue(result.cacheVoiceEnabled)
        assertEquals(2, parseCalls)
    }

    @Test fun `同定义强制目录刷新贯通人物校验冻结与播放目录`() = runTest {
        var version = "old"
        val shared = TtsVoiceCatalogueCache { _, _ ->
            listOf(TtsVoice(version, version, extra = com.google.gson.JsonObject().apply {
                addProperty("token", version)
            }))
        }
        every { TtsEngineStore.catalogueGeneration } answers { shared.generation }
        every { TtsEngineStore.invalidateVoiceCatalogue(any()) } answers { shared.invalidate(firstArg()) }
        every { TtsEngineStore.catalogueForEngine(any(), any(), any()) } answers {
            shared.voices(firstArg(), secondArg(), thirdArg())
        }
        every { TtsEngineStore.importedVoices(any(), any()) } answers {
            shared.voices(firstArg(), secondArg())
        }
        val consumer = TtsPickerRepository(books, mockk<BookChapterDao>(relaxed = true),
            mockk<HttpTTSDao>(relaxed = true), mockk<RoomDatabase>(relaxed = true))
        assertEquals("old", consumer.observeCast("book").first().voices.single().id)
        assertEquals("old", TtsCacheParams.freezeSynthesis(book).voices.single().id)
        version = "new"
        assertEquals("new", consumer.observeVoices(route).first().voices.single().id)
        val saved = consumer.changeCast("book", TtsPickerCastChange.SingleVoice(route, "new"))
        assertEquals("new", saved.singleVoiceId)
        assertEquals("new", TtsCacheParams.freezeSynthesis(book).voices.single().extra!!.get("token").asString)
        assertEquals("new", TtsEngineStore.importedVoices(definition).single().extra!!.get("token").asString)
        assertEquals("new", consumer.observeCast("book").first().voices.single().id)
    }

    @Test fun `目录失败后声音页成功刷新可恢复冻结完整参数`() = runTest {
        var failing = true
        val shared = TtsVoiceCatalogueCache { _, _ ->
            if (failing) throw IllegalArgumentException("temporary catalogue failure")
            listOf(TtsVoice("restored", "恢复", language = "zh-CN",
                extra = com.google.gson.JsonObject().apply { addProperty("token", "restored") }))
        }
        every { TtsEngineStore.catalogueGeneration } answers { shared.generation }
        every { TtsEngineStore.invalidateVoiceCatalogue(any()) } answers { shared.invalidate(firstArg()) }
        every { TtsEngineStore.catalogueForEngine(any(), any(), any()) } answers {
            shared.voices(firstArg(), secondArg(), thirdArg())
        }
        val consumer = TtsPickerRepository(books, mockk<BookChapterDao>(relaxed = true),
            mockk<HttpTTSDao>(relaxed = true), mockk<RoomDatabase>(relaxed = true))
        try {
            TtsCacheParams.freezeSynthesis(book)
            fail("failed catalogue must not become a cached empty directory")
        } catch (_: IllegalArgumentException) { }
        failing = false
        consumer.observeVoices(route).first()
        val frozen = TtsCacheParams.freezeSynthesis(book)
        assertEquals("zh-CN", frozen.voices.single().language)
        assertEquals("restored", frozen.defaultVoice!!.extra!!.get("token").asString)
    }

    @Test fun `人物目录与声音页把活动Job传给共享目录入口`() = runTest {
        val received = mutableListOf<Job>()
        val consumer = TtsPickerRepository(books, mockk<BookChapterDao>(relaxed = true),
            mockk<HttpTTSDao>(relaxed = true), mockk<RoomDatabase>(relaxed = true),
            loadVoiceCatalogueWithContext = { engine, context ->
                val activeJob = checkNotNull(context[Job]) { "directory request lost its Job" }
                assertTrue(activeJob.isActive)
                received += activeJob
                parse(engine)
            })
        consumer.observeCast("book").first()
        consumer.observeVoices(route).first()
        assertEquals(2, received.size)
    }

    @Test fun `冻结入口透传Job且目录期间取消拒绝快照`() {
        val requestJob = Job()
        var calls = 0
        every { TtsEngineStore.catalogueForEngine(any(), any(), any()) } answers {
            assertSame(requestJob, thirdArg<kotlin.coroutines.CoroutineContext>()[Job])
            calls++
            requestJob.cancel(CancellationException("precache stopped"))
            listOf(TtsVoice("local", "本书"))
        }
        try {
            TtsCacheParams.freezeSynthesis(book, context = requestJob)
            fail("cancelled freeze must not return a snapshot")
        } catch (_: CancellationException) { }
        assertEquals(1, calls)
    }

    @Test fun `显式旧config不与最新Store配置拼成合成快照`() {
        val old = store.get("book")
        store.save("book", old.withSingleVoice(route, "local"))
        try {
            TtsCacheParams.freezeSynthesis(book, old)
            fail("stale supplied config must be rejected")
        } catch (_: IllegalStateException) { }
        assertEquals(0, parseCalls)
    }
}
