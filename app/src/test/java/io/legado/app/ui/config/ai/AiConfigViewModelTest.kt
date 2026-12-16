package io.legado.app.ui.config.ai

import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.AiConfigGateway
import io.legado.app.domain.model.AiConfigSnapshot
import io.legado.app.domain.model.AiFeatureBinding
import io.legado.app.domain.model.AiConfigModel
import io.legado.app.domain.model.AiConfigModelRef
import io.legado.app.domain.model.AiConfigProvider
import io.legado.app.help.ai.AiApiProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 状态边界：表单编辑、失败恢复和取消；网络/存储由边界 Fake 挂起，不执行真实请求。 */
class AiConfigViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private val model = AiConfigModel("stable", modelId = "model", streaming = false)
    private val provider = AiConfigProvider("local", name = "Local", baseUrl = "http://127.0.0.1:8080/proxy/v1",
        models = listOf(model), apiType = "gemini", requestTimeoutSeconds = 30)

    @Test
    fun `打开编辑取消旧刷新并保留地址且密钥每次默认隐藏`() = runTest(main.dispatcher) {
        val gateway = FakeConfigGateway(provider)
        val vm = AiConfigViewModel(gateway) { _, _ -> }
        advanceUntilIdle()
        vm.refreshModels(provider)
        runCurrent()
        vm.editProvider(provider)
        advanceUntilIdle()
        assertTrue(gateway.discoveryCancelled)
        vm.toggleKeyVisibility()
        vm.updateProvider { copy(protocol = AiApiProtocol.ANTHROPIC) }
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(provider.baseUrl, state.providerDraft!!.baseUrl)
            assertTrue(state.keyVisible)
        }
        vm.dismissEditor()
        vm.editProvider(provider)
        vm.uiState.test { assertFalse(awaitItem().keyVisible) }
    }

    @Test
    fun `保存失败不关闭表单重试保留协议超时和模型选项`() = runTest(main.dispatcher) {
        val gateway = FakeConfigGateway(provider).apply { failSave = true }
        val vm = AiConfigViewModel(gateway) { _, _ -> }
        advanceUntilIdle()
        vm.editProvider(provider)
        vm.updateProvider { copy(name = "renamed", timeoutSeconds = "45") }
        vm.saveProvider()
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertNotNull(state.providerDraft)
            assertNotNull(state.editError)
            assertFalse(state.saving)
        }
        gateway.failSave = false
        vm.saveProvider()
        advanceUntilIdle()
        assertEquals("gemini", gateway.provider.apiType)
        assertEquals(45, gateway.provider.requestTimeoutSeconds)
        assertEquals(false, gateway.provider.models.single().streaming)
        vm.uiState.test { assertNull(awaitItem().providerDraft) }
        vm.cancelRequests()
        advanceUntilIdle()
    }

    @Test
    fun `新增保存后用落盘ID获取一次列表且不自动生成`() = runTest(main.dispatcher) {
        val gateway = FakeConfigGateway(provider)
        val vm = AiConfigViewModel(gateway) { _, _ -> }
        advanceUntilIdle()
        vm.editProvider(null)
        vm.updateProvider { copy(name = "new", baseUrl = provider.baseUrl) }
        vm.saveProvider()
        advanceUntilIdle()
        assertEquals(1, gateway.providerSaves)
        assertEquals("created", gateway.provider.id)
        assertEquals(listOf("created"), gateway.discoveryIds)
        assertEquals(0, gateway.testCalls)
        assertNull(vm.uiState.value.providerDraft)
        assertTrue("created" in vm.uiState.value.fetching)
        vm.cancelRequests()
        advanceUntilIdle()
    }

    @Test
    fun `写入成功重读失败保留读取重试且不重复新增或自动请求`() = runTest(main.dispatcher) {
        val gateway = FakeConfigGateway(provider)
        val vm = AiConfigViewModel(gateway) { _, _ -> }
        advanceUntilIdle()
        vm.editProvider(null)
        vm.updateProvider { copy(name = "new", baseUrl = provider.baseUrl) }
        gateway.failLoad = true
        vm.saveProvider()
        advanceUntilIdle()
        assertEquals(1, gateway.providerSaves)
        assertNull(vm.uiState.value.providerDraft)
        assertNotNull(vm.uiState.value.loadError)
        assertFalse(vm.uiState.value.saving)
        assertTrue(gateway.discoveryIds.isEmpty())
        gateway.failLoad = false
        vm.reload()
        advanceUntilIdle()
        assertEquals(1, gateway.providerSaves)
        assertNull(vm.uiState.value.loadError)
        assertEquals("created", vm.uiState.value.snapshot.providers.single().id)
    }

    @Test
    fun `无效模型草稿不写存储且保留可修正输入`() = runTest(main.dispatcher) {
        val gateway = FakeConfigGateway(provider)
        val vm = AiConfigViewModel(gateway) { _, _ -> }
        advanceUntilIdle()
        vm.editModel(provider.id, model)
        vm.updateModel { copy(temperature = "NaN", maxTokens = "-5") }
        vm.saveModel()
        advanceUntilIdle()
        assertEquals(0, gateway.modelSaves)
        vm.uiState.test { assertEquals("-5", awaitItem().modelEditor!!.draft.maxTokens) }
    }

    @Test
    fun `手动停止生成测试清除加载且保留模型可重试`() = runTest(main.dispatcher) {
        val gateway = FakeConfigGateway(provider)
        val vm = AiConfigViewModel(gateway) { _, _ -> }
        advanceUntilIdle()
        vm.testModel(provider, model)
        runCurrent()
        vm.cancelTest()
        advanceUntilIdle()
        assertTrue(gateway.testCancelled)
        vm.uiState.test {
            val state = awaitItem()
            assertNull(state.testingRef)
            assertEquals(listOf(model), state.snapshot.providers.single().models)
        }
    }
}

private class FakeConfigGateway(var provider: AiConfigProvider) : AiConfigGateway {
    var failSave = false
    var failLoad = false
    var providerSaves = 0
    var testCalls = 0
    val discoveryIds = mutableListOf<String>()
    var modelSaves = 0
    var discoveryCancelled = false
    var testCancelled = false
    private val pendingDiscovery = CompletableDeferred<List<String>>()
    private val pendingTest = CompletableDeferred<Unit>()
    override fun load(): Flow<AiConfigSnapshot> = flow {
        if (failLoad) error("unavailable")
        emit(AiConfigSnapshot(listOf(provider)))
    }
    override suspend fun saveProvider(provider: AiConfigProvider, newProvider: Boolean): AiConfigProvider {
        if (failSave) error("unavailable")
        providerSaves++
        this.provider = if (newProvider) provider.copy(id = "created") else provider
        return this.provider
    }
    override suspend fun removeProvider(id: String) { }
    override suspend fun saveModel(providerId: String, model: AiConfigModel) { modelSaves++ }
    override suspend fun removeModel(providerId: String, modelId: String) { }
    override suspend fun bind(feature: AiFeatureBinding, ref: AiConfigModelRef) { }
    override fun discover(provider: AiConfigProvider): Flow<List<String>> = flow {
        try {
            discoveryIds += provider.id
            emit(pendingDiscovery.await())
        } catch (error: CancellationException) {
            discoveryCancelled = true
            throw error
        }
    }
    override suspend fun mergeDiscovery(provider: AiConfigProvider, ids: List<String>) = ids.size
    override suspend fun test(provider: AiConfigProvider, model: AiConfigModel) {
        testCalls++
        try { pendingTest.await() } catch (error: CancellationException) { testCancelled = true; throw error }
    }
}