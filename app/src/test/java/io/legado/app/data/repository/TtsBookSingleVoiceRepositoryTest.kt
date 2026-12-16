package io.legado.app.data.repository

import androidx.room.RoomDatabase
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.HttpTTSDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerVoiceUndoTarget
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.TtsCastConfigStore
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsVoice
import io.mockk.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 使用真实命令分发和真实 Store 核心，外部目录/DAO 为测试边界；本轮不运行。 */
class TtsBookSingleVoiceRepositoryTest {
    private val books = mockk<BookDao>()
    private val chapters = mockk<BookChapterDao>(relaxed = true)
    private val http = mockk<HttpTTSDao>(relaxed = true)
    private val database = mockk<RoomDatabase>(relaxed = true)
    private val book = Book(bookUrl = "book", name = "书")
    private val values = mutableMapOf<String, TtsCastConfig>()
    private val store = TtsCastConfigStore({ values[it] ?: TtsCastConfig() }, { url, config -> values[url] = config })
    private val repository = TtsPickerRepository(books, chapters, http, database)
    private val player = ReadAloudPlayerRepository(mockk(relaxed = true), books, chapters, http)
    private var engineKey = "builtin"
    private var catalogue = listOf(TtsVoice("global", "默认"), TtsVoice("local", "本书"))

    @Before fun setUp() {
        mockkObject(TtsCastStore, TtsCacheParams, TtsEngineStore, AiConfigStore)
        every { books.getBook("book") } returns book
        every { TtsCacheParams.kind(book) } answers { if (engineKey == "builtin") TtsCacheParams.Kind.BUILTIN else TtsCacheParams.Kind.SCRIPT }
        every { TtsCacheParams.engineSelection(book) } answers { engineKey }
        every { TtsEngineStore.voicesForKey(any(), any()) } answers { catalogue }
        every { TtsEngineStore.catalogueForEngine(any(), any(), any()) } answers { catalogue }
        coEvery { TtsEngineStore.catalogueForEngineCancellable(any()) } answers { catalogue }
        every { TtsEngineStore.catalogueGeneration } returns 0L
        every { TtsEngineStore.invalidateVoiceCatalogue(any()) } returns Unit
        every { TtsEngineStore.engineForKey(any()) } answers {
            io.legado.app.help.tts.TtsEngineSetting(id = engineKey, script = "test-definition")
        }
        every { TtsEngineStore.selectedVoiceForKey(any()) } returns "global"
        every { TtsCacheParams.engineKey(book) } returns "frozen-engine"
        every { AiConfigStore.castingModel() } returns AiModelRef.NONE
        every { AiConfigStore.isConfigured(any()) } returns false
        every { TtsCastStore.get(any()) } answers { store.get(firstArg()) }
        every { TtsCastStore.voiceSnapshot(any()) } answers { store.voiceSnapshot(firstArg()) }
        every { TtsCastStore.changeSingleVoiceWithUndo(any(), any(), any(), any(), any()) } answers {
            store.changeSingleVoiceWithUndo(firstArg(), secondArg(), thirdArg(), arg(3), arg(4))
        }
        every { TtsCastStore.restoreSingleVoiceIfCurrent(any(), any(), any(), any(), any(), any()) } answers {
            store.restoreSingleVoiceIfCurrent(firstArg(), secondArg(), thirdArg(), arg(3), arg(4), arg(5))
        }
    }
    @After fun tearDown() { unmockkAll() }

