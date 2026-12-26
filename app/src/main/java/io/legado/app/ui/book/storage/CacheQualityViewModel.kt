package io.legado.app.ui.book.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.CacheQualityGateway
import io.legado.app.help.book.CacheQualityFailure
import io.legado.app.help.book.CacheQualityIssue
import io.legado.app.help.book.CacheQualityReport
import io.legado.app.help.book.CacheQualityRule
import io.legado.app.help.book.CacheQualitySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 质量检查的弹窗状态独立于缓存管理列表，避免后台扫描阻塞列表操作。 */
class CacheQualityViewModel(private val gateway: CacheQualityGateway) : ViewModel() {
    private val _uiState = MutableStateFlow(CacheQualityUiState(loading = true))
    val uiState = _uiState.asStateFlow()
    private val _cacheChanges = Channel<Set<String>>(Channel.BUFFERED)
    val cacheChanges = _cacheChanges.receiveAsFlow()
    private var reportJob: Job? = null
    private var actionJob: Job? = null
    private var report: CacheQualityReport? = null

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
        // 两个入口各有自己的 ViewModel。先按新范围过滤，再读回另一页可能修改的规则。
        if (!_uiState.value.loading || reportJob?.isActive != true) {
            updateReport()
            observeReport()
        }
    }

    private fun observeReport() {
        reportJob?.cancel()
        _uiState.update { it.copy(loading = true) }
        reportJob = viewModelScope.launch {
            try {
                val settings = gateway.settings()
                _uiState.update { it.copy(settings = settings) }
                gateway.observeReport().collect { value ->
                    // 首次读取历史报告不触发重算；批量缓存和主动重查都通过这里刷新列表。
                    report?.let { previous ->
                        if (previous.checks != value.checks) {
                            val old = previous.checks.associateBy { it.bookUrl }
                            val changed = value.checks.asSequence()
                                .filter { it.autoCleared > 0 && it != old[it.bookUrl] }
                                .map { it.bookUrl }
                                .toSet()
                            if (changed.isNotEmpty()) _cacheChanges.trySend(changed)
                        }
                    }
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
        _uiState.update { it.copy(selectedIds = emptySet(), confirmDelete = emptyList()) }
        val state = _uiState.value
        gateway.check(state.bookUrls, state.settings)
        _uiState.update { it.copy(notice = CacheQualityNotice.CHECKED) }
    }

    fun toggleSelection(id: String) {
        if (_uiState.value.working) return
        _uiState.update {
            if (it.issues.none { issue -> issue.id == id }) return@update it
            it.copy(selectedIds = if (id in it.selectedIds) it.selectedIds - id else it.selectedIds + id)
        }
    }

    fun toggleSelectAll() {
        _uiState.update { state ->
            if (state.working) return@update state
            val ids: Set<String> = if (state.allSelected) {
                emptySet()
            } else {
                state.issues.mapTo(hashSetOf()) { it.id }
            }
            state.copy(selectedIds = ids)
        }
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
            try {
                val count = gateway.delete(issues)
                _uiState.update {
                    it.copy(selectedIds = emptySet(), notice = CacheQualityNotice.DELETED, resultCount = count)
                }
            } finally {
                // 清理中途退出也可能已删掉部分章节，不能依赖报告提示仍在显示。
                _cacheChanges.trySend(issues.mapTo(linkedSetOf()) { it.bookUrl })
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
        _uiState.update { state ->
            if (state.working || state.loading || state.settingsDialog != null) return@update state
            state.copy(
                error = null,
                settingsDialog = CacheQualitySettingsDraft(
                    threshold = state.settings.shortChapterThreshold.toString(),
                    rules = state.settings.rules,
                    autoClear = state.settings.autoClear,
                ),
            )
        }
    }

    /** 编辑时只返回列表；从列表退出时才丢弃整组未保存的修改。 */
    fun dismissSettings() {
        updateDraft {
            when {
                confirmAutoClear -> copy(confirmAutoClear = false)
                editor != null -> copy(editor = null, invalidPattern = false)
                else -> null
            }
        }
    }

    fun setAutoClear(enabled: Boolean) {
        updateDraft { copy(autoClear = enabled, confirmAutoClear = false) }
    }

    fun editThreshold(value: String) {
        updateDraft { copy(threshold = value, invalidThreshold = false) }
    }

    fun toggleRule(id: Int) {
        updateDraft {
            copy(rules = rules.map { if (it.id == id) it.copy(enabled = !it.enabled) else it })
        }
    }

    /** null 表示新增；即使正则相同也只编辑选中的那一条。 */
    fun openRule(id: Int?) {
        updateDraft {
            val rule = if (id == null) CacheQualityRule() else rules.firstOrNull { it.id == id }
            copy(editor = rule, invalidPattern = false)
        }
    }

    fun editRule(name: String, pattern: String) {
        updateDraft { copy(editor = editor?.copy(name = name, pattern = pattern), invalidPattern = false) }
    }

    fun applyRule() {
        updateDraft {
            val rule = editor ?: return@updateDraft this
            if (!rule.isValid()) return@updateDraft copy(invalidPattern = true)
            val edited = rule.copy(name = rule.name.trim())
            val updated = if (rule.id == 0) {
                rules + edited.copy(id = (rules.maxOfOrNull { it.id } ?: 0) + 1)
            } else {
                rules.map { if (it.id == rule.id) edited else it }
            }
            copy(rules = updated, editor = null, invalidPattern = false)
        }
    }

    fun removeRule() {
        updateDraft {
            val rule = editor ?: return@updateDraft this
            copy(rules = rules.filterNot { it.id == rule.id }, editor = null, invalidPattern = false)
        }
    }

    private fun updateDraft(change: CacheQualitySettingsDraft.() -> CacheQualitySettingsDraft?) {
        _uiState.update { state ->
            val draft = state.settingsDialog ?: return@update state
            if (state.working) state else state.copy(settingsDialog = draft.change())
        }
    }

    fun saveSettings() = saveDraft(confirmed = false)

    fun confirmAutoClear() = saveDraft(confirmed = true)

    private fun saveDraft(confirmed: Boolean) {
        val state = _uiState.value
        val draft = state.settingsDialog ?: return
        if (state.working || draft.editor != null || confirmed != draft.confirmAutoClear) return
        val threshold = draft.threshold.toIntOrNull()?.takeIf { it >= 0 }
        if (threshold == null) {
            updateDraft { copy(invalidThreshold = true) }
            return
        }
        // 旧备份中的异常条目也要能定位并修正，不能让整本书的检查中断。
        val invalid = draft.rules.firstOrNull { it.enabled && !it.isValid() }
        if (invalid != null) {
            updateDraft { copy(editor = invalid, invalidPattern = true) }
            return
        }
        // 只在从手动切到自动时确认一次，已开启后按保存的规则直接处理。
        if (draft.autoClear && !state.settings.autoClear && !confirmed) {
            updateDraft { copy(confirmAutoClear = true) }
            return
        }
        if (confirmed) updateDraft { copy(confirmAutoClear = false) }
        perform {
            // 只改字数或模式不重写旧规则格式。
            val settings = if (draft.rules == state.settings.rules) {
                state.settings.copy(shortChapterThreshold = threshold, autoClear = draft.autoClear)
            } else {
                CacheQualitySettings(threshold, draft.rules, autoClear = draft.autoClear)
            }
            gateway.saveSettings(settings)
            _uiState.update { it.copy(settings = settings, settingsDialog = null, selectedIds = emptySet()) }
            updateReport()
            gateway.check(state.bookUrls, settings)
            _uiState.update { it.copy(notice = CacheQualityNotice.CHECKED) }
        }
    }

    private fun updateReport() {
        val report = report ?: CacheQualityReport()
        _uiState.update { state ->
            val issues = report.issues.filter { it.bookUrl in state.bookUrls }
            val checks = report.checks.filter { it.bookUrl in state.bookUrls }
            // 后台重新缓存时章节地址可能不变，不能把旧正文的勾选转给新文件。
            val retainedIds: Set<String> = if (state.selectedIds.isEmpty()) {
                emptySet()
            } else {
                val selected = state.issues.filter { it.id in state.selectedIds }.associateBy { it.id }
                issues.mapNotNullTo(hashSetOf()) { issue ->
                    val old = selected[issue.id] ?: return@mapNotNullTo null
                    issue.id.takeIf { old.fileName == issue.fileName && old.contentHash == issue.contentHash }
                }
            }
            state.copy(
                issues = issues,
                failures = report.failures.filter { it.bookUrl in state.bookUrls },
                selectedIds = retainedIds,
                confirmDelete = state.confirmDelete.takeIf { list -> list.all { it.id in retainedIds } }.orEmpty(),
                checkedBooks = checks.size,
                checkedChapters = checks.sumOf { it.checkedChapters },
                autoCleared = checks.sumOf { it.autoCleared },
                rulesChanged = checks.any {
                    it.settings.shortChapterThreshold != state.settings.shortChapterThreshold ||
                        it.settings.regexRules != state.settings.regexRules
                },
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
    val rules: List<CacheQualityRule>,
    val autoClear: Boolean,
    val confirmAutoClear: Boolean = false,
    val editor: CacheQualityRule? = null,
    val invalidThreshold: Boolean = false,
    val invalidPattern: Boolean = false,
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
    val autoCleared: Int = 0,
    val rulesChanged: Boolean = false,
    val notice: CacheQualityNotice? = null,
    val resultCount: Int = 0,
    val error: String? = null,
) {
    val allSelected: Boolean get() = issues.isNotEmpty() && selectedIds.size == issues.size
}
