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
        vm.selectAll()
        vm.requestDelete()
        assertEquals(1, vm.uiState.value.confirmDelete.size)
        assertTrue(gateway.deleted.isEmpty())
        vm.dismissDelete()
        assertTrue(gateway.deleted.isEmpty())
        vm.dismiss()
    }

    @Test
    fun `确认只清理选中的疑似正文并清空选择`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a", "b"))
        advanceUntilIdle()
        vm.toggleSelection("a\nchapter")
        vm.requestDelete()
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf("a"), gateway.deleted.map { it.bookUrl })
        assertTrue(vm.uiState.value.selectedIds.isEmpty())
        assertFalse(vm.uiState.value.working)
        vm.dismiss()
    }

    @Test
    fun `非法规则不能保存且扫描失败保留报告并允许重试`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = CacheQualityViewModel(gateway)
        vm.open(setOf("a"))
        advanceUntilIdle()
        vm.openSettings()
        vm.editRules("合法\n[")
        vm.saveSettings()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.settingsDialog?.invalidRuleLine)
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
        override suspend fun settings() = CacheQualitySettings()
        override suspend fun saveSettings(settings: CacheQualitySettings) { saved++ }
        override suspend fun check(bookUrls: Set<String>) {
            if (failCheck) error("scan failed")
            checked = bookUrls
        }
        override suspend fun delete(issues: List<CacheQualityIssue>): Int {
            deleted = issues
            reports.value = reports.value.copy(issues = reports.value.issues - issues.toSet())
            return issues.size
        }
        override suspend fun retry(failure: CacheQualityFailure) = 1
    }
}
