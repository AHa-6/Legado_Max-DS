package io.legado.app.ui.book.read.config

import app.cash.turbine.test
import androidx.lifecycle.ViewModelStore
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.TtsPickerGateway
import io.legado.app.domain.model.TtsPickerEngine
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerEngineSnapshot
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class TtsEnginePickerViewModelTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())
    private val store = ViewModelStore()

    @After
    fun clearViewModels() = store.clear()

    private fun create(gateway: FakeEngineGateway) = TtsEnginePickerViewModel(gateway).also {
        store.put("picker", it)
    }

    @Test
    fun `引擎流失败可重试且后续列表更新可见`() = runTest(main.dispatcher) {
        val gateway = FakeEngineGateway().apply { readFailures = 1 }
        val vm = create(gateway)
        vm.state.test {
            vm.load("book-a")
            runCurrent()
            assertNotNull(expectMostRecentItem().error)
            vm.load("book-a")
            runCurrent()
            assertNull(expectMostRecentItem().error)
            gateway.snapshot.value = gateway.snapshot.value.copy(
                entries = listOf(httpEngine), selectedKey = httpEngine.key, bookOverride = true,
            )
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals(listOf(httpEngine), state.entries)
            assertEquals(httpEngine.key, state.selectedKey)
            assertEquals(true, state.bookOverride)
        }
    }

    @Test
    fun `保存失败解除忙态且重试结果在稍后订阅时仍可消费`() = runTest(main.dispatcher) {
        val gateway = FakeEngineGateway().apply { saveFailures = 1 }
        val vm = create(gateway)
        vm.state.test {
            vm.load("book-a")
            runCurrent()
            vm.save(httpEngine, global = false, voiceId = "")
            runCurrent()
            val failed = expectMostRecentItem()
            assertNotNull(failed.error)
            assertFalse(failed.saving)
            vm.saved.test { expectNoEvents() }
            vm.save(httpEngine, global = true, voiceId = "")
            runCurrent()
            assertFalse(expectMostRecentItem().saving)
            vm.saved.test { assertEquals(TtsEnginePickerSaved("book-a", true), awaitItem()) }
        }
    }

    @Test
    fun `旧书保存即使延迟返回也不能向新书发保存事件`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = FakeEngineGateway().apply { saveGate = gate }
        val vm = create(gateway)
        vm.state.test {
            vm.load("old-book")
            runCurrent()
            vm.save(httpEngine, global = false, voiceId = "")
            runCurrent()
            vm.load("new-book")
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals("old-book", gateway.savedBook)
            assertFalse(expectMostRecentItem().saving)
            vm.saved.test { expectNoEvents() }
        }
    }

    @Test
    fun `保存已完成但未消费时切书不会收到旧书事件`() = runTest(main.dispatcher) {
        val gateway = FakeEngineGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.load("old-book")
            runCurrent()
            vm.save(httpEngine, global = false, voiceId = "")
            runCurrent()
            vm.load("new-book")
            runCurrent()
            vm.saved.test { expectNoEvents() }
        }
    }

    @Test
    fun `同键目录刷新与管理返回都推进试听代次`() = runTest(main.dispatcher) {
        val gateway = FakeEngineGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.load("book-a")
            vm.loadVoices("script:engine")
            runCurrent()
            val first = expectMostRecentItem()
            org.junit.Assert.assertTrue(first.catalogGeneration > 0)
            vm.loadVoices("script:engine", force = true)
            runCurrent()
            val refreshed = expectMostRecentItem()
            assertEquals(first.voiceEngineKey, refreshed.voiceEngineKey)
            org.junit.Assert.assertTrue(refreshed.catalogGeneration > first.catalogGeneration)
            vm.load("book-a")
            runCurrent()
            org.junit.Assert.assertTrue(expectMostRecentItem().catalogGeneration > refreshed.catalogGeneration)
            assertEquals(3, gateway.voiceReads)
        }
    }

    // 与真 Gateway 同步：读取为冷流，写入可失败；不模拟 Android/DAO/Store 内部实现。
    private class FakeEngineGateway : TtsPickerGateway {
        val snapshot = MutableStateFlow(TtsPickerEngineSnapshot())
        var readFailures = 0
        var saveFailures = 0
        var saveGate: CompletableDeferred<Unit>? = null
        var savedBook: String? = null
        var voiceReads = 0

        override fun observeVoices(engineKey: String): Flow<io.legado.app.domain.model.TtsPickerVoiceSnapshot> = flow {
            voiceReads++
            emit(io.legado.app.domain.model.TtsPickerVoiceSnapshot(engineKey))
        }

        override fun observeEngines(bookUrl: String?): Flow<TtsPickerEngineSnapshot> = flow {
            if (readFailures-- > 0) throw IOException("read failed")
            emitAll(snapshot)
        }

        override suspend fun saveEngine(bookUrl: String?, engine: TtsPickerEngine?, global: Boolean, voiceId: String) {
            savedBook = bookUrl
            if (saveFailures-- > 0) throw IOException("save failed")
            saveGate?.let { withContext(NonCancellable) { it.await() } }
        }
    }

    private companion object {
        val httpEngine = TtsPickerEngine("http:42", "HTTP", "", TtsPickerEngineKind.HTTP, "42")
    }
}
