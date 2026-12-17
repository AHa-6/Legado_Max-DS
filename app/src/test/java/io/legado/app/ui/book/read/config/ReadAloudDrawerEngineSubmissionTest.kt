package io.legado.app.ui.book.read.config

import androidx.lifecycle.ViewModelStore
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.TtsPickerGateway
import io.legado.app.domain.model.TtsPickerEngine
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerEngineSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 宿主需要同步知道请求是否获接纳，避免 StateFlow 合并前连点绕过忙态。 */
class ReadAloudDrawerEngineSubmissionTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())
    private val store = ViewModelStore()

    @After
    fun clear() = store.clear()

    @Test
    fun `同一帧只接纳一次引擎保存且失败可重试`() = runTest(main.dispatcher) {
        var fail = true
        val release = CompletableDeferred<Unit>()
        val gateway = object : TtsPickerGateway {
            override fun observeEngines(bookUrl: String?) = flowOf(TtsPickerEngineSnapshot())
            override suspend fun saveEngine(bookUrl: String?, engine: TtsPickerEngine?, global: Boolean, voiceId: String) {
                release.await()
                if (fail) throw IllegalStateException("save failed")
            }
        }
        val vm = TtsEnginePickerViewModel(gateway).also { store.put("drawer-picker", it) }
        val entry = TtsPickerEngine("http:1", "HTTP", "", TtsPickerEngineKind.HTTP, "1")
        vm.load("a")
        assertTrue(vm.trySave(entry, false, ""))
        assertTrue(vm.saveInFlight)
        assertFalse(vm.trySave(entry, false, ""))
        release.complete(Unit)
        runCurrent()
        assertFalse(vm.saveInFlight)
        fail = false
        assertTrue(vm.trySave(entry, false, ""))
        runCurrent()
        assertFalse(vm.saveInFlight)
    }

    @Test
    fun `已保存结果在宿主重建前可查询并由宿主完成后确认`() = runTest(main.dispatcher) {
        val gateway = object : TtsPickerGateway {
            override fun observeEngines(bookUrl: String?) = flowOf(TtsPickerEngineSnapshot())
            override suspend fun saveEngine(bookUrl: String?, engine: TtsPickerEngine?, global: Boolean, voiceId: String) = Unit
        }
        val vm = TtsEnginePickerViewModel(gateway).also { store.put("drawer-result", it) }
        vm.load("a")
        val entry = TtsPickerEngine("http:1", "HTTP", "", TtsPickerEngineKind.HTTP, "1")
        assertTrue(vm.trySave(entry, false, ""))
        runCurrent()
        val result = TtsEnginePickerSaved("a", false)
        org.junit.Assert.assertEquals(result, vm.pendingSave)
        vm.acknowledgeSaved(result)
        org.junit.Assert.assertNull(vm.pendingSave)
    }
}