    @Test fun `SingleVoice返回单人凭据并支持UndoVoice恢复跟随`() = runTest {
        val changed = repository.changeCast("book", TtsPickerCastChange.SingleVoice("builtin", "local"))
        assertEquals("local", changed.singleVoiceId)
        assertEquals(TtsPickerVoiceUndoTarget.SINGLE, changed.voiceUndo!!.target)
        val restored = repository.changeCast("book", TtsPickerCastChange.UndoVoice(changed.voiceUndo!!))
        assertEquals("", restored.singleVoiceId)
        assertNull(restored.voiceUndo)
        verify(exactly = 0) { books.update(*anyVararg<Book>()) }
        verify(exactly = 0) { TtsEngineStore.setSelectedVoiceId(any()) }
        verify(exactly = 0) { TtsEngineStore.setImportedSelectedVoiceId(any(), any()) }
    }
    @Test fun `非当前引擎声音和外引擎目录id写入前拒绝`() = runTest {
        val invalid = listOf(TtsPickerCastChange.SingleVoice("script:foreign", "local"),
            TtsPickerCastChange.SingleVoice("builtin", "foreign"))
        invalid.forEach { command ->
            try { repository.changeCast("book", command); fail("invalid save") }
            catch (_: IllegalArgumentException) { }
            catch (_: IllegalStateException) { }
        }
        assertTrue(values.isEmpty())
    }
    @Test fun `当前引擎快照同时返回覆盖有效id和支持能力且播放器使用本书名称`() = runTest {
        val before = repository.observeCast("book").first()
        assertTrue(before.singleVoiceSupported)
        assertEquals("", before.singleVoiceId)
        assertEquals("global", before.effectiveSingleVoiceId)
        repository.changeCast("book", TtsPickerCastChange.SingleVoice("builtin", "local"))
        val selected = repository.observeCast("book").first()
        assertEquals("local", selected.singleVoiceId)
        assertEquals("local", selected.cast.singleVoiceId)
        assertEquals("local", selected.effectiveSingleVoiceId)
        assertEquals("本书", player.loadSession("book", null)!!.voiceLabel)
        repository.changeCast("book", TtsPickerCastChange.SingleVoice("builtin", ""))
        assertEquals("global", repository.observeCast("book").first().effectiveSingleVoiceId)
        assertEquals("默认", player.loadSession("book", null)!!.voiceLabel)
    }
    @Test fun `播放器查询目录取消继续向调用方抛出`() = runTest {
        val cancelled = CancellationException("player request closed")
        coEvery { TtsEngineStore.catalogueForEngineCancellable(any()) } throws cancelled
        try {
            player.loadSession("book", null)
            fail("player cancellation must propagate")
        } catch (actual: CancellationException) {
            assertSame(cancelled, actual)
        }
    }

    @Test fun `实际Store可取消入口把当前Job交给共享目录`() = runTest {
        val expectedJob = currentCoroutineContext()[Job]
        var receivedJob: Job? = null
        coEvery { TtsEngineStore.catalogueForEngineCancellable(any()) } coAnswers { callOriginal() }
        every { TtsEngineStore.catalogueForEngine(any(), any(), any()) } answers {
            receivedJob = thirdArg<kotlin.coroutines.CoroutineContext>()[Job]
            catalogue
        }
        assertEquals(catalogue, TtsEngineStore.catalogueForEngineCancellable(
            io.legado.app.help.tts.TtsEngineSetting(id = "active-request"),
        ))
        assertNotNull(expectedJob)
        assertSame(expectedJob, receivedJob)
    }

    @Test fun `切换实际引擎时快照不能带上其他引擎的书覆盖`() = runTest {
        repository.changeCast("book", TtsPickerCastChange.SingleVoice("builtin", "local"))
        engineKey = "script:other"
        val snapshot = repository.observeCast("book").first()
        assertEquals("script:other", snapshot.engineKey)
        assertEquals("", snapshot.singleVoiceId)
        assertEquals("", snapshot.cast.singleVoiceId)
        assertEquals("global", snapshot.effectiveSingleVoiceId)
        repository.changeCast("book", TtsPickerCastChange.SingleVoice(engineKey, "local"))
        assertEquals("local", store.get("book").singleVoiceId("builtin"))
        assertEquals("local", store.get("book").singleVoiceId("script:other"))
    }
    @Test fun `目录为空包括清除也不伪装声音支持`() = runTest {
        catalogue = emptyList()
        assertFalse(repository.observeCast("book").first().singleVoiceSupported)
        try { repository.changeCast("book", TtsPickerCastChange.SingleVoice("builtin", "")); fail("empty catalogue") }
        catch (_: IllegalArgumentException) { }
        assertTrue(values.isEmpty())
    }
}
