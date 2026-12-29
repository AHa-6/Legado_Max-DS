package io.legado.app.ui.book.read.config

import app.cash.turbine.test
import androidx.lifecycle.ViewModelStore
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsCastAiPermission
import io.legado.app.domain.model.TtsPickerAnalysis
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerSpeaker
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.domain.model.TtsPickerVoiceUndo
import io.legado.app.domain.model.TtsPickerVoiceUndoTarget
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Fake 只返回指定的数据层结果；不复制 Store 的旧值捕获、校验或撤销算法。 */
class TtsEnginePickerCastVoiceUndoTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())
    private val store = ViewModelStore()

    @After
    fun clearViewModels() = store.clear()

    private fun create(gateway: VoiceGateway) = TtsEnginePickerCastViewModel(gateway).also {
        store.put("voice-undo", it)
    }

    @Test
    fun `角色成功只保留数据层凭据并回填返回值`() = runTest(main.dispatcher) {
        val receipt = castReceipt(previous = "store-real-old")
        val gateway = VoiceGateway().apply { returned = saved(receipt) }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("new")
            runCurrent()
            val state = expectMostRecentItem()
            assertSame(receipt, state.voiceUndo)
            assertEquals("store-real-old", state.voiceUndo?.previousVoiceId)
            assertEquals("new", state.cast.speaker("Alice")?.voiceId)
            assertNull(state.voiceTarget)
            assertFalse(state.busy)
        }
    }

    @Test
    fun `撤销透传原凭据且使用数据层最新配置回填`() = runTest(main.dispatcher) {
        val receipt = castReceipt()
        val gateway = VoiceGateway().apply { returned = saved(receipt) }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("new")
            runCurrent()
            gateway.returned = TtsPickerCast(revision = 4, speakers = listOf(
                TtsPickerSpeaker("Alice", aliases = listOf("retained"), voiceId = "from-store"),
                TtsPickerSpeaker("Bob", voiceId = "untouched"),
            ))
            vm.undoVoice()
            runCurrent()
            assertSame(receipt, (gateway.changes.last().second as TtsPickerCastChange.UndoVoice).receipt)
            val state = expectMostRecentItem()
            assertEquals("from-store", state.cast.speaker("Alice")?.voiceId)
            assertEquals(listOf("retained"), state.cast.speaker("Alice")?.aliases)
            assertEquals("untouched", state.cast.speaker("Bob")?.voiceId)
            assertNull(state.voiceUndo)
            assertNull(state.error)
        }
    }

    @Test
    fun `撤销拒绝后保留新值显示错误并消费凭据`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply { returned = saved(castReceipt()) }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("new")
            runCurrent()
            gateway.failure = IllegalStateException("revision changed")
            vm.undoVoice()
            runCurrent()
            val failed = expectMostRecentItem()
            assertEquals("new", failed.cast.speaker("Alice")?.voiceId)
            assertEquals("revision changed", failed.error)
            assertNull(failed.voiceUndo)
            assertFalse(failed.busy)
            vm.undoVoice()
            runCurrent()
            assertEquals(2, gateway.changes.size)
        }
    }

    @Test
    fun `后续保存开始即清旧撤销且失败不恢复凭据`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply { returned = saved(castReceipt()) }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("new")
            runCurrent()
            val gate = CompletableDeferred<Unit>()
            gateway.gate = gate
            gateway.failure = IOException("save failed")
            vm.setEnabled(true)
            runCurrent()
            val writing = expectMostRecentItem()
            assertTrue(writing.busy)
            assertNull(writing.voiceUndo)
            vm.undoVoice()
            gate.complete(Unit)
            runCurrent()
            assertNull(expectMostRecentItem().voiceUndo)
            assertEquals(2, gateway.changes.size)
        }
    }

    @Test
    fun `关闭撤销提示不写配置且普通返回不得凭空生成撤销`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply { returned = saved(castReceipt()) }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("new")
            runCurrent()
            vm.dismissVoiceUndo()
            runCurrent()
            assertNull(expectMostRecentItem().voiceUndo)
            assertEquals(1, gateway.changes.size)
            vm.setEnabled(true)
            runCurrent()
            assertNull(expectMostRecentItem().voiceUndo)
        }
    }

    @Test
    fun `引擎切换尝试失败也清旧撤销`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply { returned = saved(castReceipt()) }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("new")
            runCurrent()
            gateway.failure = IOException("engine failed")
            vm.switchToBuiltin()
            runCurrent()
            val failed = expectMostRecentItem()
            assertNull(failed.voiceUndo)
            assertNotNull(failed.error)
        }
    }

    @Test
    fun `同书后续修订刷新会失效旧撤销且展示新快照`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply { returned = saved(castReceipt()) }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("new")
            runCurrent()
            gateway.emit("book-a", snapshot(cast = TtsPickerCast(revision = 8)))
            runCurrent()
            val state = expectMostRecentItem()
            assertNull(state.voiceUndo)
            assertEquals(8L, state.cast.revision)
        }
    }

    @Test
    fun `实际引擎A到B到A不能复用旧撤销`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply { returned = saved(castReceipt()) }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.selectVoice(TtsEnginePickerVoiceTarget(speaker = "Alice"))
            vm.saveVoice("new")
            runCurrent()
            gateway.emit("book-a", snapshot(engineKey = "script:b", kind = TtsPickerEngineKind.SCRIPT))
            runCurrent()
            val changedEngine = expectMostRecentItem()
            assertNull(changedEngine.voiceUndo)
            assertEquals("script:b", changedEngine.engineKey)
            gateway.emit("book-a", snapshot())
            runCurrent()
            assertNull(expectMostRecentItem().voiceUndo)
            vm.undoVoice()
            assertEquals(1, gateway.changes.size)
        }
    }

    @Test
    fun `刷新和换书清凭据并排空旧单人保存通知`() = runTest(main.dispatcher) {
        val receipt = singleReceipt()
        val gateway = VoiceGateway().apply { returned = saved(receipt, single = "new") }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.saveSingleVoice("new")
            runCurrent()
            assertSame(receipt, expectMostRecentItem().voiceUndo)
            vm.refresh()
            runCurrent()
            assertNull(expectMostRecentItem().voiceUndo)
            vm.bind("book-b", 2)
            runCurrent()
            val changedBook = expectMostRecentItem()
            assertEquals("book-b", changedBook.bookUrl)
            assertNull(changedBook.voiceUndo)
            vm.singleVoiceChanges.test { expectNoEvents() }
        }
    }

    @Test
    fun `本书单人状态完整暴露覆盖有效声音和实际支持能力`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals("book-a", state.bookUrl)
            assertEquals("old", state.singleVoiceId)
            assertEquals("effective-old", state.effectiveSingleVoiceId)
            assertTrue(state.singleVoiceSupported)
            assertEquals("builtin", state.engineKey)
            assertEquals(listOf("old", "new"), state.voices.map { it.id })
        }
    }

    @Test
    fun `单人写入只用当前引擎且成功前不通知返回`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val receipt = singleReceipt()
        val gateway = VoiceGateway().apply { this.gate = gate; returned = saved(receipt, single = "new") }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.saveSingleVoice("new")
            runCurrent()
            assertTrue(expectMostRecentItem().busy)
            vm.singleVoiceChanges.test { expectNoEvents() }
            vm.saveSingleVoice("old")
            assertEquals(listOf("book-a" to TtsPickerCastChange.SingleVoice("builtin", "new")), gateway.changes)
            gate.complete(Unit)
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals("new", state.singleVoiceId)
            assertSame(receipt, state.voiceUndo)
            assertFalse(state.busy)
            vm.singleVoiceChanges.test {
                val event = awaitItem()
                assertEquals("book-a", event.bookUrl)
                assertEquals("builtin", event.engineKey)
                assertEquals("new", event.voiceId)
                assertSame(receipt, event.voiceUndo)
                expectNoEvents()
            }
        }
    }

    @Test
    fun `单人保存失败留目录且不发送成功事件可重试`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply { failure = IOException("single failed") }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.saveSingleVoice("new")
            runCurrent()
            val failed = expectMostRecentItem()
            assertEquals("old", failed.singleVoiceId)
            assertEquals(2, failed.voices.size)
            assertNotNull(failed.error)
            assertFalse(failed.busy)
            vm.singleVoiceChanges.test { expectNoEvents() }
            gateway.failure = null
            gateway.returned = saved(singleReceipt(), single = "new")
            vm.saveSingleVoice("new")
            runCurrent()
            val retried = expectMostRecentItem()
            assertEquals("new", retried.singleVoiceId)
            assertNull(retried.error)
        }
    }

    @Test
    fun `空id恢复跟随并从新快照读取实际默认声音`() = runTest(main.dispatcher) {
        val receipt = singleReceipt(voice = "", previous = "old")
        val gateway = VoiceGateway().apply {
            returned = saved(receipt, single = "")
            afterWrite = snapshot(cast = returned.copy(voiceUndo = null), single = "", effective = "engine-default")
        }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.saveSingleVoice("")
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals(TtsPickerCastChange.SingleVoice("builtin", ""), gateway.changes.single().second)
            assertEquals("", state.singleVoiceId)
            assertEquals("engine-default", state.effectiveSingleVoiceId)
            assertSame(receipt, state.voiceUndo)
        }
    }

    @Test
    fun `单人撤销回填单人覆盖与数据层有效默认值`() = runTest(main.dispatcher) {
        val receipt = singleReceipt(previous = "")
        val gateway = VoiceGateway().apply { returned = saved(receipt, single = "new") }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.saveSingleVoice("new")
            runCurrent()
            gateway.returned = TtsPickerCast(revision = 4, singleVoiceId = "")
            gateway.afterWrite = snapshot(cast = gateway.returned, single = "", effective = "default-after-undo")
            vm.undoVoice()
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals("", state.singleVoiceId)
            assertEquals("default-after-undo", state.effectiveSingleVoiceId)
            assertNull(state.voiceUndo)
            assertSame(receipt, (gateway.changes.last().second as TtsPickerCastChange.UndoVoice).receipt)
        }
    }

    @Test
    fun `不支持单人目录时不发写入且不擅自切引擎`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply {
            emit("book-a", snapshot(engineKey = "system", kind = TtsPickerEngineKind.SYSTEM, supported = false))
        }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.saveSingleVoice("")
            runCurrent()
            assertTrue(gateway.changes.isEmpty())
            assertEquals(0, gateway.builtinCalls)
            assertFalse(expectMostRecentItem().singleVoiceSupported)
        }
    }

    @Test
    fun `换书后延迟单人结果不回填新书不发送旧返回`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = VoiceGateway().apply { this.gate = gate; returned = saved(singleReceipt(), single = "new") }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.saveSingleVoice("new")
            runCurrent()
            vm.bind("book-b", 2)
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals("book-b", state.bookUrl)
            assertEquals("old", state.singleVoiceId)
            assertNull(state.voiceUndo)
            assertFalse(state.busy)
            vm.singleVoiceChanges.test { expectNoEvents() }
        }
    }

    @Test
    fun `保存期间切实际引擎不让迟到结果关闭新目录`() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val gateway = VoiceGateway().apply { this.gate = gate; returned = saved(singleReceipt(), single = "new") }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.saveSingleVoice("new")
            runCurrent()
            gateway.emit("book-a", snapshot(engineKey = "script:b", kind = TtsPickerEngineKind.SCRIPT))
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals("script:b", state.engineKey)
            assertNull(state.voiceUndo)
            assertFalse(state.busy)
            vm.singleVoiceChanges.test { expectNoEvents() }
        }
    }

    @Test
    fun `主动切内置成功后的冷读仍保留成功通知`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway().apply {
            emit("book-a", snapshot(engineKey = "system", kind = TtsPickerEngineKind.SYSTEM, supported = false))
            returned = TtsPickerCast(enabled = true, revision = 1)
        }
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            vm.switchToBuiltin()
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals("builtin", state.engineKey)
            assertEquals(TtsPickerEngineKind.BUILTIN, state.kind)
            assertEquals(TtsEnginePickerCastFeedback.ENGINE_CHANGED, state.feedback)
            assertTrue(state.cast.enabled)
            assertFalse(state.busy)
            vm.engineChanges.test {
                assertEquals(Unit, awaitItem())
                expectNoEvents()
            }
        }
    }

    @Test
    fun `保存后冷读等待期间保留当前引擎和目录供宿主核对事件`() = runTest(main.dispatcher) {
        val gateway = VoiceGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("book-a", 1)
            runCurrent()
            val refreshGate = CompletableDeferred<Unit>()
            gateway.observeGate = refreshGate
            gateway.returned = saved(singleReceipt(), single = "new")
            vm.saveSingleVoice("new")
            runCurrent()
            val waiting = expectMostRecentItem()
            assertEquals("book-a", waiting.bookUrl)
            assertEquals("builtin", waiting.engineKey)
            assertEquals(listOf("old", "new"), waiting.voices.map { it.id })
            assertEquals("new", waiting.singleVoiceId)
            assertTrue(waiting.loading)
            assertFalse(waiting.busy)
            vm.singleVoiceChanges.test {
                val change = awaitItem()
                assertEquals(waiting.engineKey, change.engineKey)
                expectNoEvents()
            }
            refreshGate.complete(Unit)
            runCurrent()
            val refreshed = expectMostRecentItem()
            assertEquals("new", refreshed.singleVoiceId)
            assertFalse(refreshed.loading)
            assertNotNull(refreshed.voiceUndo)
        }
    }

    private fun castReceipt(previous: String = "old") = TtsPickerVoiceUndo(
        bookUrl = "book-a", expectedRevision = 3, expectedEngineKey = "builtin",
        expectedVoiceId = "new", previousVoiceId = previous, speakerName = "Alice",
    )

    private fun singleReceipt(voice: String = "new", previous: String = "old") = TtsPickerVoiceUndo(
        bookUrl = "book-a", expectedRevision = 3, expectedEngineKey = "builtin",
        expectedVoiceId = voice, previousVoiceId = previous, target = TtsPickerVoiceUndoTarget.SINGLE,
    )

    private fun saved(receipt: TtsPickerVoiceUndo, single: String = "old") = TtsPickerCast(
        revision = 3, speakers = listOf(TtsPickerSpeaker("Alice", voiceId = "new")),
        singleVoiceId = single, voiceUndo = receipt,
    )

    private fun snapshot(
        cast: TtsPickerCast = TtsPickerCast(singleVoiceId = "old"),
        engineKey: String = "builtin",
        kind: TtsPickerEngineKind = TtsPickerEngineKind.BUILTIN,
        single: String = "old",
        effective: String = "effective-old",
        supported: Boolean = true,
    ) = TtsPickerCastSnapshot(cast = cast, kind = kind, engineKey = engineKey,
        voices = listOf(TtsPickerVoice("old", "Old"), TtsPickerVoice("new", "New")),
        modelConfigured = true, singleVoiceId = single,
        effectiveSingleVoiceId = effective, singleVoiceSupported = supported)

    private inner class VoiceGateway : TtsPickerCastGateway {
        private val snapshots = mutableMapOf<String, MutableStateFlow<TtsPickerCastSnapshot>>()
        var returned = TtsPickerCast()
        var failure: Exception? = null
        var gate: CompletableDeferred<Unit>? = null
        var afterWrite: TtsPickerCastSnapshot? = null
        var observeGate: CompletableDeferred<Unit>? = null
        var builtinCalls = 0
        val changes = mutableListOf<Pair<String, TtsPickerCastChange>>()

        fun emit(bookUrl: String, value: TtsPickerCastSnapshot) {
            snapshots.getOrPut(bookUrl) { MutableStateFlow(snapshot()) }.value = value
        }

        override fun observeCast(bookUrl: String): Flow<TtsPickerCastSnapshot> = flow {
            observeGate?.await()
            emitAll(snapshots.getOrPut(bookUrl) { MutableStateFlow(snapshot()) })
        }

        override suspend fun setCastAiMode(
            bookUrl: String, mode: TtsCastAiMode, shown: TtsCastAiPermission,
        ): TtsCastAiPermission = error("unused")

        override suspend fun changeCast(
            bookUrl: String, change: TtsPickerCastChange, permission: TtsCastAiPermission?,
        ): TtsPickerCast {
            changes += bookUrl to change
            gate?.let { withContext(NonCancellable) { it.await() } }
            failure?.let { throw it }
            // 模拟同一次成功写入后的冷读，不重新实现 Store 的校验或撤销算法。
            val current = snapshots.getValue(bookUrl).value
            emit(bookUrl, afterWrite ?: current.copy(cast = returned.copy(voiceUndo = null),
                singleVoiceId = returned.singleVoiceId,
                effectiveSingleVoiceId = returned.singleVoiceId.ifEmpty { current.effectiveSingleVoiceId }))
            return returned
        }

        override suspend fun useBuiltin(bookUrl: String): TtsPickerCast {
            builtinCalls++
            failure?.let { throw it }
            emit(bookUrl, snapshot(cast = returned.copy(voiceUndo = null), single = returned.singleVoiceId,
                effective = returned.singleVoiceId))
            return returned
        }

        override suspend fun analyzeChapter(
            bookUrl: String, chapterIndex: Int, force: Boolean, permission: TtsCastAiPermission,
        ): TtsPickerAnalysis? = null
    }
}
