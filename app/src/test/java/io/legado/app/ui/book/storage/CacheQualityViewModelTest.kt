package io.legado.app.ui.book.storage

import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.mockk.every
import io.mockk.just
import io.mockk.Runs
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.Before
import org.junit.After
import io.legado.app.domain.gateway.CacheQualityGateway
import io.legado.app.help.book.CacheQualityCheck
import io.legado.app.help.book.CacheQualityFailure
import io.legado.app.help.book.CacheQualityIssue
import io.legado.app.help.book.CacheQualityReport
import io.legado.app.help.book.CacheQualitySettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CacheQualityViewModelTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    @Before
    fun mockLogging() {
        mockkObject(AppLog)
        every { AppLog.put(any(), any(), any(), any(), any()) } just Runs
    }

    @After
    fun restoreLogging() {
        unmockkObject(AppLog)
    }

    @Test
    fun `打开单书报告只展示该书且取消清理不会删除缓存`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.uiState.test {
            assertEquals(listOf("a"), awaitItem().issues.map { it.bookUrl })
            cancelAndIgnoreRemainingEvents()
        }
        vm.toggleSelectAll()
        vm.requestDelete()
        assertEquals(1, vm.uiState.value.confirmDelete.size)
        assertTrue(gateway.deleted.isEmpty())
        vm.dismissDelete()
        assertTrue(gateway.deleted.isEmpty())
        vm.dismiss()
    }

    @Test
    fun `另一入口保存规则后重新打开报告读取最新配置`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.dismiss()
        gateway.currentSettings = CacheQualitySettings(300, "新规则")
        vm.open(setOf("b"))
        advanceUntilIdle()
        vm.openSettings()
        val draft = requireNotNull(vm.uiState.value.settingsDialog)
        assertEquals("300", draft.threshold)
        assertEquals(gateway.currentSettings.rules, draft.rules)
        assertEquals(listOf("b"), vm.uiState.value.issues.map { it.bookUrl })
        assertTrue(gateway.checked.isEmpty())
        vm.dismiss()
    }

    @Test
    fun `批量报告可以取消全选且重查后需重新勾选`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        val scope = setOf("a", "b")
        vm.open(scope)
        advanceUntilIdle()
        assertTrue(gateway.checked.isEmpty())
        vm.toggleSelectAll()
        assertTrue(vm.uiState.value.allSelected)
        vm.toggleSelectAll()
        assertTrue(vm.uiState.value.selectedIds.isEmpty())
        vm.toggleSelection("a\nchapter")
        vm.check()
        advanceUntilIdle()
        assertEquals(scope, gateway.checked)
        vm.requestDelete()
        assertTrue(vm.uiState.value.confirmDelete.isEmpty())
        assertTrue(gateway.deleted.isEmpty())
        vm.dismiss()
    }

    @Test
    fun `报告中的正文变更后不继承旧勾选`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a", "b"))
        advanceUntilIdle()
        vm.toggleSelectAll()
        val report = gateway.reports.value
        gateway.reports.value = report.copy(issues = report.issues.map {
            if (it.bookUrl == "a") it.copy(contentHash = "new") else it
        })
        advanceUntilIdle()
        assertEquals(setOf("b\nchapter"), vm.uiState.value.selectedIds)
        assertFalse(vm.uiState.value.allSelected)
        vm.dismiss()
    }

    @Test
    fun `确认只清理选中的疑似正文并清空选择`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a", "b"))
        advanceUntilIdle()
        vm.cacheChanges.test {
            vm.toggleSelection("a\nchapter")
            vm.requestDelete()
            expectNoEvents()
            vm.confirmDelete()
            advanceUntilIdle()
            assertEquals(setOf("a"), awaitItem())
            expectNoEvents()
        }
        assertEquals(listOf("a"), gateway.deleted.map { it.bookUrl })
        assertTrue(vm.uiState.value.selectedIds.isEmpty())
        assertFalse(vm.uiState.value.working)
        vm.dismiss()
    }

    @Test
    fun `自动模式确认后才保存并重查当前范围且可以切回手动`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.openSettings()
        fun draft() = requireNotNull(vm.uiState.value.settingsDialog)
        assertFalse(draft().autoClear)
        vm.setAutoClear(true)
        vm.saveSettings()
        advanceUntilIdle()
        assertTrue(draft().confirmAutoClear)
        assertEquals(0, gateway.saved)
        assertTrue(gateway.checked.isEmpty())
        vm.dismissSettings()
        assertFalse(draft().confirmAutoClear)
        vm.dismissSettings()
        vm.openSettings()
        assertFalse(draft().autoClear)
        vm.setAutoClear(true)
        vm.toggleRule(draft().rules.first().id)
        vm.saveSettings()
        vm.confirmAutoClear()
        advanceUntilIdle()
        assertTrue(gateway.currentSettings.autoClear)
        assertFalse(gateway.currentSettings.rules.first().enabled)
        assertEquals(setOf("a"), gateway.checked)
        assertEquals(gateway.currentSettings, gateway.checkedSettings)
        assertTrue(gateway.deleted.isEmpty())
        vm.openSettings()
        assertTrue(draft().autoClear)
        vm.setAutoClear(false)
        vm.saveSettings()
        advanceUntilIdle()
        assertFalse(gateway.currentSettings.autoClear)
        assertEquals(gateway.currentSettings, gateway.checkedSettings)
        assertEquals(2, gateway.saved)
        vm.dismiss()
    }

    @Test
    fun `已开启自动模式后保存并重查不再要求手动确认清理`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply { currentSettings = CacheQualitySettings(autoClear = true) }
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.openSettings()
        vm.editThreshold("300")
        assertTrue(gateway.checked.isEmpty())
        vm.saveSettings()
        advanceUntilIdle()
        assertNull(vm.uiState.value.settingsDialog)
        assertTrue(vm.uiState.value.confirmDelete.isEmpty())
        assertEquals(setOf("a"), gateway.checked)
        assertTrue(gateway.checkedSettings!!.autoClear)
        assertTrue(gateway.deleted.isEmpty())
        vm.dismiss()
    }

    @Test
    fun `后台自动清理只刷新实际涉及的书且报告只统计当前范围`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.cacheChanges.test {
            val checks = listOf(
                CacheQualityCheck(bookUrl = "a", autoCleared = 2),
                CacheQualityCheck(bookUrl = "b", autoCleared = 1),
                CacheQualityCheck(bookUrl = "c"),
            )
            gateway.reports.value = CacheQualityReport(checks = checks)
            advanceUntilIdle()
            assertEquals(setOf("a", "b"), awaitItem())
            assertEquals(2, vm.uiState.value.autoCleared)
            gateway.reports.value = gateway.reports.value.copy(failures = listOf(CacheQualityFailure(bookUrl = "a")))
            advanceUntilIdle()
            expectNoEvents()
        }
        vm.dismiss()
    }

    @Test
    fun `逐条新增编辑和停用只改草稿且统一保存重查`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.openSettings()
        fun draft() = requireNotNull(vm.uiState.value.settingsDialog)
        val original = draft().rules
        for (name in listOf("错误页", "重复提示")) {
            vm.openRule(null)
            vm.editRule(name, "请求失败")
            vm.applyRule()
        }
        val (first, second) = draft().rules.takeLast(2)
        assertNotEquals(first.id, second.id)
        vm.toggleRule(first.id)
        vm.openRule(second.id)
        vm.editRule("新提示", "重试")
        vm.applyRule()
        vm.openRule(original.first().id)
        vm.removeRule()
        vm.editThreshold("0")
        assertEquals(0, gateway.saved)
        assertTrue(gateway.checked.isEmpty())
        vm.saveSettings()
        advanceUntilIdle()
        assertEquals(1, gateway.saved)
        assertEquals(setOf("a"), gateway.checked)
        assertTrue(gateway.deleted.isEmpty())
        assertEquals(0, gateway.currentSettings.shortChapterThreshold)
        assertEquals(
            original.drop(1) + first.copy(enabled = false) + second.copy(name = "新提示", pattern = "重试"),
            gateway.currentSettings.rules,
        )
        vm.openSettings()
        assertEquals(gateway.currentSettings.rules, draft().rules)
        vm.openRule(second.id)
        vm.editRule("不保存", "取消")
        vm.dismissSettings()
        assertNull(draft().editor)
        assertEquals("新提示", draft().rules.last().name)
        vm.toggleRule(first.id)
        vm.dismissSettings()
        vm.openSettings()
        assertEquals(gateway.currentSettings.rules, draft().rules)
        assertEquals(1, gateway.saved)
        vm.dismiss()
    }

    @Test
    fun `旧配置中无效的一条会定位到编辑器而不会覆盖其余规则`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply { currentSettings = CacheQualitySettings(0, "合法\n\n[") }
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.openSettings()
        vm.saveSettings()
        advanceUntilIdle()
        val draft = requireNotNull(vm.uiState.value.settingsDialog)
        assertTrue(draft.invalidPattern)
        assertEquals(draft.rules.last(), draft.editor)
        assertEquals(0, gateway.saved)
        vm.editRule("修正", "提示")
        vm.applyRule()
        vm.saveSettings()
        advanceUntilIdle()
        assertEquals(listOf("合法", "提示"), gateway.currentSettings.rules.map { it.pattern })
        vm.dismiss()
    }

    @Test
    fun `非法规则不能保存且扫描失败保留报告并允许重试`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.openSettings()
        vm.openRule(null)
        for (pattern in listOf("  ", "[")) {
            vm.editRule("错误", pattern)
            vm.applyRule()
            vm.saveSettings()
            advanceUntilIdle()
            val draft = requireNotNull(vm.uiState.value.settingsDialog)
            assertTrue(draft.invalidPattern)
            assertEquals(pattern, draft.editor?.pattern)
            assertEquals(gateway.currentSettings.rules, draft.rules)
        }
        vm.dismissSettings()
        vm.editThreshold("-1")
        vm.saveSettings()
        advanceUntilIdle()
        assertTrue(requireNotNull(vm.uiState.value.settingsDialog).invalidThreshold)
        assertEquals(0, gateway.saved)
        vm.dismissSettings()
        gateway.failCheck = true
        vm.check()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.error)
        assertEquals(1, vm.uiState.value.issues.size)
        assertFalse(vm.uiState.value.working)
        gateway.failCheck = false
        vm.check()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertEquals(setOf("a"), gateway.checked)
        vm.dismiss()
    }

    /** 只模拟质量报告契约；文件与缓存任务仍由真实仓库处理。 */
    private class FakeGateway : CacheQualityGateway {
        val reports = MutableStateFlow(CacheQualityReport(issues = listOf(
            CacheQualityIssue(bookUrl = "a", chapterUrl = "chapter"),
            CacheQualityIssue(bookUrl = "b", chapterUrl = "chapter"),
        )))
        var deleted = emptyList<CacheQualityIssue>()
        var checked = emptySet<String>()
        var saved = 0
        var failCheck = false
        override fun observeReport() = reports
        var currentSettings = CacheQualitySettings()
        override suspend fun settings() = currentSettings
        override suspend fun saveSettings(settings: CacheQualitySettings) {
            currentSettings = settings
            saved++
        }
        var checkedSettings: CacheQualitySettings? = null
        override suspend fun check(bookUrls: Set<String>, settings: CacheQualitySettings) {
            if (failCheck) error("scan failed")
            checked = bookUrls
            checkedSettings = settings
        }
        override suspend fun delete(issues: List<CacheQualityIssue>): Int {
            deleted = issues
            reports.value = reports.value.copy(issues = reports.value.issues - issues.toSet())
            return issues.size
        }
        override suspend fun retry(failure: CacheQualityFailure) = 1
    }
}
