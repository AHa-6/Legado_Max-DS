package io.legado.app.ui.book.read.config

import app.cash.turbine.test
import androidx.lifecycle.ViewModelStore
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.model.TtsCastAiPermission
import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsPickerAnalysis
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.domain.model.TtsPickerVoiceUndo
import io.legado.app.domain.model.TtsPickerVoiceUndoTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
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
import org.junit.Rule
import org.junit.Test

/** 与生产 Repository 一致，每次订阅只读取一次；不以热流掩盖刷新缺口。 */
class TtsEnginePickerCastColdReadTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private val store = ViewModelStore()
    @After fun clear() = store.clear()
    private fun create(gateway: ColdGateway) = TtsEnginePickerCastViewModel(gateway).also { store.put("cold", it) }

    @Test
    fun `外部目录更新后重读且同修订保留原始撤销`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            vm.saveSingleVoice("new")
            runCurrent()
            val receipt = expectMostRecentItem().voiceUndo
            assertNotNull(receipt)
            gateway.snapshot = gateway.snapshot.copy(voices = listOf(TtsPickerVoice("updated", "Updated")))
            vm.refresh(keepVoiceUndo = true)
            runCurrent()
            val fresh = expectMostRecentItem()
            assertEquals(listOf("updated"), fresh.voices.map { it.id })
            assertSame(receipt, fresh.voiceUndo)
            gateway.snapshot = gateway.snapshot.copy(cast = gateway.snapshot.cast.copy(revision = 9))
            vm.refresh(keepVoiceUndo = true)
            runCurrent()
            assertNull(expectMostRecentItem().voiceUndo)
        }
    }

    @Test
    fun `单次读取的保存失败后可重读新目录并保留失败反馈`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            gateway.failure = IllegalStateException("voice removed")
            gateway.snapshot = gateway.snapshot.copy(voices = listOf(TtsPickerVoice("replacement", "Replacement")))
            vm.saveSingleVoice("new")
            runCurrent()
            val failed = expectMostRecentItem()
            assertEquals(listOf("replacement"), failed.voices.map { it.id })
            assertEquals("voice removed", failed.error)
            assertFalse(failed.busy)
            vm.singleVoiceChanges.test { expectNoEvents() }
        }
    }

    @Test
    fun `仅撤销授权不重载脚本目录或丢失本书换声凭据`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            vm.saveSingleVoice("new")
            runCurrent()
            val before = expectMostRecentItem()
            assertNotNull(before.voiceUndo)
            vm.setAiMode("a", TtsCastAiMode.OFF, before.aiPermission)
            runCurrent()
            val after = expectMostRecentItem()
            assertEquals(TtsCastAiMode.OFF, after.aiPermission.mode)
            assertSame(before.voiceUndo, after.voiceUndo)
            assertEquals(before.catalogGeneration, after.catalogGeneration)
        }
    }

    @Test
    fun `同书换章更新分析目标并拒绝旧章迟到结果`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            val gate = CompletableDeferred<Unit>()
            gateway.analysisGate = gate
            vm.analyze(false)
            runCurrent()
            vm.bind("a", 2)
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            val state = expectMostRecentItem()
            assertFalse(state.analyzing)
            assertEquals(TtsEnginePickerCastFeedback.NONE, state.feedback)
            vm.castChanges.test { expectNoEvents() }
            gateway.analysisGate = null
            vm.analyze(false)
            runCurrent()
            assertEquals(listOf(1, 2), gateway.chapters)
        }
    }

    @Test
    fun `书级保存期间换章延后绑定且不取消已提交的保存`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            val gate = CompletableDeferred<Unit>()
            gateway.changeGate = gate
            vm.saveSingleVoice("new")
            runCurrent()
            vm.bind("a", 2)
            runCurrent()
            assertFalse(gateway.writeCancelled)
            gate.complete(Unit)
            runCurrent()
            val saved = expectMostRecentItem()
            assertNotNull(saved.voiceUndo)
            assertFalse(saved.busy)
            vm.singleVoiceChanges.test { assertEquals("a", awaitItem().bookUrl) }
            vm.analyze(false)
            runCurrent()
            assertEquals(listOf(2), gateway.chapters)
        }
    }

    @Test
    fun `目录读取失败可手动刷新恢复不改变书级选择`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        gateway.readFailure = IllegalStateException("catalog failed")
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            assertEquals("catalog failed", expectMostRecentItem().error)
            gateway.readFailure = null
            vm.refresh(keepVoiceUndo = true)
            runCurrent()
            val recovered = expectMostRecentItem()
            assertNull(recovered.error)
            assertEquals("builtin", recovered.engineKey)
            assertEquals(listOf("new"), recovered.voices.map { it.id })
        }
    }

    @Test
    fun `忙态收到刷新在保存完成后重读目录`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            val gate = CompletableDeferred<Unit>()
            gateway.changeGate = gate
            vm.saveSingleVoice("new")
            runCurrent()
            gateway.snapshot = gateway.snapshot.copy(voices = listOf(TtsPickerVoice("replacement", "Replacement")))
            vm.refresh(keepVoiceUndo = true)
            gate.complete(Unit)
            runCurrent()
            val fresh = expectMostRecentItem()
            assertEquals(listOf("replacement"), fresh.voices.map { it.id })
            assertNotNull(fresh.voiceUndo)
        }
    }

    @Test
    fun `每次成功冷读都推进目录代次同键更新可以重建试听`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            val first = expectMostRecentItem()
            org.junit.Assert.assertTrue(first.catalogGeneration > 0)
            vm.refresh(keepVoiceUndo = true)
            runCurrent()
            val second = expectMostRecentItem()
            assertEquals(first.engineKey, second.engineKey)
            org.junit.Assert.assertTrue(second.catalogGeneration > first.catalogGeneration)
        }
    }

    @Test
    fun `保存期间回到原章清除延后章目标并保持成功凭据`() = runTest(main.dispatcher) {
        val gateway = ColdGateway()
        val vm = create(gateway)
        vm.state.test {
            vm.bind("a", 1)
            runCurrent()
            val gate = CompletableDeferred<Unit>()
            gateway.changeGate = gate
            vm.saveSingleVoice("new")
            runCurrent()
            vm.bind("a", 2)
            vm.bind("a", 1)
            gate.complete(Unit)
            runCurrent()
            assertFalse(gateway.writeCancelled)
            assertNotNull(expectMostRecentItem().voiceUndo)
            vm.analyze(false)
            runCurrent()
            assertEquals(listOf(1), gateway.chapters)
        }
    }

    private class ColdGateway : TtsPickerCastGateway {
        var snapshot = TtsPickerCastSnapshot(kind = TtsPickerEngineKind.BUILTIN,
            engineKey = "builtin", voices = listOf(TtsPickerVoice("new", "New")),
            singleVoiceSupported = true, modelConfigured = true,
            aiPermission = TtsCastAiPermission(TtsCastAiMode.MANUAL, "target", "grant"))
        var failure: Exception? = null
        var analysisGate: CompletableDeferred<Unit>? = null
        var changeGate: CompletableDeferred<Unit>? = null
        var readFailure: Exception? = null
        var writeCancelled = false
        val chapters = mutableListOf<Int>()
        override fun observeCast(bookUrl: String): Flow<TtsPickerCastSnapshot> = flow {
            readFailure?.let { throw it }
            emit(snapshot)
        }
        override suspend fun setCastAiMode(
            bookUrl: String, mode: TtsCastAiMode, shown: TtsCastAiPermission,
        ): TtsCastAiPermission {
            val permission = shown.copy(mode = mode, grantId = "")
            snapshot = snapshot.copy(aiPermission = permission)
            return permission
        }

        override suspend fun changeCast(
            bookUrl: String, change: TtsPickerCastChange, permission: TtsCastAiPermission?,
        ): TtsPickerCast {
            try { changeGate?.await() } catch (cancel: kotlinx.coroutines.CancellationException) {
                writeCancelled = true
                throw cancel
            }
            failure?.let { throw it }
            val voice = (change as TtsPickerCastChange.SingleVoice).voiceId
            val receipt = TtsPickerVoiceUndo(bookUrl, 3, "builtin", voice, "", target = TtsPickerVoiceUndoTarget.SINGLE)
            val saved = TtsPickerCast(revision = 3, singleVoiceId = voice, voiceUndo = receipt)
            snapshot = snapshot.copy(cast = saved.copy(voiceUndo = null), singleVoiceId = voice,
                effectiveSingleVoiceId = voice)
            return saved
        }
        override suspend fun useBuiltin(bookUrl: String): TtsPickerCast = error("unused")
        override suspend fun analyzeChapter(
            bookUrl: String, chapterIndex: Int, force: Boolean, permission: TtsCastAiPermission,
        ): TtsPickerAnalysis? {
            chapters += chapterIndex
            analysisGate?.let { withContext(NonCancellable) { it.await() } }
            return null
        }
    }
}
