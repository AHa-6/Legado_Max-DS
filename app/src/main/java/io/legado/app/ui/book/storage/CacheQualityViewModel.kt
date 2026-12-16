package io.legado.app.ui.book.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.CacheQualityGateway
import io.legado.app.help.book.CacheQualityChecker
import io.legado.app.help.book.CacheQualityFailure
import io.legado.app.help.book.CacheQualityIssue
import io.legado.app.help.book.CacheQualityReport
import io.legado.app.help.book.CacheQualitySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 质量检查的弹窗状态独立于缓存管理列表，避免后台扫描阻塞列表操作。 */
class CacheQualityViewModel(private val gateway: CacheQualityGateway) : ViewModel() {
    private val _uiState = MutableStateFlow(CacheQualityUiState(loading = true))
    val uiState = _uiState.asStateFlow()
    private var reportJob: Job? = null
    private var actionJob: Job? = null
    private var report = CacheQualityReport()

    init {
        observeReport()
    }

    fun open(bookUrls: Set<String>) {
        _uiState.update { it.copy(
            visible = true,
            bookUrls = bookUrls,
            selectedIds = emptySet(),
            confirmDelete = emptyList(),
            error = null,
            notice = null,
        ) }
        if (!_uiState.value.loading) updateReport()
        if (reportJob?.isActive != true) observeReport()
    }

    private fun observeReport() {
        reportJob?.cancel()
        reportJob = viewModelScope.launch {
            try {
                val settings = gateway.settings()
                _uiState.update { it.copy(settings = settings) }
                gateway.observeReport().collect { value ->
                    report = value
                    updateReport()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
                _uiState.update { it.copy(loading = false) }
            }
        }
    }

    fun dismiss() {
        actionJob?.cancel()
        _uiState.update { it.copy(visible = false, working = false, settingsDialog = null, confirmDelete = emptyList()) }
    }

    fun check() = perform {
        gateway.check(_uiState.value.bookUrls)
        _uiState.update { it.copy(notice = CacheQualityNotice.CHECKED) }
    }

    fun toggleSelection(id: String) {
        if (_uiState.value.working) return
        _uiState.update {
            if (it.issues.none { issue -> issue.id == id }) return@update it
            it.copy(selectedIds = if (id in it.selectedIds) it.selectedIds - id else it.selectedIds + id)
        }
    }

    fun selectAll() {
        if (_uiState.value.working) return
        _uiState.update { it.copy(selectedIds = it.issues.mapTo(hashSetOf()) { issue -> issue.id }) }
    }

    fun requestDelete() {
        if (_uiState.value.working) return
        _uiState.update { state ->
            state.copy(confirmDelete = state.issues.filter { it.id in state.selectedIds })
        }
    }

    fun dismissDelete() {
        _uiState.update { it.copy(confirmDelete = emptyList()) }
    }

    fun confirmDelete() {
        val issues = _uiState.value.confirmDelete
        if (issues.isEmpty()) return
        dismissDelete()
        perform {
            val count = gateway.delete(issues)
            _uiState.update {
                it.copy(selectedIds = emptySet(), notice = CacheQualityNotice.DELETED, resultCount = count)
            }
        }
    }

    fun retry(failure: CacheQualityFailure) = perform {
        val count = gateway.retry(failure)
        _uiState.update {
            it.copy(notice = if (count > 0) CacheQualityNotice.QUEUED else CacheQualityNotice.RETRY_UNAVAILABLE)
        }
    }

    fun openSettings() {
        if (_uiState.value.working) return
        _uiState.update { it.copy(settingsDialog = CacheQualitySettingsDraft(
            threshold = it.settings.shortChapterThreshold.toString(),
            rules = it.settings.regexRules,
        )) }
    }

    fun dismissSettings() {
        _uiState.update { it.copy(settingsDialog = null) }
    }

    fun editThreshold(value: String) {
        _uiState.update { state ->
            state.copy(settingsDialog = state.settingsDialog?.copy(threshold = value, invalidThreshold = false))
        }
    }

    fun editRules(value: String) {
        _uiState.update { state ->
            state.copy(settingsDialog = state.settingsDialog?.copy(rules = value, invalidRuleLine = null))
        }
    }

    fun saveSettings() {
        val draft = _uiState.value.settingsDialog ?: return
        val threshold = draft.threshold.toIntOrNull()?.takeIf { it >= 0 }
        val invalidLine = CacheQualityChecker.invalidRuleLine(draft.rules)
        if (threshold == null || invalidLine != null) {
            _uiState.update { it.copy(settingsDialog = draft.copy(
                invalidThreshold = threshold == null,
                invalidRuleLine = invalidLine,
            )) }
            return
        }
        perform {
            val settings = CacheQualitySettings(threshold, draft.rules)
            gateway.saveSettings(settings)
            _uiState.update { it.copy(settings = settings, settingsDialog = null) }
            updateReport()
            gateway.check(_uiState.value.bookUrls)
            _uiState.update { it.copy(notice = CacheQualityNotice.CHECKED) }
        }
    }

    private fun updateReport() {
        _uiState.update { state ->
            val issues = report.issues.filter { it.bookUrl in state.bookUrls }
            val checks = report.checks.filter { it.bookUrl in state.bookUrls }
            state.copy(
                issues = issues,
                failures = report.failures.filter { it.bookUrl in state.bookUrls },
                selectedIds = state.selectedIds.intersect(issues.mapTo(hashSetOf()) { it.id }),
                checkedBooks = checks.size,
                checkedChapters = checks.sumOf { it.checkedChapters },
                rulesChanged = checks.any { it.settings != state.settings },
                loading = false,
                problemCounts = (report.issues.map { it.bookUrl } + report.failures.map { it.bookUrl })
                    .groupingBy { it }.eachCount(),
            )
        }
    }

    private fun perform(action: suspend () -> Unit) {
        if (_uiState.value.working) return
        _uiState.update { it.copy(working = true, error = null, notice = null) }
        actionJob = viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
            } finally {
                _uiState.update { it.copy(working = false) }
            }
        }
    }

    private fun failed(error: Exception) {
        AppLog.put("AppTag.CacheQualityViewModel: ${error.localizedMessage}", error)
        _uiState.update { it.copy(error = error.localizedMessage ?: error.javaClass.simpleName) }
    }
}

enum class CacheQualityNotice { CHECKED, DELETED, QUEUED, RETRY_UNAVAILABLE }

data class CacheQualitySettingsDraft(
    val threshold: String,
    val rules: String,
    val invalidThreshold: Boolean = false,
    val invalidRuleLine: Int? = null,
)

data class CacheQualityUiState(
    val visible: Boolean = false,
    val bookUrls: Set<String> = emptySet(),
    val loading: Boolean = false,
    val working: Boolean = false,
    val issues: List<CacheQualityIssue> = emptyList(),
    val problemCounts: Map<String, Int> = emptyMap(),
    val failures: List<CacheQualityFailure> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val confirmDelete: List<CacheQualityIssue> = emptyList(),
    val settings: CacheQualitySettings = CacheQualitySettings(),
    val settingsDialog: CacheQualitySettingsDraft? = null,
    val checkedBooks: Int = 0,
    val checkedChapters: Int = 0,
    val rulesChanged: Boolean = false,
    val notice: CacheQualityNotice? = null,
    val resultCount: Int = 0,
    val error: String? = null,
)
